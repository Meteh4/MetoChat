//! Isolated persistence experiment. Never use this unencrypted SQLite provider for app keys.
//! No transaction joins MLS ratchet changes to an application outbox yet.

use std::path::Path;

use openmls::prelude::{tls_codec::Deserialize, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::{OpenMlsRustCrypto, RustCrypto};
use openmls_sqlite_storage::{Codec, Connection, SqliteStorageProvider};
use serde::{de::DeserializeOwned, Serialize};

#[derive(Default)]
struct JsonCodec;

impl Codec for JsonCodec {
    type Error = serde_json::Error;

    fn to_vec<T: Serialize>(value: &T) -> Result<Vec<u8>, Self::Error> {
        serde_json::to_vec(value)
    }

    fn from_slice<T: DeserializeOwned>(bytes: &[u8]) -> Result<T, Self::Error> {
        serde_json::from_slice(bytes)
    }
}

struct DiskProvider {
    crypto: RustCrypto,
    storage: SqliteStorageProvider<JsonCodec, Connection>,
}

impl DiskProvider {
    fn open(path: &Path) -> Self {
        let connection = Connection::open(path).unwrap();
        let mut storage = SqliteStorageProvider::<JsonCodec, Connection>::new(connection);
        storage.run_migrations().unwrap();
        Self {
            crypto: RustCrypto::default(),
            storage,
        }
    }
}

impl OpenMlsProvider for DiskProvider {
    type CryptoProvider = RustCrypto;
    type RandProvider = RustCrypto;
    type StorageProvider = SqliteStorageProvider<JsonCodec, Connection>;

    fn crypto(&self) -> &Self::CryptoProvider {
        &self.crypto
    }

    fn rand(&self) -> &Self::RandProvider {
        &self.crypto
    }

    fn storage(&self) -> &Self::StorageProvider {
        &self.storage
    }
}

fn open_alice_message(group: &mut MlsGroup, provider: &DiskProvider, wire: &[u8], expected: &[u8]) {
    let incoming = MlsMessageIn::tls_deserialize_exact(wire)
        .unwrap()
        .try_into_protocol_message()
        .unwrap();
    let message = group.process_message(provider, incoming).unwrap();
    assert_eq!(message.credential().serialized_content(), b"alice/device-1");
    match message.into_content() {
        ProcessedMessageContent::ApplicationMessage(content) => {
            let opened = content.into_bytes();
            assert_eq!(opened.as_slice(), expected);
        }
        _ => panic!("unexpected MLS application message type"),
    }
}

#[test]
fn a_device_can_reopen_its_group_and_receive_a_delayed_message() {
    let temporary = tempfile::tempdir().unwrap();
    let database_path = temporary.path().join("device.sqlite");
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    let alice = OpenMlsRustCrypto::default();
    let bob = DiskProvider::open(&database_path);
    let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
    let bob_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
    alice_signer.store(alice.storage()).unwrap();
    bob_signer.store(bob.storage()).unwrap();
    let bob_public_key = bob_signer.to_public_vec();

    let alice_credential = CredentialWithKey {
        credential: BasicCredential::new(b"alice/device-1".to_vec()).into(),
        signature_key: alice_signer.to_public_vec().into(),
    };
    let bob_credential = CredentialWithKey {
        credential: BasicCredential::new(b"bob/device-1".to_vec()).into(),
        signature_key: bob_public_key.clone().into(),
    };
    let bob_package = KeyPackage::builder()
        .build(suite, &bob, &bob_signer, bob_credential)
        .unwrap();
    let config = MlsGroupCreateConfig::builder()
        .ciphersuite(suite)
        .use_ratchet_tree_extension(true)
        .build();
    let mut alice_group = MlsGroup::new_with_group_id(
        &alice,
        &alice_signer,
        &config,
        GroupId::from_slice(b"metochat-feasibility-restart"),
        alice_credential,
    )
    .unwrap();
    let group_id = alice_group.group_id().clone();
    let (_commit, welcome, _group_info) = alice_group
        .add_members(&alice, &alice_signer, &[bob_package.key_package().clone()])
        .unwrap();
    alice_group.merge_pending_commit(&alice).unwrap();
    let welcome = match MlsMessageIn::tls_deserialize_exact(welcome.to_bytes().unwrap())
        .unwrap()
        .extract()
    {
        MlsMessageBodyIn::Welcome(welcome) => welcome,
        _ => panic!("unexpected MLS welcome message type"),
    };
    let join_config = MlsGroupJoinConfig::builder()
        .use_ratchet_tree_extension(true)
        .build();
    let mut bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
        .unwrap()
        .into_group(&bob)
        .unwrap();

    let before_restart = alice_group
        .create_message(&alice, &alice_signer, b"first encrypted message")
        .unwrap()
        .to_bytes()
        .unwrap();
    open_alice_message(
        &mut bob_group,
        &bob,
        &before_restart,
        b"first encrypted message",
    );
    let delayed = alice_group
        .create_message(&alice, &alice_signer, b"delivered after restart")
        .unwrap()
        .to_bytes()
        .unwrap();

    // The receiving state and the device's signer must come from the reopened database,
    // not from an in-memory group or the original key pair still held by the process.
    drop(bob_group);
    drop(bob_signer);
    drop(bob);
    let bob = DiskProvider::open(&database_path);
    let bob_signer = SignatureKeyPair::read(
        bob.storage(),
        &bob_public_key,
        suite.signature_algorithm(),
    )
    .expect("the device signer must survive a restart");
    let mut bob_group = MlsGroup::load(bob.storage(), &group_id)
        .unwrap()
        .expect("the group state must survive a restart");
    open_alice_message(&mut bob_group, &bob, &delayed, b"delivered after restart");

    // Sending with the reloaded signer exercises more than just receiving from a saved tree.
    let reply = bob_group
        .create_message(&bob, &bob_signer, b"reply after restart")
        .unwrap()
        .to_bytes()
        .unwrap();
    let reply = MlsMessageIn::tls_deserialize_exact(reply)
        .unwrap()
        .try_into_protocol_message()
        .unwrap();
    let opened = alice_group.process_message(&alice, reply).unwrap();
    assert_eq!(opened.credential().serialized_content(), b"bob/device-1");
    match opened.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), b"reply after restart");
        }
        _ => panic!("unexpected MLS reply message type"),
    }
}
