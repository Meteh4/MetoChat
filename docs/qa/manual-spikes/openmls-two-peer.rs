// Manual synthetic feasibility only; no production identities, network or security design.
// Adapted from OpenMLS v0.9.2 quick start and book_code.rs (MIT):
// https://github.com/openmls/openmls/blob/v0.9.2/openmls/src/lib.rs
// https://github.com/openmls/openmls/blob/v0.9.2/openmls/tests/book_code.rs
use openmls::prelude::{tls_codec::*, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::Duration;

const SUITE: Ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
const MAX_FRAME: usize = 1024 * 1024;

fn send(stream: &mut TcpStream, bytes: &[u8]) {
    assert!(bytes.len() <= MAX_FRAME, "frame too large");
    stream.write_all(&(bytes.len() as u32).to_be_bytes()).expect("frame header");
    stream.write_all(bytes).expect("frame payload");
}
fn receive(stream: &mut TcpStream) -> Vec<u8> {
    let mut header = [0; 4];
    stream.read_exact(&mut header).expect("read frame header");
    let len = u32::from_be_bytes(header) as usize;
    assert!(len <= MAX_FRAME, "frame too large");
    let mut bytes = vec![0; len];
    stream.read_exact(&mut bytes).expect("read frame payload");
    bytes
}
fn credential(name: &[u8], provider: &OpenMlsRustCrypto) -> (CredentialWithKey, SignatureKeyPair) {
    let key = SignatureKeyPair::new(SUITE.signature_algorithm()).expect("create signing key");
    key.store(provider.storage()).expect("store signing key");
    (CredentialWithKey { credential: BasicCredential::new(name.to_vec()).into(),
        signature_key: key.public().into() }, key)
}
fn send_message(stream: &mut TcpStream, group: &mut MlsGroup, provider: &OpenMlsRustCrypto,
    key: &SignatureKeyPair, text: &[u8]) {
    let message = group.create_message(provider, key, text).expect("create message");
    send(stream, &message.to_bytes().expect("serialize message"));
}
fn receive_message(stream: &mut TcpStream, group: &mut MlsGroup, provider: &OpenMlsRustCrypto,
    expected: &[u8]) {
    let decoded = MlsMessageIn::tls_deserialize_exact(receive(stream)).expect("decode message");
    let protocol = decoded.try_into_protocol_message().expect("protocol message");
    let message = group.process_message(provider, protocol).expect("process message");
    match message.into_content() {
        ProcessedMessageContent::ApplicationMessage(content) =>
            assert_eq!(content.into_bytes(), expected, "message mismatch"),
        _ => panic!("expected application message"),
    }
}
fn main() {
    let role = std::env::args().nth(1).expect("expected alice or bob");
    assert!(role == "alice" || role == "bob", "expected alice or bob");
    let mut stream = TcpStream::connect("127.0.0.1:43827").expect("connect local relay");
    stream.set_read_timeout(Some(Duration::from_secs(90))).expect("read timeout");
    stream.set_write_timeout(Some(Duration::from_secs(90))).expect("write timeout");
    let provider = OpenMlsRustCrypto::default();
    let (cred, key) = credential(role.as_bytes(), &provider);
    if role == "bob" {
        let kp = KeyPackage::builder().build(SUITE, &provider, &key, cred).expect("key package");
        send(&mut stream, &kp.key_package().tls_serialize_detached().expect("serialize key package"));
        let incoming = MlsMessageIn::tls_deserialize_exact(receive(&mut stream)).expect("decode welcome");
        let welcome = match incoming.extract() {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("expected welcome"),
        };
        let mut group = StagedWelcome::new_from_welcome(&provider, &MlsGroupJoinConfig::default(),
            welcome, None).expect("stage welcome").into_group(&provider).expect("join");
        println!("bob joined epoch {}", group.epoch().as_u64());
        receive_message(&mut stream, &mut group, &provider, b"synthetic hello");
        println!("bob opened alice message");
        send_message(&mut stream, &mut group, &provider, &key, b"synthetic reply");
        println!("bob sent reply");
    } else {
        let incoming = KeyPackageIn::tls_deserialize_exact(receive(&mut stream)).expect("decode key package");
        let kp = incoming.validate(provider.crypto(), ProtocolVersion::Mls10).expect("validate key package");
        let config = MlsGroupCreateConfig::builder().ciphersuite(SUITE)
            .use_ratchet_tree_extension(true).build();
        let mut group = MlsGroup::new(&provider, &key, &config, cred).expect("create group");
        let (_, welcome, _) = group.add_members(&provider, &key, core::slice::from_ref(&kp))
            .expect("add member");
        group.merge_pending_commit(&provider).expect("merge commit");
        send(&mut stream, &welcome.tls_serialize_detached().expect("serialize welcome"));
        println!("alice committed epoch {}", group.epoch().as_u64());
        send_message(&mut stream, &mut group, &provider, &key, b"synthetic hello");
        println!("alice sent message");
        receive_message(&mut stream, &mut group, &provider, b"synthetic reply");
        println!("alice opened bob reply");
    }
}
