//! The narrow native boundary used to inspect a pending receive after process restart.
//!
//! This module does not create an `MlsGroup`, process a ciphertext, or expose an OpenMLS handle.
//! It only authenticates the shape of a host-provided serialized group-state read and computes its
//! SHA-256 digest inside Rust. The host callback must be owner-bound and must return bytes only after
//! the Kotlin protected-record/vault boundary has authenticated the current state.

use sha2::{Digest, Sha256};
use std::fmt;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Arc;

const MAX_DEVICE_ID_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const STATE_DIGEST_BYTES: usize = 32;

/// Errors crossing the recovery-state bridge. No backend text or state bytes are returned.
#[derive(Debug, uniffi::Error)]
pub enum MlsRecoveryStateError {
    /// The caller supplied an empty or over-sized device/group address.
    InvalidInput,
    /// The owner-bound host store could not be read at this time.
    Unavailable,
    /// The authenticated host row was present but empty or structurally unusable.
    Corrupt,
    /// A panic or unexpected native failure was contained at the FFI boundary.
    InternalFailure,
}

impl fmt::Display for MlsRecoveryStateError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        let code = match self {
            Self::InvalidInput => "invalid_input",
            Self::Unavailable => "unavailable",
            Self::Corrupt => "corrupt",
            Self::InternalFailure => "internal_failure",
        };
        formatter.write_str(code)
    }
}

impl std::error::Error for MlsRecoveryStateError {}

/// Bytes returned by the owner-bound host read, plus a digest calculated by Rust over those bytes.
///
/// The serialized state is an authenticated provider value, not plaintext or a private key. This
/// record exists only for the current recovery transaction; callers must not persist or log it.
#[derive(uniffi::Record)]
pub struct MlsRecoveryStateSnapshot {
    pub serialized_state: Vec<u8>,
    pub state_digest: Vec<u8>,
}

/// Foreign implementation supplied by Kotlin/Swift over the protected local storage boundary.
///
/// Implementations must resolve the authenticated owner internally. There is deliberately no owner
/// argument here, so an FFI caller cannot select another account's namespace. The callback is
/// synchronous because the OpenMLS/storage-provider boundary is synchronous; platform code must
/// provide a bounded host-call implementation and must never fall back to an unprotected store.
#[uniffi::export(rust, foreign)]
pub trait MlsRecoveryStateBackend: Send + Sync + fmt::Debug {
    /// Reads one authenticated serialized group state, or `None` when no row exists.
    fn read_state(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Option<Vec<u8>>, MlsRecoveryStateError>;
}

/// Opaque native reader owned by the application/provider bridge.
#[derive(uniffi::Object)]
pub struct MlsRecoveryStateReader {
    backend: Arc<dyn MlsRecoveryStateBackend>,
}

#[uniffi::export]
impl MlsRecoveryStateReader {
    /// Creates a reader over the caller's owner-bound protected-state backend.
    #[uniffi::constructor]
    pub fn new(backend: Arc<dyn MlsRecoveryStateBackend>) -> Arc<Self> {
        Arc::new(Self { backend })
    }

    /// Reads the current state and computes its digest without trusting a host-supplied digest.
    pub fn read_state(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Option<MlsRecoveryStateSnapshot>, MlsRecoveryStateError> {
        recovery_boundary(|| self.read_state_inner(local_device_id, group_id))
    }
}

impl MlsRecoveryStateReader {
    fn read_state_inner(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Option<MlsRecoveryStateSnapshot>, MlsRecoveryStateError> {
        validate_address(&local_device_id, &group_id)?;
        let Some(serialized_state) = self
            .backend
            .read_state(local_device_id, group_id)?
        else {
            return Ok(None);
        };

        if serialized_state.is_empty() {
            return Err(MlsRecoveryStateError::Corrupt);
        }
        let state_digest = Sha256::digest(&serialized_state).to_vec();
        debug_assert_eq!(state_digest.len(), STATE_DIGEST_BYTES);
        Ok(Some(MlsRecoveryStateSnapshot {
            serialized_state,
            state_digest,
        }))
    }
}

fn validate_address(local_device_id: &str, group_id: &[u8]) -> Result<(), MlsRecoveryStateError> {
    let device_bytes = local_device_id.as_bytes();
    if device_bytes.is_empty()
        || device_bytes.len() > MAX_DEVICE_ID_BYTES
        || group_id.is_empty()
        || group_id.len() > MAX_GROUP_ID_BYTES
    {
        return Err(MlsRecoveryStateError::InvalidInput);
    }
    Ok(())
}

fn recovery_boundary<T>(
    operation: impl FnOnce() -> Result<T, MlsRecoveryStateError>,
) -> Result<T, MlsRecoveryStateError> {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(result) => result,
        Err(_) => Err(MlsRecoveryStateError::InternalFailure),
    }
}

#[cfg(test)]
mod tests {
    use super::{
        MlsRecoveryStateBackend, MlsRecoveryStateError, MlsRecoveryStateReader,
        MlsRecoveryStateSnapshot,
    };
    use sha2::{Digest, Sha256};
    use std::sync::Arc;

    #[derive(Debug)]
    struct RecordingBackend {
        state: Option<Vec<u8>>,
        calls: std::sync::Mutex<Vec<(String, Vec<u8>)>>,
    }

    impl MlsRecoveryStateBackend for RecordingBackend {
        fn read_state(
            &self,
            local_device_id: String,
            group_id: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, MlsRecoveryStateError> {
            self.calls.lock().unwrap().push((local_device_id, group_id));
            Ok(self.state.clone())
        }
    }

    #[test]
    fn reader_hashes_authenticated_state_and_does_not_accept_host_digest() {
        let serialized = vec![9, 8, 7, 6];
        let backend = Arc::new(RecordingBackend {
            state: Some(serialized.clone()),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let reader = MlsRecoveryStateReader::new(backend.clone());

        let snapshot = reader
            .read_state("device-a".to_owned(), vec![1, 2, 3])
            .expect("valid state read")
            .expect("state exists");

        let expected = Sha256::digest(&serialized).to_vec();
        assert_eq!(snapshot.serialized_state, serialized);
        assert_eq!(snapshot.state_digest, expected);
        assert_eq!(snapshot.state_digest.len(), 32);
        assert_eq!(backend.calls.lock().unwrap().len(), 1);
    }

    #[test]
    fn missing_state_is_distinct_from_an_empty_state() {
        let backend = Arc::new(RecordingBackend {
            state: None,
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let reader = MlsRecoveryStateReader::new(backend);

        assert!(reader
            .read_state("device-a".to_owned(), vec![1])
            .expect("missing state is a valid read")
            .is_none());

        let empty_backend = Arc::new(RecordingBackend {
            state: Some(Vec::new()),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let empty_reader = MlsRecoveryStateReader::new(empty_backend);
        assert!(matches!(
            empty_reader.read_state("device-a".to_owned(), vec![1]),
            Err(MlsRecoveryStateError::Corrupt)
        ));
    }

    #[test]
    fn invalid_addresses_are_refused_before_host_access() {
        let backend = Arc::new(RecordingBackend {
            state: Some(vec![1]),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let reader = MlsRecoveryStateReader::new(backend.clone());

        assert!(matches!(
            reader.read_state(String::new(), vec![1]),
            Err(MlsRecoveryStateError::InvalidInput)
        ));
        assert!(matches!(
            reader.read_state("device-a".to_owned(), Vec::new()),
            Err(MlsRecoveryStateError::InvalidInput)
        ));
        assert!(backend.calls.lock().unwrap().is_empty());
    }

    #[test]
    fn backend_failure_and_panics_are_typed_without_backend_text() {
        #[derive(Debug)]
        struct FailingBackend;
        impl MlsRecoveryStateBackend for FailingBackend {
            fn read_state(
                &self,
                _local_device_id: String,
                _group_id: Vec<u8>,
            ) -> Result<Option<Vec<u8>>, MlsRecoveryStateError> {
                Err(MlsRecoveryStateError::Unavailable)
            }
        }

        let failing = MlsRecoveryStateReader::new(Arc::new(FailingBackend));
        assert!(matches!(
            failing.read_state("device-a".to_owned(), vec![1]),
            Err(MlsRecoveryStateError::Unavailable)
        ));

        #[derive(Debug)]
        struct PanickingBackend;
        impl MlsRecoveryStateBackend for PanickingBackend {
            fn read_state(
                &self,
                _local_device_id: String,
                _group_id: Vec<u8>,
            ) -> Result<Option<Vec<u8>>, MlsRecoveryStateError> {
                panic!("backend details must not cross FFI")
            }
        }

        let panicking = MlsRecoveryStateReader::new(Arc::new(PanickingBackend));
        assert!(matches!(
            panicking.read_state("device-a".to_owned(), vec![1]),
            Err(MlsRecoveryStateError::InternalFailure)
        ));
    }

    #[test]
    fn snapshot_record_shape_stays_explicit() {
        let snapshot = MlsRecoveryStateSnapshot {
            serialized_state: vec![1],
            state_digest: vec![2; 32],
        };
        assert_eq!(snapshot.serialized_state, vec![1]);
        assert_eq!(snapshot.state_digest, vec![2; 32]);
    }
}
