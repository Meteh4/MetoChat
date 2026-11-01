//! Disposable C ABI probe for native loading. This is NOT an MLS session API or app dependency.
//! Every call creates new in-memory clients and discards their keys and group state.

use std::panic::{catch_unwind, AssertUnwindSafe};

use openmls::prelude::{tls_codec::Deserialize, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;

const ABI_VERSION: u32 = 1;
const MAX_PROBE_INPUT: usize = 16 * 1024;
const SUCCESS: i32 = 0;
const INVALID_ARGUMENT: i32 = 1;
const PROTOCOL_FAILED: i32 = 2;
const INTERNAL_PANIC: i32 = 3;

/// Returns the C ABI version, not a MetoChat wire-protocol version.
#[unsafe(no_mangle)]
pub extern "C" fn metochat_openmls_probe_abi_version() -> u32 {
    ABI_VERSION
}

/// Runs a two-provider MLS Welcome and encrypted-message exchange using caller-supplied bytes.
/// This only proves that a native caller can load the library and pass binary data to Rust.
///
/// # Safety
/// `plaintext` must point to `plaintext_len` readable bytes for the entire call. It may not be
/// null or overlap freed memory; invalid pointers are undefined behavior and cannot be caught.
/// Nothing from the group or its ephemeral keys is returned to the caller.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_openmls_probe_round_trip(
    plaintext: *const u8,
    plaintext_len: usize,
) -> i32 {
    if plaintext.is_null() || plaintext_len == 0 || plaintext_len > MAX_PROBE_INPUT {
        return INVALID_ARGUMENT;
    }
    // SAFETY: the caller guarantees the pointer and length contract above; checking for null
    // cannot validate an arbitrary non-null foreign pointer.
    let bytes = unsafe { std::slice::from_raw_parts(plaintext, plaintext_len) };
    match catch_unwind(AssertUnwindSafe(|| run_round_trip(bytes))) {
        Ok(Ok(())) => SUCCESS,
        Ok(Err(())) => PROTOCOL_FAILED,
        Err(_) => INTERNAL_PANIC,
    }
}

fn run_round_trip(content: &[u8]) -> Result<(), ()> {
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    let alice = OpenMlsRustCrypto::default();
    let bob = OpenMlsRustCrypto::default();
    let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).map_err(|_| ())?;
    let bob_signer = SignatureKeyPair::new(suite.signature_algorithm()).map_err(|_| ())?;
    alice_signer.store(alice.storage()).map_err(|_| ())?;
    bob_signer.store(bob.storage()).map_err(|_| ())?;

    let alice_credential = CredentialWithKey {
        credential: BasicCredential::new(b"probe/alice-device".to_vec()).into(),
        signature_key: alice_signer.to_public_vec().into(),
    };
    let bob_credential = CredentialWithKey {
        credential: BasicCredential::new(b"probe/bob-device".to_vec()).into(),
        signature_key: bob_signer.to_public_vec().into(),
    };
    let bob_package = KeyPackage::builder()
        .build(suite, &bob, &bob_signer, bob_credential)
        .map_err(|_| ())?;
    let config = MlsGroupCreateConfig::builder()
        .ciphersuite(suite)
        .use_ratchet_tree_extension(true)
        .build();
    let mut alice_group = MlsGroup::new_with_group_id(
        &alice,
        &alice_signer,
        &config,
        GroupId::from_slice(b"metochat-native-probe"),
        alice_credential,
    )
    .map_err(|_| ())?;
    let (_commit, welcome, _group_info) = alice_group
        .add_members(&alice, &alice_signer, &[bob_package.key_package().clone()])
        .map_err(|_| ())?;
    alice_group.merge_pending_commit(&alice).map_err(|_| ())?;
    let welcome = match MlsMessageIn::tls_deserialize_exact(welcome.to_bytes().map_err(|_| ())?)
        .map_err(|_| ())?
        .extract()
    {
        MlsMessageBodyIn::Welcome(welcome) => welcome,
        _ => return Err(()),
    };
    let join_config = MlsGroupJoinConfig::builder()
        .use_ratchet_tree_extension(true)
        .build();
    let mut bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
        .map_err(|_| ())?
        .into_group(&bob)
        .map_err(|_| ())?;

    let wire = alice_group
        .create_message(&alice, &alice_signer, content)
        .map_err(|_| ())?
        .to_bytes()
        .map_err(|_| ())?;
    let incoming = MlsMessageIn::tls_deserialize_exact(wire)
        .map_err(|_| ())?
        .try_into_protocol_message()
        .map_err(|_| ())?;
    let opened = bob_group.process_message(&bob, incoming).map_err(|_| ())?;
    if opened.credential().serialized_content() != b"probe/alice-device" {
        return Err(());
    }
    match opened.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            if message.into_bytes().as_slice() == content {
                Ok(())
            } else {
                Err(())
            }
        }
        _ => Err(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn native_probe_handles_binary_input_and_rejects_invalid_arguments() {
        assert_eq!(metochat_openmls_probe_abi_version(), 1);
        let binary = [0x00_u8, 0x41, 0xff, 0x42, 0x00];
        assert_eq!(
            unsafe { metochat_openmls_probe_round_trip(binary.as_ptr(), binary.len()) },
            SUCCESS,
        );
        assert_eq!(
            unsafe { metochat_openmls_probe_round_trip(std::ptr::null(), 1) },
            INVALID_ARGUMENT,
        );
        assert_eq!(
            unsafe { metochat_openmls_probe_round_trip(binary.as_ptr(), 0) },
            INVALID_ARGUMENT,
        );
        assert_eq!(
            unsafe { metochat_openmls_probe_round_trip(binary.as_ptr(), MAX_PROBE_INPUT + 1) },
            INVALID_ARGUMENT,
        );
    }
}
