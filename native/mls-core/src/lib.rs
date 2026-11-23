//! MetoChat's Rust MLS core.
//!
//! The exported bootstrap checks the UniFFI ABI contract. It does not create an MLS group or imply
//! that protocol operations are ready. The staged receive operation is available only when callers
//! supply the owner-bound protected storage callbacks and pass the startup recovery gate.

use std::fmt;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Arc;

uniffi::setup_scaffolding!();

const MLS_CORE_ABI_VERSION: u32 = 1;

/// Errors crossing the managed/native boundary; no panic payload or implementation detail escapes.
#[derive(Debug, uniffi::Error)]
pub enum MlsCoreInitializationError {
    /// Generated bindings and the loaded native library were built for different ABI contracts.
    AbiVersionMismatch { expected: u32, actual: u32 },
    /// An unexpected Rust panic was contained at the FFI boundary.
    InternalFailure,
}

impl fmt::Display for MlsCoreInitializationError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::AbiVersionMismatch { expected, actual } => write!(
                formatter,
                "MLS core ABI version mismatch: expected {expected}, got {actual}"
            ),
            Self::InternalFailure => formatter.write_str("MLS core internal failure"),
        }
    }
}

impl std::error::Error for MlsCoreInitializationError {}

/// Opaque proof that the matching native library loaded and its ABI version was checked.
///
/// This is not an MLS session, does not hold an OpenMLS provider, and exposes no group state or
/// secret. Do not use it to select a legacy cipher when initialization fails.
#[derive(uniffi::Object)]
pub struct MlsCoreBootstrap {
    abi_version: u32,
}

#[uniffi::export]
impl MlsCoreBootstrap {
    /// Checks the expected ABI version and creates an opaque bootstrap handle.
    #[uniffi::constructor]
    pub fn initialize(expected_abi_version: u32) -> Result<Arc<Self>, MlsCoreInitializationError> {
        ffi_boundary(|| {
            if expected_abi_version != MLS_CORE_ABI_VERSION {
                return Err(MlsCoreInitializationError::AbiVersionMismatch {
                    expected: expected_abi_version,
                    actual: MLS_CORE_ABI_VERSION,
                });
            }
            // Validate the one adapter-owned operational policy at the native boundary. This only
            // builds configs; it does not create a group or load/store any MLS state.
            let policy = operational_policy::MlsOperationalConfig::approved();
            let _ = (policy.create_group_config(), policy.join_group_config());
            Ok(Arc::new(Self {
                abi_version: MLS_CORE_ABI_VERSION,
            }))
        })
    }

    /// Returns the already-checked ABI version through the same panic-contained boundary.
    pub fn abi_version(&self) -> Result<u32, MlsCoreInitializationError> {
        ffi_boundary(|| Ok(self.abi_version))
    }
}

/// Must wrap every exported operation so Rust panics never unwind into JVM or Swift runtimes.
fn ffi_boundary<T>(
    operation: impl FnOnce() -> Result<T, MlsCoreInitializationError>,
) -> Result<T, MlsCoreInitializationError> {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(result) => result,
        Err(_) => Err(MlsCoreInitializationError::InternalFailure),
    }
}

/// Emits only a fixed, redacted operation-stage identifier while native preparation is being
/// diagnosed on Android. It deliberately accepts a static string so no GroupId, message, key,
/// owner, or provider value can enter the diagnostic channel. The public UniFFI errors remain
/// payload-free and fail closed; this is process log context only.
#[cfg(target_os = "android")]
#[link(name = "log")]
unsafe extern "C" {
    fn __android_log_write(
        priority: std::ffi::c_int,
        tag: *const std::ffi::c_char,
        text: *const std::ffi::c_char,
    ) -> std::ffi::c_int;
}

#[cfg(target_os = "android")]
pub(crate) fn native_mls_diag(stage: &'static str) {
    if stage.len() > 96 {
        return;
    }
    let Ok(text) = std::ffi::CString::new(format!("[MLS-NATIVE-DIAG] stage={stage}")) else {
        return;
    };
    // SAFETY: both C strings are NUL-terminated, borrowed only for this synchronous call, and
    // contain fixed stage text; no application/provider bytes are passed to logcat.
    unsafe {
        let _ = __android_log_write(3, c"MetoChatMLS".as_ptr(), text.as_ptr());
    }
}

#[cfg(not(target_os = "android"))]
pub(crate) fn native_mls_diag(_stage: &'static str) {}

mod group_state_echo;
mod lifecycle;
mod operational_policy;
pub mod receive;
pub mod recovery_state;
pub mod send;
pub mod storage;
mod transport_aad;

#[cfg(test)]
mod tests {
    use super::{ffi_boundary, MlsCoreInitializationError};

    #[test]
    fn panic_is_mapped_to_a_typed_ffi_error() {
        let result = ffi_boundary(|| -> Result<(), MlsCoreInitializationError> {
            panic!("synthetic FFI panic")
        });
        assert!(matches!(
            result,
            Err(MlsCoreInitializationError::InternalFailure)
        ));
    }

    #[test]
    fn expected_abi_mismatch_is_typed_without_panicking() {
        let result = super::MlsCoreBootstrap::initialize(0);
        assert!(matches!(
            result,
            Err(MlsCoreInitializationError::AbiVersionMismatch {
                expected: 0,
                actual: 1
            })
        ));
    }
}
