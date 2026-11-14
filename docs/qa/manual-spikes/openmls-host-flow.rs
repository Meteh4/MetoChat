// Owner-run, in-memory host feasibility spike. Not production code or a test suite.
// Adapted from OpenMLS v0.9.2 quick start and book_code.rs (MIT):
// https://github.com/openmls/openmls/blob/v0.9.2/openmls/src/lib.rs
// https://github.com/openmls/openmls/blob/v0.9.2/openmls/tests/book_code.rs
use openmls::prelude::{tls_codec::*, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;

fn credential(
    name: &[u8],
    suite: Ciphersuite,
    provider: &OpenMlsRustCrypto,
) -> (CredentialWithKey, SignatureKeyPair) {
    let key = SignatureKeyPair::new(suite.signature_algorithm()).expect("create signing key");
    key.store(provider.storage()).expect("store signing key");
    let credential = CredentialWithKey {
        credential: BasicCredential::new(name.to_vec()).into(),
        signature_key: key.public().into(),
    };
    (credential, key)
}

fn deliver(sender: &mut MlsGroup, receiver: &mut MlsGroup,
    source: &OpenMlsRustCrypto, destination: &OpenMlsRustCrypto,
    key: &SignatureKeyPair, plaintext: &[u8]) {
    let message = sender.create_message(source, key, plaintext).expect("create message");
    let encoded = message.to_bytes().expect("serialize message");
    let decoded = MlsMessageIn::tls_deserialize_exact(encoded).expect("deserialize message");
    let protocol = decoded.try_into_protocol_message().expect("protocol message");
    let received = receiver.process_message(destination, protocol).expect("process message");
    match received.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), plaintext, "message mismatch");
        }
        _ => panic!("expected application message"),
    }
}

fn main() {
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    let alice_provider = OpenMlsRustCrypto::default();
    let bob_provider = OpenMlsRustCrypto::default();
    let (alice_credential, alice_key) = credential(b"synthetic-alice", suite, &alice_provider);
    let (bob_credential, bob_key) = credential(b"synthetic-bob", suite, &bob_provider);
    let package = KeyPackage::builder()
        .build(suite, &bob_provider, &bob_key, bob_credential)
        .expect("create key package");
    let mut alice = MlsGroup::new(&alice_provider, &alice_key,
        &MlsGroupCreateConfig::default(), alice_credential).expect("create group");
    let (_, welcome, _) = alice.add_members(&alice_provider, &alice_key,
        core::slice::from_ref(package.key_package())).expect("add member");
    alice.merge_pending_commit(&alice_provider).expect("merge commit");
    let encoded = welcome.tls_serialize_detached().expect("serialize welcome");
    let decoded = MlsMessageIn::tls_deserialize(&mut encoded.as_slice()).expect("deserialize welcome");
    let welcome = match decoded.extract() {
        MlsMessageBodyIn::Welcome(welcome) => welcome,
        _ => panic!("expected welcome"),
    };
    let mut bob = StagedWelcome::new_from_welcome(&bob_provider, &MlsGroupJoinConfig::default(),
        welcome, Some(alice.export_ratchet_tree().into()))
        .expect("stage welcome").into_group(&bob_provider).expect("join group");
    assert_eq!(alice.epoch_authenticator().as_slice(), bob.epoch_authenticator().as_slice(),
        "epoch authenticators differ");
    deliver(&mut alice, &mut bob, &alice_provider, &bob_provider, &alice_key, b"synthetic hello");
    deliver(&mut bob, &mut alice, &bob_provider, &alice_provider, &bob_key, b"synthetic reply");
    println!("Synthetic host MLS flow completed in both directions");
}
