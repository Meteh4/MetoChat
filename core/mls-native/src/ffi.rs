//! Version-1 C ABI for **device enrollment**. Version-2 session calls live in `session_ffi`.
//! All pointers and lengths are caller-controlled; see `include/metochat_mls_native.h`.

use std::{panic::{catch_unwind, AssertUnwindSafe}, path::Path, ptr};

use crate::{DirectoryObservation, MlsDeviceStore, ObservedDevice, StoreError};

const OK: i32 = 0;
const INVALID: i32 = 1;
const MISSING: i32 = 2;
const LOCKED: i32 = 3;
const WRONG_OWNER: i32 = 4;
const UNAVAILABLE: i32 = 5;
const INTERNAL: i32 = 6;
const MAX_PATH: usize = 4096;
const MAX_DEVICE: usize = 128;
const MAX_ROSTER: usize = 2 + 256 * (1 + MAX_DEVICE + 32);

/// A library-owned buffer of public KeyPackage data. Release with `metochat_mls_v1_free_buffer`
/// exactly once, even if parsing fails. An empty queue is represented by NULL + zero length.
#[repr(C)]
pub struct MlsPublicBuffer {
    pub data: *mut u8,
    pub length: usize,
}

#[unsafe(no_mangle)]
pub extern "C" fn metochat_mls_v1_abi_version() -> u32 { 1 }

/// # Safety
/// Valid non-overlapping memory is required for all input/output pointer+length pairs. The host
/// owns `key` and must provide a 32-byte OS-protected key. `out` must be valid and initialized by
/// this function; its returned handle is used from exactly one serialized native thread.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_create(
    path: *const u8, path_len: usize, owner: *const u8, owner_len: usize,
    device: *const u8, device_len: usize, key: *const u8, key_len: usize,
    out: *mut *mut MlsDeviceStore,
) -> i32 {
    unsafe { open_or_create(true, path, path_len, owner, owner_len, device, device_len, key, key_len, out) }
}

/// # Safety
/// Same pointer, single-thread and lifetime contract as `metochat_mls_v1_create`. Never call
/// create as a fallback after a failed open: missing/changed keys require explicit recovery.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_open(
    path: *const u8, path_len: usize, owner: *const u8, owner_len: usize,
    device: *const u8, device_len: usize, key: *const u8, key_len: usize,
    out: *mut *mut MlsDeviceStore,
) -> i32 {
    unsafe { open_or_create(false, path, path_len, owner, owner_len, device, device_len, key, key_len, out) }
}

#[allow(clippy::too_many_arguments)]
unsafe fn open_or_create(
    create: bool, path: *const u8, path_len: usize, owner: *const u8, owner_len: usize,
    device: *const u8, device_len: usize, key: *const u8, key_len: usize,
    out: *mut *mut MlsDeviceStore,
) -> i32 {
    if out.is_null() { return INVALID; }
    // SAFETY: caller supplies writable `out`. Reset before any fallible operation.
    unsafe { *out = ptr::null_mut(); }
    guard(|| {
        if owner_len != 16 || key_len != 32 { return Err(INVALID); }
        let path = unsafe { read_input(path, path_len, MAX_PATH)? };
        let device = unsafe { read_input(device, device_len, MAX_DEVICE)? };
        let owner_bytes = unsafe { read_input(owner, owner_len, 16)? };
        let key_bytes = unsafe { read_input(key, key_len, 32)? };
        let path = std::str::from_utf8(path).map_err(|_| INVALID)?;
        let device = std::str::from_utf8(device).map_err(|_| INVALID)?;
        let owner: [u8; 16] = owner_bytes.try_into().map_err(|_| INVALID)?;
        let key: &[u8; 32] = key_bytes.try_into().map_err(|_| INVALID)?;
        let store = if create {
            MlsDeviceStore::create(Path::new(path), owner, device, key)
        } else {
            MlsDeviceStore::open(Path::new(path), owner, device, key)
        }.map_err(status)?;
        // SAFETY: caller owns one non-null output slot and later calls close exactly once.
        unsafe { *out = Box::into_raw(Box::new(store)); }
        Ok(())
    })
}

/// # Safety
/// `handle` must be the sole live handle returned by this library. Call once only, with no
/// outstanding operations. Passing an arbitrary pointer or closing twice is undefined behavior.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_close(handle: *mut MlsDeviceStore) -> i32 {
    if handle.is_null() { return INVALID; }
    guard(|| {
        // SAFETY: the host transfers the unique handle back exactly once.
        unsafe { drop(Box::from_raw(handle)); }
        Ok(())
    })
}

/// # Safety
/// `handle` must be live and not concurrently accessed; `out_key` points to 32 writable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_signature_key(
    handle: *const MlsDeviceStore, out_key: *mut u8, out_len: usize,
) -> i32 {
    if handle.is_null() || out_key.is_null() || out_len != 32 { return INVALID; }
    guard(|| {
        // SAFETY: required live handle and 32 writable bytes are supplied by the host.
        unsafe { ptr::copy_nonoverlapping((*handle).signature_key().as_ptr(), out_key, 32); }
        Ok(())
    })
}

/// Record a COMPLETE device roster as first-observed (not verified), or refuse any changed key,
/// device set, or older revision. Output: 0 first-observed UNVERIFIED, 1 unchanged UNVERIFIED,
/// 2 changed, 3 rollback. No outcome independently verifies the server's directory.
///
/// # Safety
/// `handle` must be live and serialized; `user_id` points to 16 UUID bytes; `roster` is a
/// readable buffer of 2-byte BE count (1..256), then each 1-byte device ID length (8..128),
/// that many ASCII device ID bytes, and 32 public signing-key bytes. `out_observation` is a
/// writable uint32; initialized to UINT32_MAX, replaced only on success. Invalid pointers
/// are undefined behavior.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_observe_directory(
    handle: *const MlsDeviceStore, user_id: *const u8, user_id_len: usize,
    revision: i64, roster: *const u8, roster_len: usize, out_observation: *mut u32,
) -> i32 {
    if handle.is_null() || out_observation.is_null() || user_id_len != 16 { return INVALID; }
    unsafe { *out_observation = u32::MAX; }
    guard(|| {
        let user: [u8; 16] = unsafe { read_input(user_id, user_id_len, 16)? }
            .try_into().map_err(|_| INVALID)?;
        let bytes = unsafe { read_input(roster, roster_len, MAX_ROSTER)? };
        if bytes.len() < 2 { return Err(INVALID); }
        let count = u16::from_be_bytes([bytes[0], bytes[1]]) as usize;
        if !(1..=256).contains(&count) { return Err(INVALID); }
        let mut cursor = 2;
        let mut devices = Vec::with_capacity(count);
        for _ in 0..count {
            if cursor >= bytes.len() { return Err(INVALID); }
            let length = bytes[cursor] as usize;
            cursor += 1;
            if !(8..=128).contains(&length) || bytes.len() - cursor < length + 32 {
                return Err(INVALID);
            }
            let device_id = std::str::from_utf8(&bytes[cursor..cursor + length])
                .map_err(|_| INVALID)?.to_owned();
            cursor += length;
            let signature_key = bytes[cursor..cursor + 32].try_into().map_err(|_| INVALID)?;
            cursor += 32;
            devices.push(ObservedDevice { device_id, signature_key });
        }
        if cursor != bytes.len() { return Err(INVALID); }
        let observation = unsafe { (*handle).observe_directory(user, revision, &devices) }
            .map_err(status)?;
        let code = match observation {
            DirectoryObservation::FirstObservedUnverified => 0,
            DirectoryObservation::UnchangedUnverified => 1,
            DirectoryObservation::Changed => 2,
            DirectoryObservation::Rollback => 3,
        };
        unsafe { *out_observation = code; }
        Ok(())
    })
}

/// # Safety
/// `handle` must be live and serialized. An invalid expiry/count does not change the store.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_generate_packages(
    handle: *const MlsDeviceStore, count: usize, expiry: i64, now: i64,
) -> i32 {
    if handle.is_null() { return INVALID; }
    guard(|| {
        // SAFETY: the host guarantees a live, uniquely serialized handle.
        unsafe { (*handle).generate_packages(count, expiry, now) }.map_err(status)?;
        Ok(())
    })
}

/// Returns unpublished public packages as: u32 BE count, then each 32-byte hash reference,
/// i64 BE expiry, u32 BE wire length, and that many raw MLS KeyPackage bytes. No private keys or
/// message content are exposed. Max 100 packages; allocate/free with this library only.
///
/// # Safety
/// `handle` must be live and serialized; `out` points to one writable MlsPublicBuffer. The
/// caller must free a non-null buffer exactly once with the unchanged data AND length fields.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_unpublished_packages(
    handle: *const MlsDeviceStore, now: i64, out: *mut MlsPublicBuffer,
) -> i32 {
    if handle.is_null() || out.is_null() { return INVALID; }
    // SAFETY: caller provides one writable output struct.
    unsafe { *out = MlsPublicBuffer { data: ptr::null_mut(), length: 0 }; }
    guard(|| {
        // SAFETY: host guarantees a live, serialized handle.
        let packages = unsafe { (*handle).unpublished_packages(now) }.map_err(status)?;
        if packages.is_empty() { return Ok(()); }
        let mut bytes = Vec::with_capacity(4 + packages.len() * 64);
        bytes.extend_from_slice(&(packages.len() as u32).to_be_bytes());
        for package in packages {
            bytes.extend_from_slice(&package.reference);
            bytes.extend_from_slice(&package.expires_at_unix_seconds.to_be_bytes());
            bytes.extend_from_slice(&(package.wire.len() as u32).to_be_bytes());
            bytes.extend_from_slice(&package.wire);
        }
        let owned = bytes.into_boxed_slice();
        // SAFETY: the matching free function reconstructs this exact boxed slice.
        unsafe { *out = MlsPublicBuffer { length: owned.len(), data: Box::into_raw(owned) as *mut u8 }; }
        Ok(())
    })
}

/// # Safety
/// `handle` must be live and serialized; `reference` must point to 32 readable bytes. Call only
/// after the server confirms publication of this exact reference (including batch responses).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_mark_published(
    handle: *const MlsDeviceStore, reference: *const u8, reference_len: usize,
) -> i32 {
    if handle.is_null() || reference_len != 32 { return INVALID; }
    guard(|| {
        let bytes = unsafe { read_input(reference, reference_len, 32)? };
        let reference: [u8; 32] = bytes.try_into().map_err(|_| INVALID)?;
        // SAFETY: the host guarantees a live, serialized handle.
        unsafe { (*handle).mark_published(reference) }.map_err(status)?;
        Ok(())
    })
}

/// Atomically acknowledge an entire successful `publish_mls_key_packages` batch. A duplicate,
/// unknown or already-acknowledged ref leaves ALL refs in the batch unacknowledged.
///
/// # Safety
/// `handle` must be live and serialized. `references` is exactly count * 32 readable bytes,
/// with count in 1..=25. Call only after the server confirms the entire batch.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_mark_published_batch(
    handle: *const MlsDeviceStore, references: *const u8, count: usize,
) -> i32 {
    if handle.is_null() || !(1..=25).contains(&count) { return INVALID; }
    guard(|| {
        let bytes = unsafe { read_input(references, count * 32, 25 * 32)? };
        let mut batch = Vec::with_capacity(count);
        for chunk in bytes.chunks_exact(32) {
            batch.push(chunk.try_into().map_err(|_| INVALID)?);
        }
        // SAFETY: the host guarantees a live, serialized handle.
        unsafe { (*handle).mark_published_batch(&batch) }.map_err(status)?;
        Ok(())
    })
}

/// # Safety
/// `data` and `length` must be the unchanged pair returned by `unpublished_packages`. Passing
/// an arbitrary pointer, a mismatched length, or freeing twice is undefined behavior. NULL+0
/// (the empty queue) is accepted as a no-op.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v1_free_buffer(data: *mut u8, length: usize) -> i32 {
    if data.is_null() { return if length == 0 { OK } else { INVALID }; }
    if length == 0 { return INVALID; }
    guard(|| {
        // SAFETY: caller returns the unique Box<[u8]> pointer and exact length from this API.
        unsafe { drop(Box::from_raw(ptr::slice_from_raw_parts_mut(data, length))); }
        Ok(())
    })
}

unsafe fn read_input<'a>(pointer: *const u8, length: usize, maximum: usize) -> Result<&'a [u8], i32> {
    if pointer.is_null() || length == 0 || length > maximum { return Err(INVALID); }
    // SAFETY: the external caller promises that the pointed-to memory is readable for `length`.
    Ok(unsafe { std::slice::from_raw_parts(pointer, length) })
}

fn guard(operation: impl FnOnce() -> Result<(), i32>) -> i32 {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(Ok(())) => OK,
        Ok(Err(error)) => error,
        Err(_) => INTERNAL,
    }
}

fn status(error: StoreError) -> i32 {
    match error {
        StoreError::InvalidInput | StoreError::PackageLimit => INVALID,
        StoreError::Missing | StoreError::AlreadyExists => MISSING,
        StoreError::LockedOrCorrupt | StoreError::IncompleteIdentity => LOCKED,
        StoreError::WrongOwnerOrInstallation => WRONG_OWNER,
        StoreError::CipherUnavailable => UNAVAILABLE,
        StoreError::Storage | StoreError::Protocol => INTERNAL,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn abi_protects_output_on_rejected_inputs_and_round_trips_exact_public_wire() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("ffi.db");
        let path_bytes = path.to_str().unwrap().as_bytes();
        let owner = [0x55; 16];
        let key = [0x99; 32]; // Test fixture, never a real device/vault key.
        let device = b"ffi-device-01";
        let mut handle: *mut MlsDeviceStore = ptr::null_mut();
        // SAFETY: all passed pointers are live and lengths match their allocations.
        unsafe {
            assert_eq!(metochat_mls_v1_create(path_bytes.as_ptr(), path_bytes.len(),
                owner.as_ptr(), owner.len(), device.as_ptr(), device.len(),
                key.as_ptr(), key.len() - 1, &mut handle), INVALID);
            assert!(handle.is_null());
            assert!(!path.exists());
            assert_eq!(metochat_mls_v1_create(path_bytes.as_ptr(), path_bytes.len(),
                owner.as_ptr(), owner.len(), device.as_ptr(), device.len(),
                key.as_ptr(), key.len(), &mut handle), OK);
            assert!(!handle.is_null());
            let mut public_key = [0; 32];
            assert_eq!(metochat_mls_v1_signature_key(handle, public_key.as_mut_ptr(), 32), OK);
            assert_ne!(public_key, [0; 32]);
            let peer = [0x44; 16];
            let peer_device = b"peer-phone-01";
            let mut roster = vec![0, 1, peer_device.len() as u8];
            roster.extend_from_slice(peer_device);
            roster.extend_from_slice(&[0x33; 32]);
            let mut observation = u32::MAX;
            let observe = |revision: i64, bytes: &[u8], output: &mut u32| {
                metochat_mls_v1_observe_directory(handle, peer.as_ptr(), 16,
                    revision, bytes.as_ptr(), bytes.len(), output)
            };
            assert_eq!(observe(1, &roster, &mut observation), OK);
            assert_eq!(observation, 0); // First contact is not independently verified.
            assert_eq!(observe(2, &roster, &mut observation), OK);
            assert_eq!(observation, 1);
            let last = roster.len() - 1;
            roster[last] ^= 0xff;
            assert_eq!(observe(3, &roster, &mut observation), OK);
            assert_eq!(observation, 2);
            assert_eq!(observe(0, &roster, &mut observation), INVALID);
            assert_eq!(observation, u32::MAX);
            assert_eq!(metochat_mls_v1_generate_packages(handle, 1, 2_000_000, 1_000_000), OK);
            let mut buffer = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
            assert_eq!(metochat_mls_v1_unpublished_packages(handle, 1_000_000, &mut buffer), OK);
            let bytes = std::slice::from_raw_parts(buffer.data, buffer.length);
            assert_eq!(&bytes[0..4], &1u32.to_be_bytes());
            let reference: [u8; 32] = bytes[4..36].try_into().unwrap();
            assert_eq!(i64::from_be_bytes(bytes[36..44].try_into().unwrap()), 2_000_000);
            let wire_len = u32::from_be_bytes(bytes[44..48].try_into().unwrap()) as usize;
            assert_eq!(bytes.len(), wire_len + 48);
            assert_eq!(metochat_mls_v1_free_buffer(buffer.data, buffer.length), OK);
            assert_eq!(metochat_mls_v1_mark_published(handle, reference.as_ptr(), 32), OK);
            assert_eq!(metochat_mls_v1_unpublished_packages(handle, 1_000_000, &mut buffer), OK);
            assert!(buffer.data.is_null());
            assert_eq!(buffer.length, 0);
            assert_eq!(metochat_mls_v1_close(handle), OK);
            handle = ptr::null_mut();
            assert_eq!(metochat_mls_v1_open(path_bytes.as_ptr(), path_bytes.len(),
                owner.as_ptr(), owner.len(), device.as_ptr(), device.len(),
                key.as_ptr(), key.len(), &mut handle), OK);
            assert_eq!(metochat_mls_v1_close(handle), OK);
        }
    }
}
