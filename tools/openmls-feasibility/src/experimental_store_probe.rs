//! Feature-gated C ABI *store* probe. Only verifies owner-bound SQLCipher persistence across
//! calls from native hosts; it cannot send, receive, establish trust, or provision platform keys.
//! NEVER link this scratch ABI into an app or use its fixture identity for real messages.

use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    path::Path,
};

use openmls::prelude::*;
use openmls_basic_credential::SignatureKeyPair;

use crate::experimental_sender::ExperimentalDevice;

const PROBE_ABI_VERSION: u32 = 1;
const MAX_PATH: usize = 4096;
const SUCCESS: i32 = 0;
const INVALID_ARGUMENT: i32 = 1;
const STORE_FAILED: i32 = 2;
const INTERNAL_PANIC: i32 = 3;
const GROUP_ID: &[u8] = b"metochat-disposable-store-probe";
const CREDENTIAL: &[u8] = b"disposable-store-probe/device";

#[unsafe(no_mangle)]
pub extern "C" fn metochat_openmls_store_probe_abi_version() -> u32 {
    PROBE_ABI_VERSION
}

/// Creates a NEW owner-bound SQLCipher store and persists an isolated MLS signer and group.
/// A failed or interrupted create leaves a file in place; the caller must not silently replace
/// it or treat a failed result as permission to fall back to plaintext storage.
///
/// # Safety
/// Each non-null pointer must address at least its declared length in readable memory for the
/// entire call. The path is UTF-8 bytes without a NUL; `owner` and `key` are exactly 16 and 32
/// bytes, respectively. The caller must not change these buffers while the function is running.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_openmls_store_probe_create(
    path: *const u8,
    path_len: usize,
    owner: *const u8,
    owner_len: usize,
    key: *const u8,
    key_len: usize,
) -> i32 {
    unsafe { with_store_args(path, path_len, owner, owner_len, key, key_len, create) }
}

/// Opens only a pre-existing SQLCipher store with the same owner and key. Verifies that the MLS
/// group and device signer created by `metochat_openmls_store_probe_create` survived a restart.
/// The safety contract for all input pointers is identical to `create` above.
///
/// # Safety
/// All pointers must remain valid, readable and unchanged for their declared lengths until the
/// call returns. Non-null arbitrary pointers cannot be checked by Rust and cause undefined behavior.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_openmls_store_probe_reopen(
    path: *const u8,
    path_len: usize,
    owner: *const u8,
    owner_len: usize,
    key: *const u8,
    key_len: usize,
) -> i32 {
    unsafe { with_store_args(path, path_len, owner, owner_len, key, key_len, reopen) }
}

type StoreOperation = fn(&Path, [u8; 16], &[u8; 32]) -> Result<(), ()>;

unsafe fn with_store_args(
    path: *const u8,
    path_len: usize,
    owner: *const u8,
    owner_len: usize,
    key: *const u8,
    key_len: usize,
    operation: StoreOperation,
) -> i32 {
    if path.is_null() || path_len == 0 || path_len > MAX_PATH
        || owner.is_null() || owner_len != 16 || key.is_null() || key_len != 32
    {
        return INVALID_ARGUMENT;
    }
    // SAFETY: the foreign caller guarantees the buffers, length and lifetime contract above.
    // Checked lengths bound all reads; a non-null pointer can still be invalid (C ABI contract).
    match catch_unwind(AssertUnwindSafe(|| {
        let path = unsafe { std::slice::from_raw_parts(path, path_len) };
        if path.contains(&0) {
            return Err(INVALID_ARGUMENT);
        }
        let path = std::str::from_utf8(path).map_err(|_| INVALID_ARGUMENT)?;
        let owner: [u8; 16] = unsafe { std::slice::from_raw_parts(owner, owner_len) }
            .try_into().map_err(|_| INVALID_ARGUMENT)?;
        let key: &[u8; 32] = unsafe { std::slice::from_raw_parts(key, key_len) }
            .try_into().map_err(|_| INVALID_ARGUMENT)?;
        if owner == [0; 16] || key == &[0; 32] {
            return Err(INVALID_ARGUMENT);
        }
        operation(Path::new(path), owner, key).map_err(|_| STORE_FAILED)
    })) {
        Ok(Ok(())) => SUCCESS,
        Ok(Err(status)) => status,
        Err(_) => INTERNAL_PANIC,
    }
}

fn create(path: &Path, owner: [u8; 16], key: &[u8; 32]) -> Result<(), ()> {
    let device = ExperimentalDevice::create_encrypted(path, owner, key).map_err(|_| ())?;
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    let signer = SignatureKeyPair::new(suite.signature_algorithm()).map_err(|_| ())?;
    signer.store(device.storage()).map_err(|_| ())?;
    let credential = CredentialWithKey {
        credential: BasicCredential::new(CREDENTIAL.to_vec()).into(),
        signature_key: signer.to_public_vec().into(),
    };
    let config = MlsGroupCreateConfig::builder()
        .ciphersuite(suite)
        .use_ratchet_tree_extension(true)
        .build();
    MlsGroup::new_with_group_id(
        &device, &signer, &config, GroupId::from_slice(GROUP_ID), credential,
    ).map_err(|_| ())?;
    Ok(())
}

fn reopen(path: &Path, owner: [u8; 16], key: &[u8; 32]) -> Result<(), ()> {
    let device = ExperimentalDevice::open_encrypted(path, owner, key).map_err(|_| ())?;
    let group = MlsGroup::load(device.storage(), &GroupId::from_slice(GROUP_ID))
        .map_err(|_| ())?.ok_or(())?;
    if !group.is_active() || group.members().count() != 1 {
        return Err(());
    }
    let member = group.members().find(|member| member.index == group.own_leaf_index())
        .ok_or(())?;
    if member.credential.serialized_content() != CREDENTIAL {
        return Err(());
    }
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    SignatureKeyPair::read(device.storage(), &member.signature_key, suite.signature_algorithm())
        .ok_or(())?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    const OWNER: [u8; 16] = [0x31; 16];
    const KEY: [u8; 32] = [0x62; 32]; // Disposable fixture; NEVER a platform secret.

    unsafe fn call(
        path: &[u8], owner: &[u8], key: &[u8],
        operation: unsafe extern "C" fn(*const u8, usize, *const u8, usize, *const u8, usize) -> i32,
    ) -> i32 {
        unsafe { operation(path.as_ptr(), path.len(), owner.as_ptr(), owner.len(), key.as_ptr(), key.len()) }
    }

    #[test]
    fn native_store_abi_reopens_group_and_rejects_invalid_keys_owners_and_paths() {
        let temporary = tempfile::tempdir().unwrap();
        let store = temporary.path().join("device.sqlite");
        let path = store.to_str().unwrap().as_bytes();
        assert_eq!(metochat_openmls_store_probe_abi_version(), 1);
        assert_eq!(unsafe { call(path, &OWNER, &KEY, metochat_openmls_store_probe_reopen) }, STORE_FAILED);
        assert!(!store.exists(), "reopening a missing file must not create one");
        assert_eq!(unsafe { call(path, &OWNER, &KEY, metochat_openmls_store_probe_create) }, SUCCESS);
        let disk = std::fs::read(&store).unwrap();
        assert_ne!(&disk[..16], b"SQLite format 3\0");
        assert_eq!(unsafe { call(path, &OWNER, &KEY, metochat_openmls_store_probe_create) }, STORE_FAILED);
        assert_eq!(unsafe { call(path, &OWNER, &[0x63; 32], metochat_openmls_store_probe_reopen) }, STORE_FAILED);
        assert_eq!(unsafe { call(path, &[0x32; 16], &KEY, metochat_openmls_store_probe_reopen) }, STORE_FAILED);
        assert_eq!(unsafe { call(path, &OWNER, &KEY, metochat_openmls_store_probe_reopen) }, SUCCESS);
        assert_eq!(unsafe { call(&[0xff], &OWNER, &KEY, metochat_openmls_store_probe_reopen) }, INVALID_ARGUMENT);
        assert_eq!(unsafe { call(b"bad\0name", &OWNER, &KEY, metochat_openmls_store_probe_reopen) }, INVALID_ARGUMENT);
        assert_eq!(unsafe { call(path, &OWNER, &[0; 32], metochat_openmls_store_probe_reopen) }, INVALID_ARGUMENT);
        assert_eq!(unsafe { call(path, &OWNER[..15], &KEY, metochat_openmls_store_probe_reopen) }, INVALID_ARGUMENT);
        assert_eq!(unsafe {
            metochat_openmls_store_probe_reopen(std::ptr::null(), path.len(), OWNER.as_ptr(),
                OWNER.len(), KEY.as_ptr(), KEY.len())
        }, INVALID_ARGUMENT);
    }
}
