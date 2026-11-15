// Synthetic JNI result only. No production secrets, OpenMLS, or vault involved.
// The first two arguments are opaque JNIEnv* and jclass; neither is dereferenced.
#[no_mangle]
pub extern "system" fn Java_com_metoly_manualrustchain_MainActivity_syntheticStatus(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
) -> i32 {
    42
}
