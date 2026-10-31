//! Isolated, non-shipping MLS sender/outbox slice. The SQLite provider stores private MLS keys
//! **without encryption**. Do not use this database, ABI, or wire envelope in an application.
//!
//! The caller must provision independently authenticated device pins and a conversation/group
//! binding before sending; a server directory response is not sufficient evidence. This slice
//! deliberately has no network, receive, key-package publication, commit delivery, at-rest key,
//! or local-history API. It only returns ciphertext after the MLS state and outbox commit together.

use std::{collections::BTreeSet, path::Path, rc::Rc};

use openmls::prelude::{tls_codec::Deserialize, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::RustCrypto;
use openmls_sqlite_storage::{Codec, Connection, SqliteStorageProvider};
use rusqlite::{params, OptionalExtension};
use serde::{de::DeserializeOwned, Serialize};

/// Experimental application payload version, NOT an approved MetoChat wire protocol.
pub const EXPERIMENTAL_VERSION: u8 = 1;
const MAGIC: &[u8; 4] = b"MCML";
const HEADER_LEN: usize = 4 + 1 + 16 + 16 + 8 + 4;
pub(crate) const MAX_CONTENT: usize = 64 * 1024;
const MAX_MEMBERS: usize = 256;
const MAX_CREDENTIAL: usize = 256;
const MAX_SIGNATURE_KEY: usize = 256;

const SCHEMA: &str = "
    create table if not exists experimental_device_pins (
        credential blob primary key not null check(length(credential) between 1 and 256),
        signature_key blob not null check(length(signature_key) between 1 and 256)
    );
    create table if not exists experimental_group_bindings (
        conversation_id blob primary key not null check(length(conversation_id) = 16),
        group_id blob not null unique check(length(group_id) between 1 and 256)
    );
    create table if not exists experimental_outbox (
        client_id blob primary key not null check(length(client_id) = 16),
        conversation_id blob not null check(length(conversation_id) = 16),
        group_id blob not null check(length(group_id) between 1 and 256),
        epoch blob not null check(length(epoch) = 8),
        version integer not null check(version = 1),
        roster blob not null check(length(roster) > 2),
        wire blob not null check(length(wire) > 0)
    );
    create table if not exists experimental_inbox (
        group_id blob not null check(length(group_id) between 1 and 256),
        client_id blob not null check(length(client_id) = 16),
        conversation_id blob not null check(length(conversation_id) = 16),
        epoch blob not null check(length(epoch) = 8),
        version integer not null check(version = 1),
        sender_credential blob not null check(length(sender_credential) between 1 and 256),
        sender_signature_key blob not null check(length(sender_signature_key) between 1 and 256),
        wire blob not null check(length(wire) > 0),
        sealed_content blob not null check(length(sealed_content) >= 29),
        primary key (group_id, client_id),
        unique (group_id, wire)
    );
";

#[derive(Debug, PartialEq, Eq)]
pub enum SendError {
    Storage,
    InvalidInput,
    MissingGroup,
    InactiveGroup,
    UnboundConversation,
    UntrustedMember,
    DuplicateMember,
    WrongSigner,
    DuplicateClientId,
    MissingOutbox,
    StaleOutbox,
    CorruptOutbox,
    EncryptedStoreUnavailable,
    EncryptedStoreLocked,
    EncryptedStoreAlreadyExists,
    EncryptedStoreMissing,
    EncryptedStoreWrongOwner,
    Protocol,
}

impl From<rusqlite::Error> for SendError {
    fn from(_: rusqlite::Error) -> Self {
        Self::Storage
    }
}

/// Only ciphertext and public routing/identity metadata; never plaintext or a secret key.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PreparedMessage {
    pub client_id: [u8; 16],
    pub conversation_id: [u8; 16],
    pub group_id: Vec<u8>,
    pub epoch: u64,
    pub version: u8,
    /// Canonical list of device credentials and pinned signing keys at encryption time.
    pub roster: Vec<u8>,
    pub wire: Vec<u8>,
}

/// The application payload *inside* the MLS ciphertext, with strictly parsed routing fields.
#[derive(Debug, PartialEq, Eq)]
pub struct ApplicationPayload<'a> {
    pub conversation_id: [u8; 16],
    pub client_id: [u8; 16],
    pub epoch: u64,
    pub content: &'a [u8],
}

impl<'a> ApplicationPayload<'a> {
    fn encode(&self) -> Result<Vec<u8>, SendError> {
        if self.content.is_empty() || self.content.len() > MAX_CONTENT {
            return Err(SendError::InvalidInput);
        }
        let mut bytes = Vec::with_capacity(HEADER_LEN + self.content.len());
        bytes.extend_from_slice(MAGIC);
        bytes.push(EXPERIMENTAL_VERSION);
        bytes.extend_from_slice(&self.conversation_id);
        bytes.extend_from_slice(&self.client_id);
        bytes.extend_from_slice(&self.epoch.to_be_bytes());
        bytes.extend_from_slice(&(self.content.len() as u32).to_be_bytes());
        bytes.extend_from_slice(self.content);
        Ok(bytes)
    }

    pub fn decode(bytes: &'a [u8]) -> Result<Self, SendError> {
        if bytes.len() < HEADER_LEN || &bytes[..4] != MAGIC.as_slice()
            || bytes[4] != EXPERIMENTAL_VERSION
        {
            return Err(SendError::Protocol);
        }
        let conversation_id = bytes[5..21].try_into().map_err(|_| SendError::Protocol)?;
        let client_id = bytes[21..37].try_into().map_err(|_| SendError::Protocol)?;
        let epoch = u64::from_be_bytes(bytes[37..45].try_into().map_err(|_| SendError::Protocol)?);
        let len = u32::from_be_bytes(bytes[45..49].try_into().map_err(|_| SendError::Protocol)?)
            as usize;
        if len == 0 || len > MAX_CONTENT || bytes.len() != HEADER_LEN + len {
            return Err(SendError::Protocol);
        }
        Ok(Self {
            conversation_id,
            client_id,
            epoch,
            content: &bytes[HEADER_LEN..],
        })
    }
}

/// Serializable storage format for the disposable, unencrypted test database.
#[doc(hidden)]
#[derive(Default)]
pub struct JsonCodec;

impl Codec for JsonCodec {
    type Error = serde_json::Error;

    fn to_vec<T: Serialize>(value: &T) -> Result<Vec<u8>, Self::Error> {
        serde_json::to_vec(value)
    }

    fn from_slice<T: DeserializeOwned>(bytes: &[u8]) -> Result<T, Self::Error> {
        serde_json::from_slice(bytes)
    }
}

/// A single-connection experiment. NEVER point it at an app database: MLS secrets are unsealed.
pub struct ExperimentalDevice {
    crypto: RustCrypto,
    pub(crate) connection: Rc<Connection>,
    storage: SqliteStorageProvider<JsonCodec, Rc<Connection>>,
}

impl ExperimentalDevice {
    pub fn open(path: &Path) -> Result<Self, SendError> {
        let connection = Connection::open(path)?;
        let mut migrations = SqliteStorageProvider::<JsonCodec, Connection>::new(connection);
        migrations.run_migrations().map_err(|_| SendError::Storage)?;
        drop(migrations);

        let connection = Rc::new(Connection::open(path)?);
        // SQLite's transaction only covers OpenMLS writes if they use this same connection.
        // FULL sync is not a substitute for process/power-loss or rollback testing.
        connection.execute_batch("pragma journal_mode = delete; pragma synchronous = full")?;
        connection.execute_batch(SCHEMA)?;
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        Ok(Self {
            crypto: RustCrypto::default(),
            connection,
            storage,
        })
    }

    /// Creates a fresh, owner-bound SQLCipher device store with a key supplied by the host.
    /// This is an *isolated* at-rest feasibility check, not an app keystore implementation.
    /// An existing file is NEVER opened or overwritten by this operation.
    #[cfg(feature = "experimental-sqlcipher")]
    pub fn create_encrypted(
        path: &Path,
        owner: [u8; 16],
        key: &[u8; 32],
    ) -> Result<Self, SendError> {
        if owner == [0; 16] || key == &[0; 32] {
            return Err(SendError::InvalidInput);
        }
        let file = std::fs::OpenOptions::new().write(true).create_new(true).open(path)
            .map_err(|error| match error.kind() {
                std::io::ErrorKind::AlreadyExists => SendError::EncryptedStoreAlreadyExists,
                _ => SendError::Storage,
            })?;
        drop(file);
        // An interrupted create leaves an unopenable incomplete store; never silently replace it.
        let mut connection = Self::keyed_connection(path, key)?;
        {
            let mut migrations = SqliteStorageProvider::<JsonCodec, &mut Connection>::new(
                &mut connection,
            );
            migrations.run_migrations().map_err(|_| SendError::Storage)?;
        }
        let transaction = SendTransaction::begin(&connection)?;
        connection.execute_batch(SCHEMA)?;
        connection.execute_batch(
            "create table experimental_store_identity (
                 marker text primary key not null check(marker = 'device'),
                 owner blob not null check(length(owner) = 16),
                 format integer not null check(format = 1)
             )",
        )?;
        connection.execute(
            "insert into experimental_store_identity(marker, owner, format) values ('device', ?1, 1)",
            params![owner.as_slice()],
        )?;
        transaction.commit()?;
        let connection = Rc::new(connection);
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        Ok(Self {
            crypto: RustCrypto::default(),
            connection,
            storage,
        })
    }

    /// Opens ONLY an existing owner-bound SQLCipher store. Missing file, wrong key/owner,
    /// unkeyed SQLite and an interrupted creation all stop before any MLS operation.
    #[cfg(feature = "experimental-sqlcipher")]
    pub fn open_encrypted(
        path: &Path,
        owner: [u8; 16],
        key: &[u8; 32],
    ) -> Result<Self, SendError> {
        if owner == [0; 16] || key == &[0; 32] {
            return Err(SendError::InvalidInput);
        }
        if !path.is_file() {
            return Err(SendError::EncryptedStoreMissing);
        }
        let connection = Self::keyed_connection(path, key)?;
        let bound: Option<Vec<u8>> = connection.query_row(
            "select owner from experimental_store_identity where marker = 'device' and format = 1",
            [], |row| row.get(0),
        ).optional().map_err(|_| SendError::EncryptedStoreLocked)?;
        let bound = bound.ok_or(SendError::EncryptedStoreLocked)?;
        if bound.as_slice() != owner.as_slice() {
            return Err(SendError::EncryptedStoreWrongOwner);
        }
        let connection = Rc::new(connection);
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        Ok(Self {
            crypto: RustCrypto::default(),
            connection,
            storage,
        })
    }

    #[cfg(feature = "experimental-sqlcipher")]
    fn keyed_connection(path: &Path, key: &[u8; 32]) -> Result<Connection, SendError> {
        use rusqlite::{ffi, OpenFlags};

        let connection = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_WRITE)?;
        // Avoid running any SQL before the key is installed. Plain SQLite can silently ignore
        // PRAGMA key; bundled SQLCipher must expose its compile option before continuing.
        let cipher_compiled = unsafe {
            ffi::sqlite3_compileoption_used(b"SQLITE_HAS_CODEC\0".as_ptr().cast())
        };
        if cipher_compiled == 0 {
            return Err(SendError::EncryptedStoreUnavailable);
        }
        // SAFETY: the connection handle and the host-supplied key remain valid during this call.
        // sqlite3_key copies/derives its own key material; no passphrase is interpolated into SQL.
        let status = unsafe {
            ffi::sqlite3_key(connection.handle(), key.as_ptr().cast(), key.len() as i32)
        };
        if status != ffi::SQLITE_OK {
            return Err(SendError::EncryptedStoreLocked);
        }
        let cipher_version: String = connection.pragma_query_value(
            None, "cipher_version", |row| row.get(0),
        ).map_err(|_| SendError::EncryptedStoreUnavailable)?;
        if cipher_version.is_empty() {
            return Err(SendError::EncryptedStoreUnavailable);
        }
        // Force the first page to be read. Wrong keys and pre-existing plaintext SQLite files
        // must fail *before* migrations, marker writes or any network/ciphertext operation.
        let _: i64 = connection.query_row(
            "select count(*) from sqlite_master", [], |row| row.get(0),
        ).map_err(|_| SendError::EncryptedStoreLocked)?;
        connection.execute_batch("pragma journal_mode = delete; pragma synchronous = full")?;
        Ok(connection)
    }

    /// Prepares exactly one new send. No wire bytes escape on a failed transaction. The caller
    /// MUST NOT publish them until this method returns successfully, and MUST NOT reencrypt a
    /// previous client id. Trust pins and group binding are installed separately from an
    /// authenticated directory; this experiment supplies NO safe way to establish that trust.
    pub fn prepare(
        &self,
        signer: &SignatureKeyPair,
        group_id: &GroupId,
        conversation_id: [u8; 16],
        client_id: [u8; 16],
        content: &[u8],
    ) -> Result<PreparedMessage, SendError> {
        if conversation_id == [0; 16] || client_id == [0; 16] || content.is_empty()
            || content.len() > MAX_CONTENT
        {
            return Err(SendError::InvalidInput);
        }
        let transaction = SendTransaction::begin(&self.connection)?;
        let exists: bool = self.connection.query_row(
            "select exists(select 1 from experimental_outbox where client_id = ?1)",
            params![client_id.as_slice()],
            |row| row.get(0),
        )?;
        if exists {
            return Err(SendError::DuplicateClientId);
        }
        self.check_binding(&conversation_id, group_id.as_slice())?;
        // Never cache the mutable group across a failed write. On error the transaction rolls
        // back and the group is dropped, so the next call reloads the last committed ratchet.
        let mut group = MlsGroup::load(self.storage(), group_id)
            .map_err(|_| SendError::Storage)?
            .ok_or(SendError::MissingGroup)?;
        if !group.is_active() {
            return Err(SendError::InactiveGroup);
        }
        let (roster, own_key) = self.trusted_roster(&group)?;
        if own_key != signer.to_public_vec() {
            return Err(SendError::WrongSigner);
        }
        let epoch = group.epoch().as_u64();
        let payload = ApplicationPayload {
            conversation_id,
            client_id,
            epoch,
            content,
        }
        .encode()?;
        let wire = group
            .create_message(self, signer, &payload)
            .map_err(|_| SendError::Protocol)?
            .to_bytes()
            .map_err(|_| SendError::Protocol)?;
        self.connection.execute(
            "insert into experimental_outbox \
             (client_id, conversation_id, group_id, epoch, version, roster, wire) \
             values (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![
                client_id.as_slice(),
                conversation_id.as_slice(),
                group_id.as_slice(),
                epoch.to_be_bytes().as_slice(),
                i64::from(EXPERIMENTAL_VERSION),
                &roster,
                &wire,
            ],
        )?;
        transaction.commit()?;
        Ok(PreparedMessage {
            client_id,
            conversation_id,
            group_id: group_id.to_vec(),
            epoch,
            version: EXPERIMENTAL_VERSION,
            roster,
            wire,
        })
    }

    /// Returns EXACT committed bytes, never a new encryption. A changed epoch, missing binding,
    /// or changed device pin stops publication; the caller must resolve delivery uncertainty and
    /// must not reuse this client id to target a new member/device.
    pub fn retry(&self, client_id: [u8; 16]) -> Result<PreparedMessage, SendError> {
        let transaction = SendTransaction::begin(&self.connection)?;
        let saved: Option<(Vec<u8>, Vec<u8>, Vec<u8>, i64, Vec<u8>, Vec<u8>)> = self.connection
            .query_row(
                "select conversation_id, group_id, epoch, version, roster, wire \
                 from experimental_outbox where client_id = ?1",
                params![client_id.as_slice()],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?, row.get(5)?)),
            )
            .optional()?;
        let (conversation, group_id, epoch, version, roster, wire) =
            saved.ok_or(SendError::MissingOutbox)?;
        let conversation_id: [u8; 16] = conversation.try_into().map_err(|_| SendError::CorruptOutbox)?;
        let epoch: [u8; 8] = epoch.try_into().map_err(|_| SendError::CorruptOutbox)?;
        let epoch = u64::from_be_bytes(epoch);
        if version != i64::from(EXPERIMENTAL_VERSION) || group_id.is_empty()
            || conversation_id == [0; 16]
        {
            return Err(SendError::CorruptOutbox);
        }
        match self.check_binding(&conversation_id, &group_id) {
            Err(SendError::UnboundConversation) => return Err(SendError::StaleOutbox),
            result => result?,
        }
        let group_id = GroupId::from_slice(&group_id);
        let group = MlsGroup::load(self.storage(), &group_id)
            .map_err(|_| SendError::Storage)?
            .ok_or(SendError::StaleOutbox)?;
        if !group.is_active() || group.epoch().as_u64() != epoch {
            return Err(SendError::StaleOutbox);
        }
        let current_roster = match self.trusted_roster(&group) {
            Err(SendError::UntrustedMember | SendError::DuplicateMember) => {
                return Err(SendError::StaleOutbox);
            }
            result => result?.0,
        };
        if roster != current_roster {
            return Err(SendError::StaleOutbox);
        }
        // These fields are visible outside MLS. Reject malformed or rerouted stored wire bytes,
        // but note that only a recipient can authenticate its ciphertext; there is no local MAC.
        let incoming = MlsMessageIn::tls_deserialize_exact(wire.as_slice())
            .map_err(|_| SendError::CorruptOutbox)?
            .try_into_protocol_message()
            .map_err(|_| SendError::CorruptOutbox)?;
        if incoming.group_id() != &group_id || incoming.epoch().as_u64() != epoch
            || incoming.is_handshake_message()
        {
            return Err(SendError::CorruptOutbox);
        }
        transaction.commit()?;
        Ok(PreparedMessage {
            client_id,
            conversation_id,
            group_id: group_id.to_vec(),
            epoch,
            version: EXPERIMENTAL_VERSION,
            roster,
            wire,
        })
    }

    pub(crate) fn check_binding(
        &self,
        conversation_id: &[u8; 16],
        group_id: &[u8],
    ) -> Result<(), SendError> {
        let bound: Option<Vec<u8>> = self.connection.query_row(
            "select group_id from experimental_group_bindings where conversation_id = ?1",
            params![conversation_id.as_slice()],
            |row| row.get(0),
        ).optional()?;
        if bound.as_deref() != Some(group_id) {
            return Err(SendError::UnboundConversation);
        }
        Ok(())
    }

    pub(crate) fn trusted_roster(&self, group: &MlsGroup) -> Result<(Vec<u8>, Vec<u8>), SendError> {
        let mut members: Vec<_> = group.members().collect();
        if members.is_empty() || members.len() > MAX_MEMBERS {
            return Err(SendError::UntrustedMember);
        }
        members.sort_by(|left, right| {
            left.credential.serialized_content().cmp(right.credential.serialized_content())
        });
        let mut credentials = BTreeSet::new();
        let mut public_keys = BTreeSet::new();
        let mut roster = Vec::new();
        roster.extend_from_slice(&(members.len() as u16).to_be_bytes());
        let mut own_key = None;
        for member in members {
            let credential = member.credential.serialized_content();
            let key = member.signature_key;
            if credential.is_empty() || credential.len() > MAX_CREDENTIAL || key.is_empty()
                || key.len() > MAX_SIGNATURE_KEY
            {
                return Err(SendError::UntrustedMember);
            }
            if !credentials.insert(credential.to_vec()) || !public_keys.insert(key.clone()) {
                return Err(SendError::DuplicateMember);
            }
            let trusted: Option<Vec<u8>> = self.connection.query_row(
                "select signature_key from experimental_device_pins where credential = ?1",
                params![credential],
                |row| row.get(0),
            ).optional()?;
            if trusted.as_deref() != Some(key.as_slice()) {
                return Err(SendError::UntrustedMember);
            }
            if member.index == group.own_leaf_index() {
                own_key = Some(key.clone());
            }
            roster.extend_from_slice(&(credential.len() as u16).to_be_bytes());
            roster.extend_from_slice(credential);
            roster.extend_from_slice(&(key.len() as u16).to_be_bytes());
            roster.extend_from_slice(&key);
        }
        let own_key = own_key.ok_or(SendError::WrongSigner)?;
        Ok((roster, own_key))
    }
}

impl OpenMlsProvider for ExperimentalDevice {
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

pub(crate) struct SendTransaction<'a> {
    connection: &'a Connection,
    committed: bool,
}

impl<'a> SendTransaction<'a> {
    pub(crate) fn begin(connection: &'a Connection) -> Result<Self, SendError> {
        connection.execute_batch("begin immediate")?;
        Ok(Self {
            connection,
            committed: false,
        })
    }

    pub(crate) fn commit(mut self) -> Result<(), SendError> {
        self.connection.execute_batch("commit")?;
        self.committed = true;
        Ok(())
    }
}

impl Drop for SendTransaction<'_> {
    fn drop(&mut self) {
        if !self.committed {
            // On rollback failure the next BEGIN will fail closed rather than publish anything.
            let _ = self.connection.execute_batch("rollback");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use openmls_rust_crypto::OpenMlsRustCrypto;
    use rusqlite::params;

    const CONVERSATION: [u8; 16] = [0x11; 16];
    const FIRST: [u8; 16] = [0x22; 16];
    const SECOND: [u8; 16] = [0x33; 16];

    struct Fixture {
        path: std::path::PathBuf,
        alice: OpenMlsRustCrypto,
        alice_group: MlsGroup,
        bob: ExperimentalDevice,
        bob_signer: SignatureKeyPair,
        group_id: GroupId,
        alice_public_key: Vec<u8>,
        _temporary: tempfile::TempDir,
    }

    fn fixture() -> Fixture {
        fixture_with_bob(|path| ExperimentalDevice::open(path).unwrap())
    }

    fn fixture_with_bob(open_bob: impl FnOnce(&Path) -> ExperimentalDevice) -> Fixture {
        let temporary = tempfile::tempdir().unwrap();
        let path = temporary.path().join("sender.sqlite");
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let alice = OpenMlsRustCrypto::default();
        let bob = open_bob(&path);
        let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        let bob_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        alice_signer.store(alice.storage()).unwrap();
        bob_signer.store(bob.storage()).unwrap();
        let alice_public_key = alice_signer.to_public_vec();
        let alice_credential = CredentialWithKey {
            credential: BasicCredential::new(b"alice/device-1".to_vec()).into(),
            signature_key: alice_public_key.clone().into(),
        };
        let bob_credential = CredentialWithKey {
            credential: BasicCredential::new(b"bob/device-1".to_vec()).into(),
            signature_key: bob_signer.to_public_vec().into(),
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
            GroupId::from_slice(b"metochat-experimental-sender"),
            alice_credential,
        )
        .unwrap();
        let group_id = alice_group.group_id().clone();
        let (_commit, welcome, _) = alice_group
            .add_members(&alice, &alice_signer, &[bob_package.key_package().clone()])
            .unwrap();
        alice_group.merge_pending_commit(&alice).unwrap();
        let welcome = match MlsMessageIn::tls_deserialize_exact(welcome.to_bytes().unwrap())
            .unwrap()
            .extract()
        {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("expected MLS Welcome"),
        };
        let join_config = MlsGroupJoinConfig::builder()
            .use_ratchet_tree_extension(true)
            .build();
        let bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
            .unwrap()
            .into_group(&bob)
            .unwrap();
        drop(bob_group);
        // These two fixture inserts stand in for a separately authenticated device directory
        // and conversation binding. They are NOT trust-on-first-use or a shipping pin API.
        bob.connection.execute(
            "insert into experimental_group_bindings(conversation_id, group_id) values (?1, ?2)",
            params![CONVERSATION.as_slice(), group_id.as_slice()],
        ).unwrap();
        bob.connection.execute(
            "insert into experimental_device_pins(credential, signature_key) values (?1, ?2)",
            params![&b"bob/device-1"[..], bob_signer.to_public_vec()],
        ).unwrap();
        Fixture {
            path,
            alice,
            alice_group,
            bob,
            bob_signer,
            group_id,
            alice_public_key,
            _temporary: temporary,
        }
    }

    fn trust_alice(fixture: &Fixture) {
        fixture.bob.connection.execute(
            "insert or replace into experimental_device_pins(credential, signature_key) values (?1, ?2)",
            params![&b"alice/device-1"[..], &fixture.alice_public_key],
        ).unwrap();
    }

    fn open_on_alice(fixture: &mut Fixture, prepared: &PreparedMessage, content: &[u8]) {
        let incoming = MlsMessageIn::tls_deserialize_exact(prepared.wire.as_slice())
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let opened = fixture.alice_group.process_message(&fixture.alice, incoming).unwrap();
        assert_eq!(opened.credential().serialized_content(), b"bob/device-1");
        assert_eq!(opened.epoch().as_u64(), prepared.epoch);
        match opened.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => {
                let bytes = message.into_bytes();
                let decoded = ApplicationPayload::decode(&bytes).unwrap();
                assert_eq!(decoded.conversation_id, prepared.conversation_id);
                assert_eq!(decoded.client_id, prepared.client_id);
                assert_eq!(decoded.epoch, prepared.epoch);
                assert_eq!(decoded.content, content);
            }
            _ => panic!("expected MLS application message"),
        }
    }

    #[test]
    fn committed_send_retries_exact_wire_and_advances_ratchet_after_reopen() {
        let mut fixture = fixture();
        trust_alice(&fixture);
        let binary = [0, 0xff, 0x52, 0];
        let first = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, &binary,
        ).unwrap();
        assert_ne!(first.wire.as_slice(), binary.as_slice());
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), first);
        assert_eq!(fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"different",
        ), Err(SendError::DuplicateClientId));
        let bob_public_key = fixture.bob_signer.to_public_vec();
        drop(fixture.bob_signer);
        drop(fixture.bob);
        fixture.bob = ExperimentalDevice::open(&fixture.path).unwrap();
        fixture.bob_signer = SignatureKeyPair::read(
            fixture.bob.storage(),
            &bob_public_key,
            Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519.signature_algorithm(),
        ).expect("the test signer must survive a restart");
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), first);
        open_on_alice(&mut fixture, &first, &binary);

        let second = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, SECOND, b"next generation",
        ).unwrap();
        assert_ne!(second.wire, first.wire);
        open_on_alice(&mut fixture, &second, b"next generation");
    }

    #[test]
    fn missing_or_changed_device_pin_and_group_binding_stop_sends_and_retries() {
        let fixture = fixture();
        assert_eq!(fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"private",
        ), Err(SendError::UntrustedMember));
        trust_alice(&fixture);
        assert_eq!(fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, [0x44; 16], FIRST, b"private",
        ), Err(SendError::UnboundConversation));
        let prepared = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"private",
        ).unwrap();
        fixture.bob.connection.execute(
            "update experimental_device_pins set signature_key = ?1 where credential = ?2",
            params![&b"wrong public key"[..], &b"alice/device-1"[..]],
        ).unwrap();
        assert_eq!(fixture.bob.retry(FIRST), Err(SendError::StaleOutbox));
        trust_alice(&fixture);
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), prepared);
        fixture.bob.connection.execute(
            "delete from experimental_group_bindings where conversation_id = ?1",
            params![CONVERSATION.as_slice()],
        ).unwrap();
        assert_eq!(fixture.bob.retry(FIRST), Err(SendError::StaleOutbox));
    }

    #[test]
    fn failed_outbox_write_rolls_back_sender_secrets_and_drops_mutated_group() {
        let mut fixture = fixture();
        trust_alice(&fixture);
        let before: Vec<u8> = fixture.bob.connection.query_row(
            "select group_data from openmls_group_data where data_type = 'message_secrets'",
            [], |row| row.get(0),
        ).unwrap();
        fixture.bob.connection.execute_batch(
            "create trigger reject_insert before insert on experimental_outbox \
             begin select raise(abort, 'blocked'); end;",
        ).unwrap();
        assert_eq!(fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"never published",
        ), Err(SendError::Storage));
        let after: Vec<u8> = fixture.bob.connection.query_row(
            "select group_data from openmls_group_data where data_type = 'message_secrets'",
            [], |row| row.get(0),
        ).unwrap();
        assert_eq!(before, after);
        assert_eq!(fixture.bob.retry(FIRST), Err(SendError::MissingOutbox));
        fixture.bob.connection.execute_batch("drop trigger reject_insert").unwrap();
        let prepared = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"now committed",
        ).unwrap();
        open_on_alice(&mut fixture, &prepared, b"now committed");
    }

    #[test]
    fn incorrect_signer_or_corrupt_saved_wire_cannot_be_published() {
        let fixture = fixture();
        trust_alice(&fixture);
        let wrong = SignatureKeyPair::new(
            Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519.signature_algorithm(),
        ).unwrap();
        assert_eq!(fixture.bob.prepare(
            &wrong, &fixture.group_id, CONVERSATION, FIRST, b"not sent",
        ), Err(SendError::WrongSigner));
        let prepared = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"encrypted",
        ).unwrap();
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), prepared);
        fixture.bob.connection.execute(
            "update experimental_outbox set wire = ?1 where client_id = ?2",
            params![&b"corrupt"[..], FIRST.as_slice()],
        ).unwrap();
        assert_eq!(fixture.bob.retry(FIRST), Err(SendError::CorruptOutbox));
    }

    #[test]
    fn advanced_group_epoch_blocks_replay_of_old_frozen_outbox() {
        let fixture = fixture();
        trust_alice(&fixture);
        fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"old epoch",
        ).unwrap();
        let mut group = MlsGroup::load(fixture.bob.storage(), &fixture.group_id).unwrap().unwrap();
        group.self_update(&fixture.bob, &fixture.bob_signer, LeafNodeParameters::default())
            .unwrap();
        group.merge_pending_commit(&fixture.bob).unwrap();
        assert_eq!(fixture.bob.retry(FIRST), Err(SendError::StaleOutbox));
    }

    #[test]
    fn envelope_rejects_unknown_version_and_trailing_or_truncated_bytes() {
        let payload = ApplicationPayload {
            conversation_id: CONVERSATION,
            client_id: FIRST,
            epoch: 7,
            content: &[0, 0xff, 0],
        }.encode().unwrap();
        assert_eq!(ApplicationPayload::decode(&payload).unwrap().content, &[0, 0xff, 0]);
        let mut unknown = payload.clone();
        unknown[4] = 2;
        assert_eq!(ApplicationPayload::decode(&unknown), Err(SendError::Protocol));
        let mut trailing = payload.clone();
        trailing.push(0);
        assert_eq!(ApplicationPayload::decode(&trailing), Err(SendError::Protocol));
        assert_eq!(ApplicationPayload::decode(&payload[..payload.len() - 1]), Err(SendError::Protocol));
        assert_eq!(ApplicationPayload::decode(&[]), Err(SendError::Protocol));
    }

    #[cfg(feature = "experimental-sqlcipher")]
    #[test]
    fn sqlcipher_store_reopens_group_and_outbox_only_with_the_correct_key_and_owner() {
        const OWNER: [u8; 16] = [0xa1; 16];
        const KEY: [u8; 32] = [0xb2; 32]; // Disposable test-only key, not a host keystore.
        let mut fixture = fixture_with_bob(|path| {
            ExperimentalDevice::create_encrypted(path, OWNER, &KEY).unwrap()
        });
        trust_alice(&fixture);
        let prepared = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"protected state",
        ).unwrap();
        assert_eq!(
            ExperimentalDevice::create_encrypted(&fixture.path, OWNER, &KEY).err(),
            Some(SendError::EncryptedStoreAlreadyExists),
        );
        drop(fixture.bob);
        let raw = std::fs::read(&fixture.path).unwrap();
        assert_ne!(&raw[..16], b"SQLite format 3\0");
        assert!(!raw.windows(b"experimental_store_identity".len())
            .any(|part| part == b"experimental_store_identity"));
        assert!(!raw.windows(b"alice/device-1".len())
            .any(|part| part == b"alice/device-1"));
        let plain = Connection::open_with_flags(
            &fixture.path, rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        ).unwrap();
        assert!(plain.query_row(
            "select count(*) from sqlite_master", [], |row| row.get::<_, i64>(0),
        ).is_err());
        drop(plain);
        assert_eq!(
            ExperimentalDevice::open_encrypted(&fixture.path, OWNER, &[0xc3; 32]).err(),
            Some(SendError::EncryptedStoreLocked),
        );
        assert_eq!(
            ExperimentalDevice::open_encrypted(&fixture.path, [0xd4; 16], &KEY).err(),
            Some(SendError::EncryptedStoreWrongOwner),
        );
        assert_eq!(
            ExperimentalDevice::open_encrypted(&fixture.path.with_extension("missing"), OWNER, &KEY).err(),
            Some(SendError::EncryptedStoreMissing),
        );
        fixture.bob = ExperimentalDevice::open_encrypted(&fixture.path, OWNER, &KEY).unwrap();
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), prepared);
        let signer = SignatureKeyPair::read(
            fixture.bob.storage(), &fixture.bob_signer.to_public_vec(),
            Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519.signature_algorithm(),
        ).expect("the encrypted test store must retain the device signer");
        let group = MlsGroup::load(fixture.bob.storage(), &fixture.group_id).unwrap();
        assert!(group.is_some(), "the encrypted test group must survive restart");
        let second = fixture.bob.prepare(
            &signer, &fixture.group_id, CONVERSATION, SECOND, b"next generation",
        ).unwrap();
        open_on_alice(&mut fixture, &prepared, b"protected state");
        open_on_alice(&mut fixture, &second, b"next generation");
    }

    #[cfg(feature = "experimental-sqlcipher")]
    #[test]
    fn sqlcipher_open_refuses_to_migrate_an_existing_plaintext_test_database() {
        const OWNER: [u8; 16] = [0xa1; 16];
        const KEY: [u8; 32] = [0xb2; 32];
        let mut fixture = fixture();
        trust_alice(&fixture);
        let prepared = fixture.bob.prepare(
            &fixture.bob_signer, &fixture.group_id, CONVERSATION, FIRST, b"existing test data",
        ).unwrap();
        drop(fixture.bob);
        assert_eq!(
            ExperimentalDevice::open_encrypted(&fixture.path, OWNER, &KEY).err(),
            Some(SendError::EncryptedStoreLocked),
        );
        // No conversion, reset, deletion or destructive migration is attempted.
        fixture.bob = ExperimentalDevice::open(&fixture.path).unwrap();
        assert_eq!(fixture.bob.retry(FIRST).unwrap(), prepared);
    }
}
