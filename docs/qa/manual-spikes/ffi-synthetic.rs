// Manual FFI feasibility spike, not production cryptography or a security test suite.
// Only fixed synthetic bytes are handled. Nothing here accepts or returns a real key.
use std::panic::{catch_unwind, AssertUnwindSafe};
use zeroize::Zeroizing;

// The synthetic bytes remain in a Rust-owned wrapper; the FFI returns only a status.
// Zeroizing requests clearing on drop, but this is not a memory-forensics proof:
// copies, registers, aborts, panic handlers, allocators and OS behavior remain concerns.
#[no_mangle]
pub extern "C" fn synthetic_key_boundary() -> i32 {
    match catch_unwind(AssertUnwindSafe(|| {
        let key = Zeroizing::new([0x42_u8; 32]);
        if key[0] == 0x42 && key.len() == 32 { 1 } else { 0 }
    })) {
        Ok(status) => status,
        Err(_) => -1,
    }
}

// Deliberate fixed-message panic, caught before returning across the C ABI.
// This requires a Rust build configured for panic=unwind; aborts cannot be caught.
#[no_mangle]
pub extern "C" fn synthetic_caught_panic() -> i32 {
    match catch_unwind(AssertUnwindSafe(|| panic!("intentional synthetic panic"))) {
        Ok(()) => 0,
        Err(_) => -1,
    }
}
