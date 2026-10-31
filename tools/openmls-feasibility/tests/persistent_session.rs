//! Isolated persistence experiment. Never use this unencrypted SQLite provider for app keys.
//! A SQLite transaction can join MLS state and a local ciphertext outbox in this test; no
//! production crash, concurrent-writer, rollback-detection or cross-device guarantee follows.

use std::{path::Path, rc::Rc};

use openmls::prelude::{tls_codec::Deserialize, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::{OpenMlsRustCrypto, RustCrypto};
use openmls_sqlite_storage::{Codec, Connection, SqliteStorageProvider};
use rusqlite::params;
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
    connection: Rc<Connection>,
    storage: SqliteStorageProvider<JsonCodec, Rc<Connection>>,
}

impl DiskProvider {
    fn open(path: &Path) -> Self {
        // Migrations need mutable access to an owned connection. Once initialized, OpenMLS
        // and the outbox use the *same* SQLite connection so their writes can share a transaction.
        let connection = Connection::open(path).unwrap();
        let mut migration_storage = SqliteStorageProvider::<JsonCodec, Connection>::new(connection);
        migration_storage.run_migrations().unwrap();
        drop(migration_storage);

        let connection = Rc::new(Connection::open(path).unwrap());
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        Self {
            crypto: RustCrypto::default(),
            connection,
            storage,
        }
    }
}

impl OpenMlsProvider for DiskProvider {
    type CryptoProvider = RustCrypto;
    type RandProvider = RustCrypto;
    type StorageProvider = SqliteStorageProvider<JsonCodec, Rc<Connection>>;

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

// Reads opaque stored MLS state for equality only; never decode or log private material.
// Coupled to the OpenMLS 0.9 SQLite schema, not an application storage contract.
fn persisted_message_secrets(provider: &DiskProvider) -> Vec<u8> {
    provider
        .connection
        .query_row(
            "select group_data from openmls_group_data where data_type = 'message_secrets'",
            [],
            |row| row.get(0),
        )
        .unwrap()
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

struct SessionFixture {
    alice: OpenMlsRustCrypto,
    alice_signer: SignatureKeyPair,
    alice_group: MlsGroup,
    bob: DiskProvider,
    bob_signer: SignatureKeyPair,
    bob_public_key: Vec<u8>,
    bob_group: MlsGroup,
    group_id: GroupId,
    suite: Ciphersuite,
}

fn new_session(path: &Path) -> SessionFixture {
    let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
    let alice = OpenMlsRustCrypto::default();
    let bob = DiskProvider::open(path);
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
    let bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
        .unwrap()
        .into_group(&bob)
        .unwrap();
    SessionFixture {
        alice,
        alice_signer,
        alice_group,
        bob,
        bob_signer,
        bob_public_key,
        bob_group,
        group_id,
        suite,
    }
}

#[test]
fn a_device_can_reopen_its_group_and_receive_a_delayed_message() {
    let temporary = tempfile::tempdir().unwrap();
    let database_path = temporary.path().join("device.sqlite");
    let SessionFixture {
        alice,
        alice_signer,
        mut alice_group,
        bob,
        bob_signer,
        bob_public_key,
        mut bob_group,
        group_id,
        suite,
    } = new_session(&database_path);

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

#[test]
fn committed_ratchet_and_outbox_survive_reopen_but_uncommitted_work_does_not() {
    let temporary = tempfile::tempdir().unwrap();
    let database_path = temporary.path().join("sender.sqlite");
    let SessionFixture {
        alice,
        mut alice_group,
        bob,
        bob_signer,
        bob_public_key,
        mut bob_group,
        group_id,
        suite,
        ..
    } = new_session(&database_path);
    // This local table is only a stand-in for the app outbox. It stores ciphertext, not text.
    bob.connection
        .execute_batch(
            "create table test_outbox(client_id text primary key, wire blob not null check(length(wire) > 0))",
        )
        .unwrap();
    let before_ratchet = persisted_message_secrets(&bob);

    // Simulate process death after encrypting and queueing, but before COMMIT. The ciphertext
    // must never leave the device; the in-memory group has advanced and MUST be discarded.
    bob.connection.execute_batch("begin immediate").unwrap();
    {
        let not_published = bob_group
            .create_message(&bob, &bob_signer, b"never published")
            .unwrap()
            .to_bytes()
            .unwrap();
        bob.connection
            .execute(
                "insert into test_outbox(client_id, wire) values (?1, ?2)",
                params!["interrupted", not_published],
            )
            .unwrap();
    }
    drop(bob_group);
    drop(bob_signer);
    drop(bob); // SQLite rolls back its open transaction when the last connection closes.

    let bob = DiskProvider::open(&database_path);
    let empty: i64 = bob
        .connection
        .query_row("select count(*) from test_outbox", [], |row| row.get(0))
        .unwrap();
    assert_eq!(empty, 0, "uncommitted ciphertext must not enter the retry outbox");
    assert_eq!(persisted_message_secrets(&bob), before_ratchet);
    let mut bob_group = MlsGroup::load(bob.storage(), &group_id)
        .unwrap()
        .expect("the last committed MLS state must still exist");
    let bob_signer = SignatureKeyPair::read(bob.storage(), &bob_public_key, suite.signature_algorithm())
        .expect("the device signer must still exist");

    // The same SQLite connection is shared by the OpenMLS provider and the local outbox.
    // A retry must load committed wire bytes, not encrypt again under an old client id.
    bob.connection.execute_batch("begin immediate").unwrap();
    let committed = bob_group
        .create_message(&bob, &bob_signer, b"queued for delivery")
        .unwrap()
        .to_bytes()
        .unwrap();
    bob.connection
        .execute(
            "insert into test_outbox(client_id, wire) values (?1, ?2)",
            params!["client-1", &committed],
        )
        .unwrap();
    bob.connection.execute_batch("commit").unwrap();
    drop(bob_group);
    drop(bob_signer);
    drop(bob);

    let bob = DiskProvider::open(&database_path);
    assert_ne!(persisted_message_secrets(&bob), before_ratchet);
    let saved: Vec<u8> = bob
        .connection
        .query_row(
            "select wire from test_outbox where client_id = ?1",
            params!["client-1"],
            |row| row.get(0),
        )
        .unwrap();
    let retry: Vec<u8> = bob
        .connection
        .query_row(
            "select wire from test_outbox where client_id = ?1",
            params!["client-1"],
            |row| row.get(0),
        )
        .unwrap();
    assert_eq!(saved, committed);
    assert_eq!(retry, saved);
    let incoming = MlsMessageIn::tls_deserialize_exact(&saved)
        .unwrap()
        .try_into_protocol_message()
        .unwrap();
    let opened = alice_group.process_message(&alice, incoming).unwrap();
    assert_eq!(opened.credential().serialized_content(), b"bob/device-1");
    match opened.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), b"queued for delivery");
        }
        _ => panic!("unexpected MLS queued message type"),
    }

    // The sender ratchet was committed too: the next generation can be opened after restart.
    let mut bob_group = MlsGroup::load(bob.storage(), &group_id)
        .unwrap()
        .expect("committed group state must survive a restart");
    let bob_signer = SignatureKeyPair::read(bob.storage(), &bob_public_key, suite.signature_algorithm())
        .expect("the device signer must survive a restart");
    let next = bob_group
        .create_message(&bob, &bob_signer, b"next ratchet step")
        .unwrap()
        .to_bytes()
        .unwrap();
    let next = MlsMessageIn::tls_deserialize_exact(next)
        .unwrap()
        .try_into_protocol_message()
        .unwrap();
    let opened = alice_group.process_message(&alice, next).unwrap();
    match opened.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), b"next ratchet step");
        }
        _ => panic!("unexpected MLS next message type"),
    }
}
