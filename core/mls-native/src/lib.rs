//! Encrypted, owner- and installation-bound MLS device identity and KeyPackage store.
//!
//! This is a pre-release native product engine, NOT yet proven shippable across devices.
//! It persists first/successor Welcomes, application messages and guarded membership/epoch
//! Commits. The product now sends for first-observed signers automatically after checking the
//! owner-bound signed tree, live relay roster/epoch and protected outbox. This does NOT
//! independently authenticate a first contact or make a relay-supplied identity trustworthy.
//! The caller supplies a 32-byte key from an OS-protected vault; this crate never persists it
//! outside SQLCipher. All OpenMLS storage and our package outbox use the SAME keyed connection.
//! The host must serialize calls to a store, bind the handle to the signed-in owner/installation,
//! and treat missing or changed vault keys as a hard failure, never a new enrollment.

pub mod application;
pub mod epoch;
pub mod epoch_join;
pub mod ffi;
pub mod initial;
pub mod media;
pub mod membership;
pub mod rejoin;
pub mod session_ffi;
pub mod title_intent;
pub mod verification;

use std::{collections::BTreeSet, fmt::Write as _, path::Path, rc::Rc};

use openmls::prelude::{tls_codec::Serialize as _, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::RustCrypto;
use openmls_sqlite_storage::{Codec, Connection, SqliteStorageProvider};
use rusqlite::{params, OptionalExtension};
use serde::{de::DeserializeOwned, Serialize};

pub(crate) const SUITE: Ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
// Only additive local migrations (v2…v14→v15). Relay delivery order is stored with
// the exact native sender ACK; neither a timestamp nor a first-observed pin verifies a signer.
const STORE_FORMAT: i64 = 15;
const LOCAL_DELIVERY_ORDER_SCHEMA: &str = "
    alter table mls_send_outbox add column delivery_order integer
        check (delivery_order is null or delivery_order > 0);
    create unique index mls_send_delivery_order_idx on mls_send_outbox(conversation_id,delivery_order)
        where delivery_order is not null;
    create index mls_receive_delivery_history_idx on mls_receive_inbox(conversation_id,delivery_order)
        where completed=1;
";
const LOCAL_ADMIN_SNAPSHOT_SCHEMA: &str = "
    alter table mls_send_outbox add column sender_was_group_admin integer not null default 0
        check (sender_was_group_admin in (0,1));
    alter table mls_receive_inbox add column sender_was_group_admin integer not null default 0
        check (sender_was_group_admin in (0,1));
";
const LOCAL_VERIFICATION_SCHEMA: &str = "
    create table mls_device_verification (
        user_id blob not null check (length(user_id)=16),
        device_id text not null check (length(device_id) between 8 and 128),
        signature_key blob not null check (length(signature_key)=32),
        primary key(user_id,device_id)
    );
";
const LOCAL_MEMBERSHIP_SCHEMA: &str = "
    create table mls_membership_intent (
        commit_id blob primary key not null check (length(commit_id)=16),
        conversation_id blob not null check (length(conversation_id)=16),
        group_id blob not null check (length(group_id)=32),
        from_epoch integer not null check (from_epoch>0),
        from_revision integer not null check (from_revision>0),
        to_revision integer not null check (to_revision>=from_revision),
        to_roster blob not null check (length(to_roster) between 2 and 262144),
        unique(conversation_id,from_epoch)
    );
    create table mls_membership_outbox (
        commit_id blob primary key not null check (length(commit_id)=16),
        conversation_id blob not null check (length(conversation_id)=16),
        group_id blob not null check (length(group_id)=32),
        from_epoch integer not null check (from_epoch>0),
        from_revision integer not null check (from_revision>0),
        to_revision integer not null check (to_revision>=from_revision),
        from_roster blob not null check (length(from_roster) between 2 and 262144),
        to_roster blob not null check (length(to_roster) between 2 and 262144),
        recipients blob not null check (length(recipients) between 2 and 262144),
        wire blob not null check (length(wire) between 32 and 262144),
        welcome_wire blob check (welcome_wire is null or length(welcome_wire) between 32 and 262144),
        activation_confirmed integer not null default 0 check (activation_confirmed in (0,1)),
        unique(conversation_id,from_epoch),
        foreign key (commit_id) references mls_membership_intent(commit_id)
    );
    create table mls_membership_inbox (
        commit_id blob primary key not null check (length(commit_id)=16),
        conversation_id blob not null check (length(conversation_id)=16),
        group_id blob not null check (length(group_id)=32),
        from_epoch integer not null check (from_epoch>0),
        from_revision integer not null check (from_revision>0),
        to_revision integer not null check (to_revision>=from_revision),
        from_roster blob not null check (length(from_roster) between 2 and 262144),
        to_roster blob not null check (length(to_roster) between 2 and 262144),
        delivery_order integer not null check (delivery_order>0),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key)=32),
        wire blob not null check (length(wire) between 32 and 262144),
        receipt_acked integer not null default 0 check (receipt_acked in (0,1)),
        unique(conversation_id,from_epoch), unique(conversation_id,delivery_order)
    );
    create index mls_membership_unacked_idx on mls_membership_inbox(conversation_id)
        where receipt_acked=0;
";
const LOCAL_EPOCH_JOIN_SCHEMA: &str = "
    create table mls_epoch_welcome_inbox (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        commit_id blob not null unique check (length(commit_id) = 16),
        group_id blob not null unique check (length(group_id) = 32),
        from_epoch integer not null check (from_epoch > 0),
        to_epoch integer not null check (to_epoch = from_epoch + 1),
        from_revision integer not null check (from_revision > 0),
        to_revision integer not null check (to_revision >= from_revision),
        from_roster blob not null check (length(from_roster) between 2 and 262144),
        to_roster blob not null check (length(to_roster) between 2 and 262144),
        own_package_ref blob not null unique check (length(own_package_ref) = 32),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key) = 32),
        wire blob not null check (length(wire) between 32 and 262144),
        delivery_order integer not null check (delivery_order > 0),
        receipt_acked integer not null default 0 check (receipt_acked in (0,1))
    );
    create index mls_epoch_welcome_unacked_idx on mls_epoch_welcome_inbox(conversation_id)
        where receipt_acked=0;
";
// The old signed-tree state stays sealed in SQLCipher, but cannot remain the active OpenMLS
// group with the same GroupId as a real later Welcome. Archive all group-scoped provider rows
// and keep the earlier application/epoch ledger unchanged. Never treat these rows as a
// current send authorization or as keys for the inaccessible epoch gap.
const LOCAL_REJOIN_SCHEMA: &str = "
    create table if not exists mls_rejoin_welcome_inbox (
        conversation_id blob not null check (length(conversation_id)=16),
        commit_id blob not null unique check (length(commit_id)=16),
        group_id blob not null check (length(group_id)=32),
        prior_epoch integer not null check (prior_epoch>0),
        exit_epoch integer not null check (exit_epoch>=prior_epoch),
        exit_revision integer not null check (exit_revision>0),
        from_epoch integer not null check (from_epoch>exit_epoch),
        to_epoch integer not null check (to_epoch=from_epoch+1),
        from_revision integer not null check (from_revision>exit_revision),
        to_revision integer not null check (to_revision>=from_revision),
        from_roster blob not null check (length(from_roster) between 2 and 262144),
        to_roster blob not null check (length(to_roster) between 2 and 262144),
        own_package_ref blob not null unique check (length(own_package_ref)=32),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key)=32),
        wire blob not null check (length(wire) between 32 and 262144),
        delivery_order integer not null check (delivery_order>0),
        receipt_acked integer not null default 0 check (receipt_acked in (0,1)),
        primary key(conversation_id,to_epoch)
    );
    create index if not exists mls_rejoin_welcome_unacked_idx
        on mls_rejoin_welcome_inbox(conversation_id) where receipt_acked=0;
    create table if not exists mls_archived_openmls_group_data (
        conversation_id blob not null check (length(conversation_id)=16),
        prior_epoch integer not null check (prior_epoch>0),
        provider_version integer not null,
        group_id blob not null,
        data_type text not null,
        group_data blob not null,
        primary key(conversation_id,prior_epoch,data_type)
    );
    create table if not exists mls_archived_openmls_epoch_keys (
        conversation_id blob not null check (length(conversation_id)=16),
        prior_epoch integer not null check (prior_epoch>0),
        provider_version integer not null,
        group_id blob not null,
        epoch_id blob not null,
        leaf_index integer not null,
        key_pairs blob not null,
        primary key(conversation_id,prior_epoch,epoch_id,leaf_index)
    );
    create table if not exists mls_archived_openmls_leaf_nodes (
        conversation_id blob not null check (length(conversation_id)=16),
        prior_epoch integer not null check (prior_epoch>0),
        provider_version integer not null,
        original_id integer not null,
        group_id blob not null,
        leaf_node blob not null,
        primary key(conversation_id,prior_epoch,original_id)
    );
    create table if not exists mls_archived_openmls_proposals (
        conversation_id blob not null check (length(conversation_id)=16),
        prior_epoch integer not null check (prior_epoch>0),
        provider_version integer not null,
        group_id blob not null,
        proposal_ref blob not null,
        proposal blob not null,
        primary key(conversation_id,prior_epoch,proposal_ref)
    );
";

const LOCAL_EPOCH_SCHEMA: &str = "
    create table mls_rotation_outbox (
        commit_id blob primary key not null check (length(commit_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        group_id blob not null check (length(group_id) = 32),
        from_epoch integer not null check (from_epoch > 0),
        membership_revision integer not null check (membership_revision > 0),
        roster blob not null check (length(roster) between 2 and 262144),
        wire blob not null check (length(wire) between 32 and 262144),
        activation_confirmed integer not null default 0 check (activation_confirmed in (0,1)),
        unique(conversation_id,from_epoch)
    );
    create table mls_rotation_inbox (
        commit_id blob primary key not null check (length(commit_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        group_id blob not null check (length(group_id) = 32),
        from_epoch integer not null check (from_epoch > 0),
        membership_revision integer not null check (membership_revision > 0),
        roster blob not null check (length(roster) between 2 and 262144),
        delivery_order integer not null check (delivery_order > 0),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key) = 32),
        wire blob not null check (length(wire) between 32 and 262144),
        receipt_acked integer not null default 0 check (receipt_acked in (0,1)),
        unique(conversation_id,from_epoch),
        unique(conversation_id,delivery_order)
    );
    create index mls_rotation_unacked_idx on mls_rotation_inbox(conversation_id)
        where receipt_acked=0;
";
const LOCAL_STAR_SCHEMA: &str = "
    create table mls_message_star (
        message_id blob primary key not null check (length(message_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        created_at_us integer not null check (created_at_us > 0)
    );
    create index mls_message_star_page_idx on mls_message_star(created_at_us desc,message_id desc);
";
const LOCAL_HIDE_SCHEMA: &str = "
    create table mls_message_hide (
        message_id blob primary key not null check (length(message_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        created_at_us integer not null check (created_at_us > 0)
    );
    create index mls_message_hide_page_idx on mls_message_hide(
        conversation_id,created_at_us desc,message_id desc);
";
const SCHEMA: &str = "
    create table device_identity (
        marker text primary key not null check (marker = 'device'),
        format integer not null check (format = 1),
        owner blob not null check (length(owner) = 16),
        device_id text not null check (length(device_id) between 8 and 128),
        signature_key blob not null check (length(signature_key) = 32)
    );
    create table package_outbox (
        package_ref blob primary key not null check (length(package_ref) = 32),
        wire blob not null check (length(wire) between 32 and 32768),
        expires_at integer not null,
        published integer not null default 0 check (published in (0,1))
    );
    create table observed_directory_revision (
        user_id blob primary key not null check (length(user_id) = 16),
        revision integer not null check (revision > 0)
    );
    create table observed_device_identity (
        user_id blob not null references observed_directory_revision(user_id),
        device_id text not null check (length(device_id) between 8 and 128),
        signature_key blob not null check (length(signature_key) = 32),
        assurance integer not null check (assurance = 0),
        primary key (user_id, device_id),
        unique (user_id, signature_key)
    );
    create table mls_group_binding (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        group_id blob not null unique check (length(group_id) = 32)
    );
    create table mls_claimed_refs (
        package_ref blob primary key not null check (length(package_ref) = 32),
        conversation_id blob not null check (length(conversation_id) = 16)
    );
    create table mls_accepted_refs (
        package_ref blob primary key not null check (length(package_ref) = 32),
        conversation_id blob not null check (length(conversation_id) = 16)
    );
    create table mls_initial_welcome_outbox (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        bootstrap_id blob not null unique check (length(bootstrap_id) = 16),
        group_id blob not null unique check (length(group_id) = 32),
        membership_revision integer not null check (membership_revision > 0),
        roster blob not null check (length(roster) between 2 and 262144),
        recipients blob not null check (length(recipients) between 2 and 262144),
        wire blob not null check (length(wire) between 32 and 262144)
    );
    create table mls_initial_welcome_inbox (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        bootstrap_id blob not null check (length(bootstrap_id) = 16),
        group_id blob not null unique check (length(group_id) = 32),
        membership_revision integer not null check (membership_revision > 0),
        own_package_ref blob not null check (length(own_package_ref) = 32),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        roster blob not null check (length(roster) between 2 and 262144),
        recipients blob not null check (length(recipients) between 2 and 262144),
        wire blob not null check (length(wire) between 32 and 262144)
    );
    create table mls_send_outbox (
        client_id blob primary key not null check (length(client_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        group_id blob not null check (length(group_id) = 32),
        epoch integer not null check (epoch > 0),
        membership_revision integer not null check (membership_revision > 0),
        roster blob not null check (length(roster) between 2 and 262144),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key) = 32),
        content blob not null check (length(content) between 2 and 65536),
        wire blob not null check (length(wire) between 32 and 262144),
        message_id blob unique check (message_id is null or length(message_id) = 16),
        created_at_us integer,
        delivery_order integer check (delivery_order is null or delivery_order > 0),
        sender_was_group_admin integer not null default 0 check (sender_was_group_admin in (0,1)),
        check ((message_id is null) = (created_at_us is null))
    );
    create index mls_send_pending_idx on mls_send_outbox(conversation_id)
        where message_id is null;
    create unique index mls_send_delivery_order_idx on mls_send_outbox(conversation_id,delivery_order)
        where delivery_order is not null;
    create table mls_receive_inbox (
        message_id blob primary key not null check (length(message_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        client_id blob not null check (length(client_id) = 16),
        group_id blob not null check (length(group_id) = 32),
        epoch integer not null check (epoch > 0),
        membership_revision integer not null check (membership_revision > 0),
        roster blob not null check (length(roster) between 2 and 262144),
        delivery_order integer not null check (delivery_order > 0),
        created_at_us integer not null,
        wire blob not null check (length(wire) between 32 and 262144),
        sender_credential blob not null check (length(sender_credential) between 1 and 256),
        sender_key blob not null check (length(sender_key) = 32),
        content blob not null check (length(content) between 2 and 65536),
        sender_was_group_admin integer not null default 0 check (sender_was_group_admin in (0,1)),
        completed integer not null default 0 check (completed in (0,1)),
        unique(group_id,client_id),
        unique(group_id,wire),
        unique(conversation_id,delivery_order)
    );
    create index mls_receive_history_idx on mls_receive_inbox(conversation_id,created_at_us,message_id)
        where completed=1;
    create index mls_receive_delivery_history_idx on mls_receive_inbox(conversation_id,delivery_order)
        where completed=1;
    create table mls_receive_cursor (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        delivery_order integer not null check (delivery_order > 0),
        message_id blob not null check (length(message_id) = 16)
    );
    create table mls_protected_draft (
        conversation_id blob primary key not null check (length(conversation_id) = 16),
        content blob not null check (length(content) between 1 and 65536)
    );
    create table mls_message_star (
        message_id blob primary key not null check (length(message_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        created_at_us integer not null check (created_at_us > 0)
    );
    create index mls_message_star_page_idx on mls_message_star(created_at_us desc,message_id desc);
    create table mls_message_hide (
        message_id blob primary key not null check (length(message_id) = 16),
        conversation_id blob not null check (length(conversation_id) = 16),
        created_at_us integer not null check (created_at_us > 0)
    );
    create index mls_message_hide_page_idx on mls_message_hide(
        conversation_id,created_at_us desc,message_id desc);
";

#[derive(Debug, PartialEq, Eq)]
pub enum StoreError {
    InvalidInput,
    AlreadyExists,
    Missing,
    LockedOrCorrupt,
    WrongOwnerOrInstallation,
    CipherUnavailable,
    IncompleteIdentity,
    PackageLimit,
    Storage,
    Protocol,
}

impl From<rusqlite::Error> for StoreError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}

/// A public, locally durable KeyPackage. The reference and wire must be Base64-encoded by the
/// host before calling `publish_mls_key_packages`. Never return this to an untrusted directory
/// without first checking the exact owner/device binding of the native handle.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PendingPackage {
    pub reference: [u8; 32],
    pub wire: Vec<u8>,
    pub expires_at_unix_seconds: i64,
}

/// One untrusted directory entry for a target account. Only the NATIVE-validated identity
/// bytes may be used for an MLS KeyPackage; this record alone proves no independent ownership.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ObservedDevice {
    pub device_id: String,
    pub signature_key: [u8; 32],
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DirectoryObservation {
    /// Whole roster persisted on first contact, still UNVERIFIED. Never a send authorization.
    FirstObservedUnverified,
    /// Exactly the pinned roster; a higher revision was recorded monotonically.
    UnchangedUnverified,
    /// An added/removed device or replaced signer. NOTHING in the pinned roster was changed.
    Changed,
    /// The directory moved backwards. Nothing was changed; fail closed.
    Rollback,
}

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

/// Deliberately !Send and !Sync: a single SQLCipher connection must serialize native mutations.
/// Platform bridges must not share an unguarded handle between background and foreground calls.
pub struct MlsDeviceStore {
    crypto: RustCrypto,
    connection: Rc<Connection>,
    storage: SqliteStorageProvider<JsonCodec, Rc<Connection>>,
    owner: [u8; 16],
    device_id: String,
    signature_key: [u8; 32],
}

impl MlsDeviceStore {
    /// Create ONLY a missing file. An interrupted create leaves a file to investigate; callers
    /// must not delete it and silently recreate an identity for the same installation.
    pub fn create(path: &Path, owner: [u8; 16], device_id: &str, key: &[u8; 32]) -> Result<Self, StoreError> {
        validate(owner, device_id, key)?;
        let mut options = std::fs::OpenOptions::new();
        options.create_new(true).write(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        let file = options.open(path).map_err(|error| match error.kind() {
            std::io::ErrorKind::AlreadyExists => StoreError::AlreadyExists,
            _ => StoreError::Storage,
        })?;
        drop(file);

        let mut connection = keyed_connection(path, key)?;
        {
            let mut migrations = SqliteStorageProvider::<JsonCodec, &mut Connection>::new(&mut connection);
            migrations.run_migrations().map_err(|_| StoreError::Storage)?;
        }
        let connection = Rc::new(connection);
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        let signer = SignatureKeyPair::new(SUITE.signature_algorithm()).map_err(|_| StoreError::Protocol)?;
        let public_key: [u8; 32] = signer.to_public_vec().try_into().map_err(|_| StoreError::Protocol)?;
        let store = Self {
            crypto: RustCrypto::default(), connection, storage, owner,
            device_id: device_id.to_owned(), signature_key: public_key,
        };
        let transaction = Transaction::begin(&store.connection)?;
        store.connection.execute_batch(SCHEMA)?;
        store.connection.execute_batch(media::MEDIA_SCHEMA)?;
        store.connection.execute_batch(LOCAL_EPOCH_SCHEMA)?;
        store.connection.execute_batch(LOCAL_EPOCH_JOIN_SCHEMA)?;
        store.connection.execute_batch(LOCAL_REJOIN_SCHEMA)?;
        store.connection.execute_batch(LOCAL_MEMBERSHIP_SCHEMA)?;
        store.connection.execute_batch(LOCAL_VERIFICATION_SCHEMA)?;
        store.connection.execute_batch(title_intent::TITLE_INTENT_SCHEMA)?;
        store.connection.execute_batch(title_intent::TITLE_INDEX_SCHEMA)?;
        store.connection.pragma_update(None, "user_version", STORE_FORMAT)?;
        signer.store(store.storage()).map_err(|_| StoreError::Storage)?;
        store.connection.execute(
            "insert into device_identity(marker,format,owner,device_id,signature_key) \
             values('device',1,?1,?2,?3)",
            params![owner.as_slice(), device_id, public_key.as_slice()],
        )?;
        transaction.commit()?;
        Ok(store)
    }

    /// Open ONLY an existing keyed file whose owner, installation and signer still match. In
    /// particular, a wrong key or a plaintext SQLite file must fail *before* schema writes.
    pub fn open(path: &Path, owner: [u8; 16], device_id: &str, key: &[u8; 32]) -> Result<Self, StoreError> {
        validate(owner, device_id, key)?;
        if !path.is_file() { return Err(StoreError::Missing); }
        let connection = Rc::new(keyed_connection(path, key)?);
        let version: i64 = connection.pragma_query_value(None, "user_version", |row| row.get(0))
            .map_err(|_| StoreError::IncompleteIdentity)?;
        if version != STORE_FORMAT && !matches!(version, 2..=14) {
            return Err(StoreError::IncompleteIdentity);
        }
        let saved: Option<(Vec<u8>, String, Vec<u8>)> = connection.query_row(
            "select owner,device_id,signature_key from device_identity \
             where marker='device' and format=1", [],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        ).optional().map_err(|_| StoreError::IncompleteIdentity)?;
        let (saved_owner, saved_device, saved_key) = saved.ok_or(StoreError::IncompleteIdentity)?;
        if saved_owner.as_slice() != owner.as_slice() || saved_device != device_id {
            return Err(StoreError::WrongOwnerOrInstallation);
        }
        let public_key: [u8; 32] = saved_key.try_into().map_err(|_| StoreError::IncompleteIdentity)?;
        let storage = SqliteStorageProvider::<JsonCodec, Rc<Connection>>::new(Rc::clone(&connection));
        let signer = SignatureKeyPair::read(&storage, &public_key, SUITE.signature_algorithm())
            .ok_or(StoreError::IncompleteIdentity)?;
        if signer.to_public_vec().as_slice() != public_key.as_slice() {
            return Err(StoreError::IncompleteIdentity);
        }
        // Existing personal tables must already be intact BEFORE any upgrade. A missing table in
        // a marked v3/v4/v5/v6/v7/v8/v9 database is corruption, not an opportunity to reconstruct its data.
        if version >= 3 {
            connection.prepare("select message_id,conversation_id,created_at_us from mls_message_star limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 4 {
            connection.prepare("select message_id,conversation_id,created_at_us from mls_message_hide limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 5 {
            connection.prepare("select path,conversation_id,message_id from mls_retained_media limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 6 {
            connection.prepare("select commit_id,from_epoch,wire,activation_confirmed from mls_rotation_outbox limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
            connection.prepare("select commit_id,from_epoch,receipt_acked from mls_rotation_inbox limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 7 {
            connection.prepare("select commit_id,own_package_ref,receipt_acked from mls_epoch_welcome_inbox limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 8 {
            for sql in ["select commit_id,to_roster from mls_membership_intent limit 1",
                "select commit_id,wire from mls_membership_outbox limit 1",
                "select commit_id,receipt_acked from mls_membership_inbox limit 1"] {
                connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
            }
        }
        if version >= 9 {
            connection.prepare("select user_id,device_id,signature_key from mls_device_verification limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 10 {
            connection.prepare("select conversation_id,client_id,members,title from mls_group_title_intent limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 11 {
            for sql in ["select sender_was_group_admin from mls_send_outbox limit 1",
                "select sender_was_group_admin from mls_receive_inbox limit 1"] {
                connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
            }
        }
        if version >= 12 {
            connection.prepare("select message_id,conversation_id,created_at_us from mls_title_index limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 13 {
            connection.prepare("select delivery_order from mls_send_outbox limit 1")
                .map_err(|_| StoreError::IncompleteIdentity)?;
        }
        if version >= 14 {
            for sql in ["select commit_id,prior_epoch,exit_epoch,to_epoch from mls_rejoin_welcome_inbox limit 1",
                "select group_id,group_data from mls_archived_openmls_group_data limit 1",
                "select group_id,key_pairs from mls_archived_openmls_epoch_keys limit 1",
                "select group_id,leaf_node from mls_archived_openmls_leaf_nodes limit 1",
                "select group_id,proposal from mls_archived_openmls_proposals limit 1"] {
                connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
            }
        }
        // Authenticate the encrypted owner, installation AND OpenMLS signer before touching an
        // older file. The only upgrades are additive: no ciphertext, ratchet or pin is rewritten.
        if version != STORE_FORMAT {
            let tx = Transaction::begin(&connection)?;
            if version == 2 { connection.execute_batch(LOCAL_STAR_SCHEMA)?; }
            if version < 4 { connection.execute_batch(LOCAL_HIDE_SCHEMA)?; }
            if version < 5 { connection.execute_batch(media::MEDIA_SCHEMA)?; }
            if version < 6 { connection.execute_batch(LOCAL_EPOCH_SCHEMA)?; }
            if version < 7 { connection.execute_batch(LOCAL_EPOCH_JOIN_SCHEMA)?; }
            if version < 8 { connection.execute_batch(LOCAL_MEMBERSHIP_SCHEMA)?; }
            if version < 9 { connection.execute_batch(LOCAL_VERIFICATION_SCHEMA)?; }
            if version < 10 { connection.execute_batch(title_intent::TITLE_INTENT_SCHEMA)?; }
            if version < 11 { connection.execute_batch(LOCAL_ADMIN_SNAPSHOT_SCHEMA)?; }
            if version < 12 {
                connection.execute_batch(title_intent::TITLE_INDEX_SCHEMA)?;
                title_intent::backfill_title_index(&connection)?;
            }
            if version < 13 { connection.execute_batch(LOCAL_DELIVERY_ORDER_SCHEMA)?; }
            if version < 14 { connection.execute_batch(LOCAL_REJOIN_SCHEMA)?; }
            if version < 15 { connection.execute_batch("create index if not exists
                mls_message_hide_page_idx on mls_message_hide(
                conversation_id,created_at_us desc,message_id desc);")?; }
            connection.pragma_update(None, "user_version", STORE_FORMAT)?;
            tx.commit()?;
        }
        connection.prepare("select message_id,conversation_id,created_at_us from mls_message_star limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select message_id,conversation_id,created_at_us from mls_message_hide limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select path,conversation_id,message_id,downloaded_at_us,saved_to_device from mls_retained_media limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select commit_id,from_epoch,wire,activation_confirmed from mls_rotation_outbox limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select commit_id,from_epoch,receipt_acked from mls_rotation_inbox limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select commit_id,own_package_ref,receipt_acked from mls_epoch_welcome_inbox limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        for sql in ["select commit_id,prior_epoch,exit_epoch,to_epoch from mls_rejoin_welcome_inbox limit 1",
            "select group_id,group_data from mls_archived_openmls_group_data limit 1",
            "select group_id,key_pairs from mls_archived_openmls_epoch_keys limit 1",
            "select group_id,leaf_node from mls_archived_openmls_leaf_nodes limit 1",
            "select group_id,proposal from mls_archived_openmls_proposals limit 1"] {
            connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
        }
        connection.prepare("select user_id,device_id,signature_key from mls_device_verification limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select conversation_id,client_id,members,title from mls_group_title_intent limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        connection.prepare("select message_id,conversation_id,created_at_us from mls_title_index limit 1")
            .map_err(|_| StoreError::IncompleteIdentity)?;
        for sql in ["select sender_was_group_admin,delivery_order from mls_send_outbox limit 1",
            "select sender_was_group_admin from mls_receive_inbox limit 1"] {
            connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
        }
        for sql in ["select commit_id,to_roster from mls_membership_intent limit 1",
            "select commit_id,wire from mls_membership_outbox limit 1",
            "select commit_id,receipt_acked from mls_membership_inbox limit 1"] {
            connection.prepare(sql).map_err(|_| StoreError::IncompleteIdentity)?;
        }
        Ok(Self {
            crypto: RustCrypto::default(), connection, storage, owner,
            device_id: device_id.to_owned(), signature_key: public_key,
        })
    }

    pub fn signature_key(&self) -> [u8; 32] { self.signature_key }
    pub fn owner(&self) -> [u8; 16] { self.owner }
    pub fn device_id(&self) -> &str { &self.device_id }
    pub(crate) fn connection(&self) -> &Connection { &self.connection }

    /// Pin a COMPLETE first-observed device roster for another account. Never label it verified;
    /// the first server-provided roster can be forged. A later changed signer, added/removed
    /// device, or stale revision is NOT silently accepted, even if the relay calls it routine.
    /// Future authorized membership updates require a separate verified Commit/link ceremony.
    pub fn observe_directory(
        &self, user_id: [u8; 16], revision: i64, devices: &[ObservedDevice],
    ) -> Result<DirectoryObservation, StoreError> {
        if user_id == [0; 16] || revision <= 0 || devices.is_empty() || devices.len() > 256 {
            return Err(StoreError::InvalidInput);
        }
        let mut ids = BTreeSet::new();
        let mut keys = BTreeSet::new();
        for device in devices {
            if !valid_device_id(&device.device_id) || device.signature_key == [0; 32] ||
                !ids.insert(device.device_id.as_str()) || !keys.insert(device.signature_key)
            {
                return Err(StoreError::InvalidInput);
            }
        }
        if user_id == self.owner && devices.iter()
            .find(|device| device.device_id.as_str() == self.device_id.as_str())
            .is_none_or(|device| device.signature_key != self.signature_key)
        {
            return Err(StoreError::WrongOwnerOrInstallation);
        }
        let transaction = Transaction::begin(&self.connection)?;
        let saved_revision: Option<i64> = self.connection.query_row(
            "select revision from observed_directory_revision where user_id=?1",
            params![user_id.as_slice()], |row| row.get(0),
        ).optional()?;
        if let Some(previous) = saved_revision {
            if revision < previous { return Ok(DirectoryObservation::Rollback); }
            let mut statement = self.connection.prepare(
                "select device_id,signature_key from observed_device_identity \
                 where user_id=?1 order by device_id",
            )?;
            let saved = statement.query_map(params![user_id.as_slice()], |row| {
                let device_id: String = row.get(0)?;
                let key: Vec<u8> = row.get(1)?;
                Ok((device_id, key))
            })?.collect::<Result<Vec<_>, _>>()?;
            if saved.len() != devices.len() || saved.iter().any(|(id, key)| {
                devices.iter().find(|candidate| candidate.device_id.as_str() == id.as_str())
                    .is_none_or(|candidate| candidate.signature_key.as_slice() != key.as_slice())
            }) {
                return Ok(DirectoryObservation::Changed);
            }
            drop(statement);
            if revision > previous {
                self.connection.execute(
                    "update observed_directory_revision set revision=?2 where user_id=?1",
                    params![user_id.as_slice(), revision],
                )?;
            }
            transaction.commit()?;
            return Ok(DirectoryObservation::UnchangedUnverified);
        }
        self.connection.execute(
            "insert into observed_directory_revision(user_id,revision) values(?1,?2)",
            params![user_id.as_slice(), revision],
        )?;
        for device in devices {
            self.connection.execute(
                "insert into observed_device_identity(user_id,device_id,signature_key,assurance) \
                 values(?1,?2,?3,0)",
                params![user_id.as_slice(), device.device_id.as_str(), device.signature_key.as_slice()],
            )?;
        }
        transaction.commit()?;
        Ok(DirectoryObservation::FirstObservedUnverified)
    }

    /// Generate at most one RPC batch of KeyPackages. Commit the private OpenMLS material and
    /// immutable public wire/ref together BEFORE returning bytes that can reach the server. A
    /// crash before publication is retried through `unpublished_packages`, not fresh keys.
    pub fn generate_packages(
        &self, count: usize, expires_at_unix_seconds: i64, now_unix_seconds: i64,
    ) -> Result<Vec<PendingPackage>, StoreError> {
        if !(1..=25).contains(&count) ||
            expires_at_unix_seconds < now_unix_seconds.checked_add(60).ok_or(StoreError::InvalidInput)? ||
            expires_at_unix_seconds > now_unix_seconds.checked_add(30 * 24 * 60 * 60).ok_or(StoreError::InvalidInput)?
        {
            return Err(StoreError::InvalidInput);
        }
        let transaction = Transaction::begin(&self.connection)?;
        // The server, not this local DB, knows which *published* packages were consumed.
        // Bound only the pending publication queue here; counting all locally published keys
        // would permanently block replenishment after the remote one-time keys are claimed.
        let pending_count: i64 = self.connection.query_row(
            "select count(*) from package_outbox where published=0 and expires_at > ?1",
            params![now_unix_seconds], |row| row.get(0),
        )?;
        if pending_count + count as i64 > 100 { return Err(StoreError::PackageLimit); }
        let signer = SignatureKeyPair::read(self.storage(), &self.signature_key, SUITE.signature_algorithm())
            .ok_or(StoreError::IncompleteIdentity)?;
        let identity = format!("metochat:mls:v1:{}:{}", format_uuid(self.owner), self.device_id);
        let mut result = Vec::with_capacity(count);
        for _ in 0..count {
            let credential = CredentialWithKey {
                credential: BasicCredential::new(identity.as_bytes().to_vec()).into(),
                signature_key: self.signature_key.to_vec().into(),
            };
            let bundle = KeyPackage::builder().build(SUITE, self, &signer, credential)
                .map_err(|_| StoreError::Protocol)?;
            let key_package = bundle.key_package();
            let wire = key_package.tls_serialize_detached().map_err(|_| StoreError::Protocol)?;
            if !(32..=32768).contains(&wire.len()) { return Err(StoreError::Protocol); }
            let reference: [u8; 32] = key_package.hash_ref(self.crypto())
                .map_err(|_| StoreError::Protocol)?.as_slice().try_into()
                .map_err(|_| StoreError::Protocol)?;
            self.connection.execute(
                "insert into package_outbox(package_ref,wire,expires_at) values(?1,?2,?3)",
                params![reference.as_slice(), &wire, expires_at_unix_seconds],
            )?;
            result.push(PendingPackage { reference, wire, expires_at_unix_seconds });
        }
        transaction.commit()?;
        Ok(result)
    }

    /// Lost-response retry: only exact, still-live public packages that have not been confirmed
    /// as published. A server may already have claimed one after an interrupted response; its
    /// publication refusal must stop and reconcile, never cause a silent identity replacement.
    pub fn unpublished_packages(&self, now_unix_seconds: i64) -> Result<Vec<PendingPackage>, StoreError> {
        let mut statement = self.connection.prepare(
            "select package_ref,wire,expires_at from package_outbox \
             where published=0 and expires_at > ?1 order by rowid limit 100",
        )?;
        let rows = statement.query_map(params![now_unix_seconds], |row| {
            let reference: Vec<u8> = row.get(0)?;
            let wire: Vec<u8> = row.get(1)?;
            let expiry: i64 = row.get(2)?;
            Ok((reference, wire, expiry))
        })?;
        rows.map(|row| {
            let (reference, wire, expires_at_unix_seconds) = row?;
            let reference = reference.try_into().map_err(|_| StoreError::Storage)?;
            Ok(PendingPackage { reference, wire, expires_at_unix_seconds })
        }).collect()
    }

    /// Call only after `publish_mls_key_packages` confirms the exact RPC batch. A missing or
    /// already-acked reference rolls back the WHOLE batch, not just its own acknowledgement.
    pub fn mark_published_batch(&self, references: &[[u8; 32]]) -> Result<(), StoreError> {
        if references.is_empty() || references.len() > 25 { return Err(StoreError::InvalidInput); }
        let transaction = Transaction::begin(&self.connection)?;
        for reference in references {
            let changed = self.connection.execute(
                "update package_outbox set published=1 where package_ref=?1 and published=0",
                params![reference.as_slice()],
            )?;
            if changed != 1 { return Err(StoreError::InvalidInput); }
        }
        transaction.commit()?;
        Ok(())
    }

    /// Convenience wrapper for a single-package confirmation.
    pub fn mark_published(&self, reference: [u8; 32]) -> Result<(), StoreError> {
        self.mark_published_batch(&[reference])
    }
}

impl OpenMlsProvider for MlsDeviceStore {
    type CryptoProvider = RustCrypto;
    type RandProvider = RustCrypto;
    type StorageProvider = SqliteStorageProvider<JsonCodec, Rc<Connection>>;

    fn crypto(&self) -> &Self::CryptoProvider { &self.crypto }
    fn rand(&self) -> &Self::RandProvider { &self.crypto }
    fn storage(&self) -> &Self::StorageProvider { &self.storage }
}

pub(crate) fn valid_device_id(device_id: &str) -> bool {
    (8..=128).contains(&device_id.len()) &&
        device_id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn validate(owner: [u8; 16], device_id: &str, key: &[u8; 32]) -> Result<(), StoreError> {
    if owner == [0; 16] || key == &[0; 32] || !valid_device_id(device_id) {
        return Err(StoreError::InvalidInput);
    }
    Ok(())
}

fn keyed_connection(path: &Path, key: &[u8; 32]) -> Result<Connection, StoreError> {
    use rusqlite::{ffi, OpenFlags};
    let connection = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_WRITE)?;
    // Plain SQLite silently ignores PRAGMA key. Require the *linked* SQLCipher codec before SQL.
    if unsafe { ffi::sqlite3_compileoption_used(b"SQLITE_HAS_CODEC\0".as_ptr().cast()) } == 0 {
        return Err(StoreError::CipherUnavailable);
    }
    let result = unsafe { ffi::sqlite3_key(connection.handle(), key.as_ptr().cast(), key.len() as i32) };
    if result != ffi::SQLITE_OK { return Err(StoreError::LockedOrCorrupt); }
    let cipher: String = connection.pragma_query_value(None, "cipher_version", |row| row.get(0))
        .map_err(|_| StoreError::CipherUnavailable)?;
    if cipher.is_empty() { return Err(StoreError::CipherUnavailable); }
    let _: i64 = connection.query_row("select count(*) from sqlite_master", [], |row| row.get(0))
        .map_err(|_| StoreError::LockedOrCorrupt)?;
    connection.execute_batch("pragma journal_mode = delete; pragma synchronous = full; pragma foreign_keys = on")?;
    Ok(connection)
}

pub(crate) fn format_uuid(owner: [u8; 16]) -> String {
    let mut result = String::with_capacity(36);
    for (index, byte) in owner.iter().enumerate() {
        if [4, 6, 8, 10].contains(&index) { result.push('-'); }
        write!(result, "{byte:02x}").expect("formatting to String cannot fail");
    }
    result
}

pub(crate) struct Transaction<'a> {
    connection: &'a Connection,
    committed: bool,
}

impl<'a> Transaction<'a> {
    pub(crate) fn begin(connection: &'a Connection) -> Result<Self, StoreError> {
        connection.execute_batch("begin immediate")?;
        Ok(Self { connection, committed: false })
    }

    pub(crate) fn commit(mut self) -> Result<(), StoreError> {
        self.connection.execute_batch("commit")?;
        self.committed = true;
        Ok(())
    }
}

impl Drop for Transaction<'_> {
    fn drop(&mut self) {
        if !self.committed {
            // A failed rollback keeps the connection unusable; callers cannot publish a new wire.
            let _ = self.connection.execute_batch("rollback");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use openmls::prelude::tls_codec::Deserialize as _;

    const OWNER: [u8; 16] = [0x33; 16];
    const KEY: [u8; 32] = [0x91; 32]; // Test fixture only; hosts MUST use OS-protected random keys.
    const DEVICE: &str = "alice-phone-01";

    #[test]
    fn encrypted_identity_and_unpublished_packages_survive_restart() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("device.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signature_key = store.signature_key();
        assert_eq!(signature_key.len(), 32);
        let packages = store.generate_packages(2, 2_000_000, 1_000_000).unwrap();
        assert_ne!(packages[0].reference, packages[1].reference);
        assert_eq!(store.unpublished_packages(1_000_000).unwrap(), packages);
        let parsed = KeyPackageIn::tls_deserialize_exact(&packages[0].wire).unwrap()
            .validate(store.crypto(), ProtocolVersion::Mls10).unwrap();
        assert_eq!(parsed.hash_ref(store.crypto()).unwrap().as_slice(), packages[0].reference.as_slice());
        assert_eq!(parsed.leaf_node().credential().serialized_content(),
            b"metochat:mls:v1:33333333-3333-3333-3333-333333333333:alice-phone-01");
        assert_eq!(parsed.leaf_node().signature_key().as_slice(), signature_key.as_slice());
        drop(store);

        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.signature_key(), signature_key);
        assert_eq!(reopened.unpublished_packages(1_000_000).unwrap(), packages);
        assert_eq!(reopened.mark_published_batch(&[packages[0].reference, [0; 32]]),
            Err(StoreError::InvalidInput));
        assert_eq!(reopened.unpublished_packages(1_000_000).unwrap(), packages);
        reopened.mark_published(packages[0].reference).unwrap();
        assert_eq!(reopened.unpublished_packages(1_000_000).unwrap().as_slice(), &packages[1..]);
        assert_eq!(reopened.mark_published(packages[0].reference), Err(StoreError::InvalidInput));
        assert!(reopened.unpublished_packages(2_000_001).unwrap().is_empty());
        assert_ne!(&std::fs::read(&path).unwrap()[..16], b"SQLite format 3\0");
    }

    #[test]
    fn first_observed_roster_is_unverified_and_changes_or_rollback_never_replace_pins() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("pins.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let peer = [0x44; 16];
        assert_eq!(store.observe_directory(OWNER, 1, &[ObservedDevice {
            device_id: DEVICE.into(), signature_key: [0x66; 32],
        }]), Err(StoreError::WrongOwnerOrInstallation));
        let alice = ObservedDevice { device_id: "peer-phone-01".into(), signature_key: [0x11; 32] };
        let tablet = ObservedDevice { device_id: "peer-tablet-02".into(), signature_key: [0x22; 32] };
        let complete = [alice.clone(), tablet.clone()];
        assert_eq!(store.observe_directory(peer, 5, &complete),
            Ok(DirectoryObservation::FirstObservedUnverified));
        assert_eq!(store.observe_directory(peer, 5, &[tablet.clone(), alice.clone()]),
            Ok(DirectoryObservation::UnchangedUnverified));
        assert_eq!(store.observe_directory(peer, 4, &complete), Ok(DirectoryObservation::Rollback));
        assert_eq!(store.observe_directory(peer, 6, &[alice.clone()]), Ok(DirectoryObservation::Changed));
        assert_eq!(store.observe_directory(peer, 6, &[
            alice.clone(), ObservedDevice { signature_key: [0x33; 32], ..tablet.clone() },
        ]), Ok(DirectoryObservation::Changed));
        assert_eq!(store.observe_directory(peer, 6, &complete),
            Ok(DirectoryObservation::UnchangedUnverified));
        drop(store);
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.observe_directory(peer, 5, &complete), Ok(DirectoryObservation::Rollback));
        assert_eq!(reopened.observe_directory(peer, 7, &complete),
            Ok(DirectoryObservation::UnchangedUnverified));
        assert_eq!(reopened.observe_directory(peer, 7, &[
            alice, tablet.clone(), ObservedDevice {
                device_id: "peer-desktop-03".into(), signature_key: [0x55; 32],
            },
        ]), Ok(DirectoryObservation::Changed));
        assert_eq!(reopened.observe_directory(peer, 7, &[
            tablet.clone(), ObservedDevice { device_id: tablet.device_id, signature_key: [0x55; 32] },
        ]), Err(StoreError::InvalidInput));
    }

    #[test]
    fn acknowledged_published_packages_do_not_exhaust_local_retry_queue() {
        let directory = tempfile::tempdir().unwrap();
        let store = MlsDeviceStore::create(&directory.path().join("replenish.db"), OWNER, DEVICE, &KEY).unwrap();
        for _ in 0..4 {
            let batch = store.generate_packages(25, 2_000_000, 1_000_000).unwrap();
            store.mark_published_batch(&batch.iter().map(|item| item.reference).collect::<Vec<_>>()).unwrap();
        }
        assert!(store.unpublished_packages(1_000_000).unwrap().is_empty());
        // The authenticated server count limits *available* packages. The local SQLCipher store
        // must not treat 100 previously published/possibly claimed packages as 100 pending RPCs.
        assert_eq!(store.generate_packages(1, 2_000_000, 1_000_000).unwrap().len(), 1);
    }

    #[test]
    fn v14_hidden_history_index_upgrade_keeps_the_existing_local_hide() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v14-hidden.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        store.connection().execute(
            "insert into mls_message_hide(message_id,conversation_id,created_at_us)
             values(?1,?2,?3)",
            params![[0x44u8; 16].as_slice(), [0x55u8; 16].as_slice(), 123_000i64],
        ).unwrap();
        store.connection().execute_batch(
            "drop index mls_message_hide_page_idx; pragma user_version=14;"
        ).unwrap();
        drop(store);
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.connection().pragma_query_value(None, "user_version",
            |r| r.get::<_, i64>(0)).unwrap(), STORE_FORMAT);
        assert_eq!(reopened.connection().query_row(
            "select count(*) from mls_message_hide where conversation_id=?1",
            params![[0x55u8; 16].as_slice()], |r| r.get::<_, i64>(0),
        ).unwrap(), 1);
        assert_eq!(reopened.connection().query_row(
            "select count(*) from sqlite_master where type='index' and name='mls_message_hide_page_idx'",
            [], |r| r.get::<_, i64>(0),
        ).unwrap(), 1);
    }

    #[test]
    fn v2_local_preferences_upgrade_requires_the_same_owner_key_device_and_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v2.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signature = store.signature_key();
        // Recreate a pre-preference version-2 file without touching its encrypted identity.
        store.connection().execute_batch(
            "drop table mls_message_star; drop table mls_message_hide; drop table mls_retained_media;
             drop table mls_rotation_outbox; drop table mls_rotation_inbox;
             drop table mls_epoch_welcome_inbox;
             drop table mls_membership_outbox; drop table mls_membership_inbox;
             drop table mls_membership_intent; drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=2;"
        ).unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, [0x44; 16], DEVICE, &KEY),
            Err(StoreError::WrongOwnerOrInstallation)));
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.signature_key(), signature);
        let version: i64 = reopened.connection().pragma_query_value(None, "user_version", |r| r.get(0)).unwrap();
        assert_eq!(version, STORE_FORMAT);
        assert_eq!(reopened.starred_applications(None, 10).unwrap().len(), 0);
        drop(reopened);
        assert_eq!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap().signature_key(), signature);
    }

    #[test]
    fn v3_local_stars_survive_additive_hide_upgrade() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v3.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let star_id = [0x44; 16];
        let conversation = [0x55; 16];
        store.connection().execute(
            "insert into mls_message_star(message_id,conversation_id,created_at_us) values(?1,?2,?3)",
            params![star_id.as_slice(), conversation.as_slice(), 1_700_000_000_000_000i64],
        ).unwrap();
        store.connection().execute_batch("drop table mls_message_hide; drop table mls_retained_media;
            drop table mls_rotation_outbox; drop table mls_rotation_inbox;
            drop table mls_epoch_welcome_inbox;
             drop table mls_membership_outbox; drop table mls_membership_inbox;
             drop table mls_membership_intent; drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=3;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, "other-phone-02", &KEY),
            Err(StoreError::WrongOwnerOrInstallation)));
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        let saved: (Vec<u8>, Vec<u8>, i64) = reopened.connection().query_row(
            "select message_id,conversation_id,created_at_us from mls_message_star", [],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        ).unwrap();
        assert_eq!(saved, (star_id.to_vec(), conversation.to_vec(), 1_700_000_000_000_000));
        let version: i64 = reopened.connection().pragma_query_value(None, "user_version", |row| row.get(0)).unwrap();
        assert_eq!(version, STORE_FORMAT);
        assert_eq!(reopened.connection().query_row("select count(*) from mls_message_hide", [],
            |row| row.get::<_, i64>(0)).unwrap(), 0);
    }

    #[test]
    fn v4_owner_bound_history_upgrades_to_media_index_without_resetting_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v4.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch("drop table mls_retained_media;
            drop table mls_rotation_outbox; drop table mls_rotation_inbox;
            drop table mls_epoch_welcome_inbox;
             drop table mls_membership_outbox; drop table mls_membership_inbox;
             drop table mls_membership_intent; drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=4;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, [0x44; 16], DEVICE, &KEY),
            Err(StoreError::WrongOwnerOrInstallation)));
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.signature_key(), signer);
        assert!(reopened.retained_media_page(None, 100).unwrap().is_empty());
        drop(reopened);
        let store = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        store.connection().execute_batch("drop table mls_retained_media;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v5 index must not be silently recreated");
    }

    #[test]
    fn v5_open_adds_epoch_ledger_without_replacing_key_or_repairing_a_damaged_v6_store() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v5.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signature_key = store.signature_key();
        store.connection().execute_batch("drop table mls_rotation_outbox;
            drop table mls_rotation_inbox; drop table mls_epoch_welcome_inbox;
            drop table mls_membership_outbox; drop table mls_membership_inbox;
            drop table mls_membership_intent; drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=5;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signature_key);
        assert_eq!(upgraded.pending_rotations().unwrap(), Vec::new());
        drop(upgraded);
        let store = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        store.connection().execute_batch("drop table mls_rotation_inbox").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v6 ledger is never recreated");
    }

    #[test]
    fn v6_owner_bound_store_adds_successor_welcome_without_replacing_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v6.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch("drop table mls_epoch_welcome_inbox;
            drop table mls_membership_outbox; drop table mls_membership_inbox;
            drop table mls_membership_intent; drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=6;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.signature_key(), signer);
        assert!(reopened.unacked_epoch_welcomes().unwrap().is_empty());
        drop(reopened);
        let damaged = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        damaged.connection().execute_batch("drop table mls_epoch_welcome_inbox").unwrap();
        drop(damaged);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v7 join inbox is not repaired");
    }

    #[test]
    fn v7_owner_bound_store_adds_membership_ledger_without_replacing_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v7.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch("drop table mls_membership_outbox;
            drop table mls_membership_inbox; drop table mls_membership_intent;
            drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=7;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        assert_eq!(upgraded.pending_memberships().unwrap(), Vec::new());
        assert_eq!(upgraded.connection().pragma_query_value(None, "user_version", |r| r.get::<_, i64>(0)).unwrap(), STORE_FORMAT);
        upgraded.connection().execute_batch("drop table mls_membership_inbox").unwrap();
        drop(upgraded);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v8 ledger is never recreated");
    }

    #[test]
    fn v8_owner_bound_store_adds_empty_independent_checks_without_resetting_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v8.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch("drop table mls_device_verification; drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=8;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, [0x44; 16], DEVICE, &KEY),
            Err(StoreError::WrongOwnerOrInstallation)));
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        assert_eq!(upgraded.connection().query_row("select count(*) from mls_device_verification",
            [], |row| row.get::<_, i64>(0)).unwrap(), 0);
        assert_eq!(upgraded.connection().pragma_query_value(None, "user_version",
            |row| row.get::<_, i64>(0)).unwrap(), STORE_FORMAT);
        upgraded.connection().execute_batch("drop table mls_device_verification").unwrap();
        drop(upgraded);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v9 comparison table is never repaired");
    }

    #[test]
    fn v9_store_adds_private_group_title_intents_without_replacing_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v9.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch(
            "drop table mls_group_title_intent; drop table mls_title_index; drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin; alter table mls_receive_inbox drop column sender_was_group_admin; pragma user_version=9;"
        ).unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        assert!(upgraded.pending_group_title().unwrap().is_none());
        upgraded.connection().execute_batch("drop table mls_group_title_intent").unwrap();
        drop(upgraded);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v10 intent table is never recreated");
    }

    #[test]
    fn v10_store_adds_fail_closed_role_snapshots_without_replacing_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v10.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch(
            "drop table mls_title_index;
             drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx; alter table mls_send_outbox drop column delivery_order; alter table mls_send_outbox drop column sender_was_group_admin;
             alter table mls_receive_inbox drop column sender_was_group_admin;
             pragma user_version=10;"
        ).unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        for table in ["mls_send_outbox", "mls_receive_inbox"] {
            let sql = format!("select sender_was_group_admin from {table} limit 1");
            upgraded.connection().prepare(&sql).unwrap();
        }
        upgraded.connection().execute_batch(
            "alter table mls_receive_inbox drop column sender_was_group_admin;"
        ).unwrap();
        drop(upgraded);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v11 role snapshot is never recreated");
    }

    #[test]
    fn v11_store_adds_the_private_title_reference_index_without_replacing_its_signer() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v11.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch("drop table mls_title_index;
            drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx;
            alter table mls_send_outbox drop column delivery_order; pragma user_version=11;").unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x42; 32]),
            Err(StoreError::LockedOrCorrupt)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        assert_eq!(upgraded.connection().query_row("select count(*) from mls_title_index", [],
            |row| row.get::<_, i64>(0)).unwrap(), 0);
        upgraded.connection().execute_batch("drop table mls_title_index").unwrap();
        drop(upgraded);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)), "a damaged v12 title index is never recreated");
    }

    #[test]
    fn v12_sender_order_upgrade_preserves_the_owner_signer_and_does_not_guess_an_ack_order() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("v12.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let signer = store.signature_key();
        store.connection().execute_batch(
            "drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx;
             alter table mls_send_outbox drop column delivery_order; pragma user_version=12;"
        ).unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, [0x44; 16], DEVICE, &KEY),
            Err(StoreError::WrongOwnerOrInstallation)));
        let upgraded = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(upgraded.signature_key(), signer);
        assert_eq!(upgraded.connection().pragma_query_value(None, "user_version",
            |r| r.get::<_, i64>(0)).unwrap(), STORE_FORMAT);
        upgraded.connection().prepare("select delivery_order from mls_send_outbox limit 1").unwrap();
        upgraded.connection().execute_batch("alter table mls_send_outbox drop column delivery_order")
            .unwrap_err(); // The index also protects this column from accidental dropping.
        drop(upgraded);
        assert_eq!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap().signature_key(), signer);
    }

    #[test]
    fn an_unknown_native_schema_never_opens_as_a_fresh_identity() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("schema.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let version: i64 = store.connection().pragma_query_value(None, "user_version", |row| row.get(0)).unwrap();
        assert_eq!(version, STORE_FORMAT);
        store.connection().pragma_update(None, "user_version", 0).unwrap();
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::IncompleteIdentity)));
        assert!(matches!(MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY),
            Err(StoreError::AlreadyExists)));
    }

    #[test]
    fn existing_plaintext_wrong_key_owner_and_installation_fail_closed() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("device.db");
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY), Err(StoreError::Missing)));
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        assert!(matches!(MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY), Err(StoreError::AlreadyExists)));
        drop(store);
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x22; 32]), Err(StoreError::LockedOrCorrupt)));
        assert!(matches!(MlsDeviceStore::open(&path, [0x44; 16], DEVICE, &KEY), Err(StoreError::WrongOwnerOrInstallation)));
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, "another-phone-02", &KEY), Err(StoreError::WrongOwnerOrInstallation)));
        let plaintext = directory.path().join("plaintext.db");
        Connection::open(&plaintext).unwrap().execute_batch("create table leaking(value text)").unwrap();
        assert!(matches!(MlsDeviceStore::open(&plaintext, OWNER, DEVICE, &KEY), Err(StoreError::LockedOrCorrupt)));
        assert!(matches!(MlsDeviceStore::create(&plaintext, OWNER, DEVICE, &KEY), Err(StoreError::AlreadyExists)));
        let corrupted = directory.path().join("corrupted.db");
        let mut bytes = std::fs::read(&path).unwrap();
        bytes[20] ^= 0xff; // Tamper with the encrypted first page, not a plaintext SQLite header.
        std::fs::write(&corrupted, bytes).unwrap();
        assert!(matches!(MlsDeviceStore::open(&corrupted, OWNER, DEVICE, &KEY),
            Err(StoreError::LockedOrCorrupt)));
    }
}
