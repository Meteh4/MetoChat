//! The narrow native boundary used to inspect a pending receive after process restart.
//!
//! This module does not create an `MlsGroup`, process a ciphertext, or expose an OpenMLS handle.
//! It only authenticates the shape of a host-provided receive-fence checkpoint read and extracts
//! the canonical provider-state digest embedded by the staged Rust provider. The host callback must
//! be owner-bound and must return bytes only after the Kotlin protected-record/vault boundary has
//! authenticated the current checkpoint.
use std::fmt;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Arc;

const MAX_DEVICE_ID_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const STATE_DIGEST_BYTES: usize = 32;
const RECEIVE_FENCE_MARKER_BYTES: usize = 2 + STATE_DIGEST_BYTES;
const RECEIVE_FENCE_MARKER_VERSION: u8 = 1;
const RECEIVE_FENCE_PREPARED: u8 = 0;
const RECEIVE_FENCE_IN_PROGRESS: u8 = 1;
const RECEIVE_FENCE_COMMITTED: u8 = 2;
const AVAILABILITY_PROBE_GROUP_ID: &[u8] = b"__metochat_receive_recovery_probe__";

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

// UniFFI uses this conversion when a foreign callback throws an unexpected exception. Never let
// callback text or a panic payload escape into the host runtime; a callback failure is simply an
// unavailable authenticated provider read and must keep recovery fenced.
impl From<uniffi::UnexpectedUniFFICallbackError> for MlsRecoveryStateError {
    fn from(_: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::InternalFailure
    }
}

/// Bytes returned by the owner-bound host read, plus the canonical provider-state digest embedded
/// in the authenticated receive-fence marker.
///
/// The serialized value is an authenticated provider checkpoint, not plaintext or a private key and
/// not necessarily a complete OpenMLS snapshot. This record exists only for the current recovery
/// transaction; callers must not persist or log it.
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
    /// Reads one authenticated provider checkpoint, or `None` when no row exists.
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

    /// Reads the authenticated receive-fence checkpoint and extracts its canonical provider digest.
    pub fn read_state(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Option<MlsRecoveryStateSnapshot>, MlsRecoveryStateError> {
        recovery_boundary(|| self.read_state_inner(local_device_id, group_id))
    }

    /// Probes the same owner-bound protected callback without requiring a real group address.
    /// Missing probe data means the protected store is readable; callback refusal does not.
    pub fn check_available(&self, local_device_id: String) -> Result<(), MlsRecoveryStateError> {
        recovery_boundary(|| {
            // Reuse the normal validation/empty-state handling so a corrupt probe row is not
            // mistaken for a healthy protected boundary.
            self.read_state_inner(local_device_id, AVAILABILITY_PROBE_GROUP_ID.to_vec())?;
            Ok(())
        })
    }
}

impl MlsRecoveryStateReader {
    fn read_state_inner(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Option<MlsRecoveryStateSnapshot>, MlsRecoveryStateError> {
        validate_address(&local_device_id, &group_id)?;
        let Some(serialized_state) = self.backend.read_state(local_device_id, group_id)? else {
            return Ok(None);
        };

        if serialized_state.len() != RECEIVE_FENCE_MARKER_BYTES
            || serialized_state[0] != RECEIVE_FENCE_MARKER_VERSION
        {
            return Err(MlsRecoveryStateError::Corrupt);
        }
        // The protected row is the receive fence, not an OpenMLS snapshot. Its embedded digest is
        // the canonical provider-state digest calculated by the staged Rust provider. The row has
        // already crossed the owner-bound authenticated storage boundary; Rust still validates the
        // marker version/phase and never hashes the marker framing as if it were provider state.
        match serialized_state[1] {
            RECEIVE_FENCE_PREPARED | RECEIVE_FENCE_COMMITTED => {}
            RECEIVE_FENCE_IN_PROGRESS => return Err(MlsRecoveryStateError::Unavailable),
            _ => return Err(MlsRecoveryStateError::Corrupt),
        }
        let state_digest = serialized_state[2..].to_vec();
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
    fn reader_extracts_the_authenticated_provider_digest_from_a_fence_marker() {
        let serialized = [vec![1, 2], vec![7; 32]].concat();
        let backend = Arc::new(RecordingBackend {
            state: Some(serialized.clone()),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let reader = MlsRecoveryStateReader::new(backend.clone());

        let snapshot = reader
            .read_state("device-a".to_owned(), vec![1, 2, 3])
            .expect("valid state read")
            .expect("state exists");

        assert_eq!(snapshot.serialized_state, serialized);
        assert_eq!(snapshot.state_digest, vec![7; 32]);
        assert_eq!(snapshot.state_digest.len(), 32);
        assert_eq!(backend.calls.lock().unwrap().len(), 1);
    }

    #[test]
    fn reader_blocks_an_in_progress_fence_marker() {
        let backend = Arc::new(RecordingBackend {
            state: Some([vec![1, 1], vec![7; 32]].concat()),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let reader = MlsRecoveryStateReader::new(backend);
        assert!(matches!(
            reader.read_state("device-a".to_owned(), vec![1]),
            Err(MlsRecoveryStateError::Unavailable)
        ));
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
    fn availability_probe_distinguishes_readable_missing_from_corrupt_state() {
        let missing_backend = Arc::new(RecordingBackend {
            state: None,
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let missing_reader = MlsRecoveryStateReader::new(missing_backend.clone());
        assert!(missing_reader
            .check_available("device-a".to_owned())
            .is_ok());
        assert_eq!(
            missing_backend.calls.lock().unwrap().as_slice(),
            &[(
                "device-a".to_owned(),
                b"__metochat_receive_recovery_probe__".to_vec(),
            )]
        );

        let corrupt_backend = Arc::new(RecordingBackend {
            state: Some(Vec::new()),
            calls: std::sync::Mutex::new(Vec::new()),
        });
        let corrupt_reader = MlsRecoveryStateReader::new(corrupt_backend);
        assert!(matches!(
            corrupt_reader.check_available("device-a".to_owned()),
            Err(MlsRecoveryStateError::Corrupt)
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
