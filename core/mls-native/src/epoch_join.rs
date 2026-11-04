//! A new installation's KeyPackage-backed successor Welcome. This does NOT authorize an
//! existing member to add/remove devices, verify a first contact or send to a changed roster.
//! The Welcome, first-observed (UNVERIFIED) pins, receive cursor and MLS group share one SQLCipher
//! transaction. A relay-provided roster alone cannot create pins or earn an ACK.

use std::collections::{BTreeMap, BTreeSet};

use openmls::prelude::{tls_codec::Deserialize as _, *};
use rusqlite::{params, OptionalExtension};

use crate::{application::ApplicationError, initial::{leaf_matches, parse_welcome,
    BootstrapError, JoinOutcome, Member}, rejoin::ExitBoundary, valid_device_id,
    MlsDeviceStore, Transaction, SUITE};

const MAX_WIRE: usize = 262_144;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EpochJoinError {
    InvalidInput, IncompleteRoster, UntrustedRoster, WrongSigner, InvalidKeyPackage,
    WrongWelcome, Conflict, CorruptState, Storage, Protocol,
}

impl From<rusqlite::Error> for EpochJoinError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}
impl From<BootstrapError> for EpochJoinError {
    fn from(value: BootstrapError) -> Self {
        match value {
            BootstrapError::MissingPin => Self::UntrustedRoster,
            BootstrapError::IncompleteRoster => Self::IncompleteRoster,
            BootstrapError::WrongSigner => Self::WrongSigner,
            BootstrapError::InvalidKeyPackage | BootstrapError::PackageRefMismatch => Self::InvalidKeyPackage,
            BootstrapError::WrongWelcome => Self::WrongWelcome,
            BootstrapError::Conflict => Self::Conflict,
            BootstrapError::Storage => Self::Storage,
            BootstrapError::Protocol => Self::Protocol,
            BootstrapError::InvalidInput => Self::InvalidInput,
        }
    }
}
impl From<ApplicationError> for EpochJoinError {
    fn from(value: ApplicationError) -> Self {
        match value {
            ApplicationError::UntrustedRoster => Self::UntrustedRoster,
            ApplicationError::WrongSigner => Self::WrongSigner,
            ApplicationError::Storage => Self::Storage,
            _ => Self::CorruptState,
        }
    }
}

/// The claimed server row is NOT an MLS proof. `from_roster` is only an immutable retry binding
/// for a device that did not possess the previous epoch; it cannot attest the prior group.
pub struct EpochWelcomeDelivery<'a> {
    pub conversation_id: [u8; 16],
    pub commit_id: [u8; 16],
    pub group_id: [u8; 32],
    pub sender_id: [u8; 16],
    pub sender_device_id: &'a str,
    pub from_epoch: u64,
    pub to_epoch: u64,
    pub from_revision: u32,
    pub to_revision: u32,
    pub from_roster: &'a [Member],
    pub to_roster: &'a [Member],
    pub own_package_ref: [u8; 32],
    pub welcome_wire: &'a [u8],
    pub wire_version: u32,
    pub delivery_order: i64,
}

impl MlsDeviceStore {
    /// A fresh device can accept a successor Welcome without a prior exit. An installation
    /// with an existing native group needs a session-bound, still-pending Welcome AND its
    /// durable server exit boundary; a relay's arbitrary newer epoch is never such a proof.
    pub fn accept_epoch_welcome(&self, row: &EpochWelcomeDelivery<'_>)
        -> Result<JoinOutcome, EpochJoinError> {
        self.accept_epoch_welcome_with_exit(row, None)
    }

    pub fn accept_epoch_welcome_with_exit(&self, row: &EpochWelcomeDelivery<'_>,
        exit: Option<ExitBoundary>) -> Result<JoinOutcome, EpochJoinError> {
        validate(row)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochJoinError::Storage)?;
        let from = canonical_roster(row.from_roster)?;
        let to = canonical_roster(row.to_roster)?;
        let own = self.own_member(row.to_roster)?;
        self.signer()?;
        if row.from_roster.iter().any(|member| member.user_id == own.user_id &&
            member.device_id == own.device_id) ||
            !row.to_roster.iter().any(|member| !row.from_roster.iter().any(|old|
                old.user_id == member.user_id && old.device_id == member.device_id))
        { return Err(EpochJoinError::IncompleteRoster); }
        let sender = row.from_roster.iter().find(|member| member.user_id == row.sender_id &&
            member.device_id == row.sender_device_id).ok_or(EpochJoinError::WrongSigner)?;
        if *sender == *own || !row.to_roster.iter().any(|member|
            member.user_id == sender.user_id && member.device_id == sender.device_id &&
            member.signature_key == sender.signature_key)
        { return Err(EpochJoinError::WrongSigner); }
        let existing: Option<(Vec<u8>, Vec<u8>, i64, i64, i64, i64, Vec<u8>, Vec<u8>,
            Vec<u8>, Vec<u8>, Vec<u8>, Vec<u8>, i64)> = self.connection().query_row(
            "select commit_id,group_id,from_epoch,to_epoch,from_revision,to_revision,
                    from_roster,to_roster,own_package_ref,sender_credential,sender_key,wire,
                    delivery_order from mls_epoch_welcome_inbox
                    where conversation_id=?1 and commit_id=?2
             union all
             select commit_id,group_id,from_epoch,to_epoch,from_revision,to_revision,
                    from_roster,to_roster,own_package_ref,sender_credential,sender_key,wire,
                    delivery_order from mls_rejoin_welcome_inbox
                    where conversation_id=?1 and commit_id=?2",
            params![row.conversation_id.as_slice(), row.commit_id.as_slice()],
            |r| Ok((r.get(0)?, r.get(1)?,
                r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?,
                r.get(8)?, r.get(9)?, r.get(10)?, r.get(11)?, r.get(12)?)),
        ).optional()?;
        if let Some((commit, group, from_epoch, to_epoch, from_revision, to_revision,
            saved_from, saved_to, reference, credential, key, wire, order)) = existing {
            if commit.as_slice() != row.commit_id.as_slice() ||
                group.as_slice() != row.group_id.as_slice() ||
                from_epoch != row.from_epoch as i64 || to_epoch != row.to_epoch as i64 ||
                from_revision != i64::from(row.from_revision) ||
                to_revision != i64::from(row.to_revision) ||
                saved_from != from || saved_to != to ||
                reference.as_slice() != row.own_package_ref.as_slice() ||
                credential != sender.credential() || key.as_slice() != sender.signature_key.as_slice() ||
                wire != row.welcome_wire || order != row.delivery_order
            { return Err(EpochJoinError::Conflict); }
            self.check_binding(row.conversation_id, row.group_id)?;
            self.check_roster(row.to_roster)?;
            let accepted: Option<Vec<u8>> = self.connection().query_row(
                "select conversation_id from mls_accepted_refs where package_ref=?1",
                params![row.own_package_ref.as_slice()], |r| r.get(0),
            ).optional()?;
            if accepted.as_deref() != Some(row.conversation_id.as_slice()) ||
                self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                    cursor.delivery_order < row.delivery_order ||
                    cursor.delivery_order == row.delivery_order && cursor.message_id != row.commit_id)
            { return Err(EpochJoinError::CorruptState); }
            let snapshot = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
            self.open_current_group(row.group_id, &snapshot)?;
            tx.commit().map_err(|_| EpochJoinError::Storage)?;
            return Ok(JoinOutcome::AlreadyStored);
        }
        // Never replace an active group on the strength of a Welcome or a relay epoch alone.
        // If a group already exists, the server's durable OWN exit must be later than this
        // installation's last authenticated local epoch, yet earlier than the Welcome's signed
        // predecessor. No old source keys are used to synthesize the inaccessible interval.
        let bound: Option<Vec<u8>> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![row.conversation_id.as_slice()], |r| r.get(0),
        ).optional()?;
        let mut prior = if let Some(saved_group) = bound {
            if saved_group.as_slice() != row.group_id.as_slice() {
                return Err(EpochJoinError::Conflict);
            }
            let exit = exit.ok_or(EpochJoinError::Conflict)?;
            let old = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
            let previous = self.open_current_group(row.group_id, &old)?;
            let cursor = self.application_cursor(row.conversation_id)?;
            if exit.from_epoch < old.epoch || exit.from_epoch >= row.from_epoch ||
                exit.from_revision < old.revision || exit.from_revision >= row.from_revision ||
                row.to_epoch <= old.epoch + 1 ||
                row.from_roster.iter().any(|member| member.user_id == self.owner()) ||
                cursor.is_some_and(|cursor| cursor.delivery_order >= row.delivery_order)
            { return Err(EpochJoinError::Conflict); }
            Some((old.epoch, previous))
        } else {
            if exit.is_some() ||
                MlsGroup::load(self.storage(), &GroupId::from_slice(&row.group_id))
                    .map_err(|_| EpochJoinError::Storage)?.is_some() ||
                self.application_cursor(row.conversation_id)?.is_some()
            { return Err(EpochJoinError::Conflict); }
            None
        };
        let own_wire: Option<Vec<u8>> = self.connection().query_row(
            "select wire from package_outbox where package_ref=?1",
            params![row.own_package_ref.as_slice()], |r| r.get(0),
        ).optional()?;
        let own_wire = own_wire.ok_or(EpochJoinError::InvalidKeyPackage)?;
        let local = KeyPackageIn::tls_deserialize_exact(&own_wire)
            .map_err(|_| EpochJoinError::InvalidKeyPackage)?
            .validate(self.crypto(), ProtocolVersion::Mls10)
            .map_err(|_| EpochJoinError::InvalidKeyPackage)?;
        if local.ciphersuite() != SUITE ||
            local.hash_ref(self.crypto()).map_err(|_| EpochJoinError::Protocol)?
                .as_slice() != row.own_package_ref.as_slice() ||
            !leaf_matches(local.leaf_node(), own)
        { return Err(EpochJoinError::InvalidKeyPackage); }
        if self.connection().query_row(
            "select 1 from mls_accepted_refs where package_ref=?1",
            params![row.own_package_ref.as_slice()], |r| r.get::<_, i64>(0),
        ).optional()?.is_some() { return Err(EpochJoinError::Conflict); }
        let welcome = parse_welcome(row.welcome_wire)?;
        let expected_additions = row.to_roster.iter().filter(|member|
            !row.from_roster.iter().any(|old| old.user_id == member.user_id &&
                old.device_id == member.device_id)).count();
        let references: BTreeSet<Vec<u8>> = welcome.secrets().iter()
            .map(|secret| secret.new_member().as_slice().to_vec()).collect();
        if welcome.ciphersuite() != SUITE || references.len() != expected_additions ||
            welcome.secrets().len() != expected_additions ||
            !references.contains(row.own_package_ref.as_slice())
        { return Err(EpochJoinError::WrongWelcome); }
        let config = MlsGroupJoinConfig::builder().use_ratchet_tree_extension(true).build();
        // OpenMLS rejects staging when this GroupId is already active. Archive the previous
        // group BEFORE staging, but within the SAME immediate SQLCipher transaction. Any
        // invalid Welcome, signer or roster restores the old native group and private package.
        if let Some((prior_epoch, previous)) = prior.as_mut() {
            self.archive_group_for_rejoin(row.conversation_id, row.group_id,
                *prior_epoch, previous)?;
        }
        let staged = StagedWelcome::new_from_welcome(self, &config, welcome, None)
            .map_err(|_| EpochJoinError::WrongWelcome)?;
        if staged.group_context().group_id().as_slice() != row.group_id.as_slice() ||
            staged.group_context().epoch().as_u64() != row.to_epoch ||
            !leaf_matches(staged.welcome_sender().map_err(|_| EpochJoinError::WrongWelcome)?, sender) ||
            !staged.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        { return Err(EpochJoinError::WrongWelcome); }
        MlsDeviceStore::check_members_unpinned(staged.members(), row.to_roster)?;
        self.pin_join_roster(row.to_roster)?;
        let group = staged.into_group(self).map_err(|_| EpochJoinError::WrongWelcome)?;
        if !group.is_active() || group.epoch().as_u64() != row.to_epoch ||
            !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        { return Err(EpochJoinError::WrongWelcome); }
        self.check_members(group.members(), row.to_roster)?;
        if prior.is_none() {
            self.connection().execute(
                "insert into mls_group_binding(conversation_id,group_id) values(?1,?2)",
                params![row.conversation_id.as_slice(), row.group_id.as_slice()],
            ).map_err(|_| EpochJoinError::Conflict)?;
        }
        self.connection().execute(
            "insert into mls_accepted_refs(package_ref,conversation_id) values(?1,?2)",
            params![row.own_package_ref.as_slice(), row.conversation_id.as_slice()],
        ).map_err(|_| EpochJoinError::Conflict)?;
        if let Some((prior_epoch, _)) = prior.as_ref() {
            let exit = exit.ok_or(EpochJoinError::Conflict)?;
            self.connection().execute(
                "insert into mls_rejoin_welcome_inbox(conversation_id,commit_id,group_id,
                    prior_epoch,exit_epoch,exit_revision,from_epoch,to_epoch,from_revision,
                    to_revision,from_roster,to_roster,own_package_ref,sender_credential,
                    sender_key,wire,delivery_order)
                 values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17)",
                params![row.conversation_id.as_slice(), row.commit_id.as_slice(),
                    row.group_id.as_slice(), *prior_epoch as i64, exit.from_epoch as i64,
                    i64::from(exit.from_revision), row.from_epoch as i64, row.to_epoch as i64,
                    i64::from(row.from_revision), i64::from(row.to_revision), &from, &to,
                    row.own_package_ref.as_slice(), sender.credential(),
                    sender.signature_key.as_slice(), row.welcome_wire, row.delivery_order],
            )?;
        } else {
            self.connection().execute(
                "insert into mls_epoch_welcome_inbox(conversation_id,commit_id,group_id,
                    from_epoch,to_epoch,from_revision,to_revision,from_roster,to_roster,
                    own_package_ref,sender_credential,sender_key,wire,delivery_order)
                 values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14)",
                params![row.conversation_id.as_slice(), row.commit_id.as_slice(),
                    row.group_id.as_slice(), row.from_epoch as i64, row.to_epoch as i64,
                    i64::from(row.from_revision), i64::from(row.to_revision), &from, &to,
                    row.own_package_ref.as_slice(), sender.credential(),
                    sender.signature_key.as_slice(), row.welcome_wire, row.delivery_order],
            )?;
        }
        if self.connection().execute(
            "insert into mls_receive_cursor(conversation_id,delivery_order,message_id)
             values(?1,?2,?3) on conflict(conversation_id) do update set
             delivery_order=excluded.delivery_order,message_id=excluded.message_id
             where mls_receive_cursor.delivery_order < excluded.delivery_order",
            params![row.conversation_id.as_slice(), row.delivery_order, row.commit_id.as_slice()],
        )? != 1 { return Err(EpochJoinError::Conflict); }
        tx.commit().map_err(|_| EpochJoinError::Storage)?;
        // Only expose the receipt after a real reopen of the committed OpenMLS group and cursor.
        let snapshot = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
        self.open_current_group(row.group_id, &snapshot)?;
        if snapshot.epoch != row.to_epoch ||
            self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                cursor.delivery_order != row.delivery_order || cursor.message_id != row.commit_id)
        { return Err(EpochJoinError::CorruptState); }
        Ok(JoinOutcome::Applied)
    }

    /// First-observed pins are transactional with a *validated* Welcome. Existing account pins
    /// must match exactly: a changed server directory never rewrites a trusted local observation.
    fn pin_join_roster(&self, expected: &[Member]) -> Result<(), EpochJoinError> {
        let mut accounts = BTreeMap::<[u8; 16], (i64, Vec<&Member>)>::new();
        for member in expected {
            let (revision, devices) = accounts.entry(member.user_id)
                .or_insert((member.directory_revision, Vec::new()));
            if *revision != member.directory_revision { return Err(EpochJoinError::IncompleteRoster); }
            devices.push(member);
        }
        for (user, (revision, devices)) in accounts {
            let saved: Option<i64> = self.connection().query_row(
                "select revision from observed_directory_revision where user_id=?1",
                params![user.as_slice()], |r| r.get(0),
            ).optional()?;
            if let Some(current) = saved {
                if current != revision { return Err(EpochJoinError::UntrustedRoster); }
                continue; // check_roster below compares EVERY device and exact count.
            }
            self.connection().execute(
                "insert into observed_directory_revision(user_id,revision) values(?1,?2)",
                params![user.as_slice(), revision],
            )?;
            for device in devices {
                self.connection().execute(
                    "insert into observed_device_identity(user_id,device_id,signature_key,assurance)
                     values(?1,?2,?3,0)",
                    params![user.as_slice(), &device.device_id, device.signature_key.as_slice()],
                )?;
            }
        }
        self.check_roster(expected)?;
        Ok(())
    }

    pub fn unacked_epoch_welcomes(&self)
        -> Result<Vec<([u8; 16], [u8; 16])>, EpochJoinError> {
        let rows = {
            let mut stmt = self.connection().prepare(
                "select w.conversation_id,w.commit_id,w.group_id,w.to_epoch,w.to_roster,
                    w.own_package_ref,w.delivery_order from mls_epoch_welcome_inbox w
                    where w.receipt_acked=0 and not exists(
                        select 1 from mls_rejoin_welcome_inbox j
                        where j.conversation_id=w.conversation_id)
                 union all
                 select w.conversation_id,w.commit_id,w.group_id,w.to_epoch,w.to_roster,
                    w.own_package_ref,w.delivery_order from mls_rejoin_welcome_inbox w
                    where w.receipt_acked=0 and not exists(
                        select 1 from mls_rejoin_welcome_inbox j
                        where j.conversation_id=w.conversation_id and j.to_epoch>w.to_epoch)
                 order by delivery_order")?;
            let collected = stmt.query_map([], |r| Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?, r.get::<_, i64>(3)?, r.get::<_, Vec<u8>>(4)?,
                r.get::<_, Vec<u8>>(5)?, r.get::<_, i64>(6)?)))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        rows.into_iter().map(|(conversation, commit, group, epoch, roster, reference, order)| {
            let conversation: [u8; 16] = conversation.try_into().map_err(|_| EpochJoinError::CorruptState)?;
            let commit: [u8; 16] = commit.try_into().map_err(|_| EpochJoinError::CorruptState)?;
            let group: [u8; 32] = group.try_into().map_err(|_| EpochJoinError::CorruptState)?;
            let reference: [u8; 32] = reference.try_into().map_err(|_| EpochJoinError::CorruptState)?;
            let epoch = u64::try_from(epoch).map_err(|_| EpochJoinError::CorruptState)?;
            if epoch < 2 { return Err(EpochJoinError::CorruptState); }
            let base = self.epoch_snapshot(conversation, group, epoch)?;
            let saved: Option<Vec<u8>> = self.connection().query_row(
                "select conversation_id from mls_accepted_refs where package_ref=?1",
                params![reference.as_slice()], |r| r.get(0),
            ).optional()?;
            if epoch != base.epoch || roster != base.encoded ||
                saved.as_deref() != Some(conversation.as_slice()) ||
                self.application_cursor(conversation)?.is_none_or(|cursor|
                    cursor.delivery_order < order ||
                    cursor.delivery_order == order && cursor.message_id != commit)
            { return Err(EpochJoinError::CorruptState); }
            let current = self.current_epoch_snapshot(conversation, group)?;
            self.open_current_group(group, &current)?;
            Ok((conversation, commit))
        }).collect()
    }

    /// A local ACK marker follows a successful server ACK; it never grants send authorization.
    pub fn mark_epoch_welcome_acknowledged(&self, conversation: [u8; 16], commit: [u8; 16])
        -> Result<(), EpochJoinError> {
        if conversation == [0; 16] || commit == [0; 16] { return Err(EpochJoinError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochJoinError::Storage)?;
        let saved: Option<(Vec<u8>, i64)> = self.connection().query_row(
            "select group_id,receipt_acked from mls_epoch_welcome_inbox
                where conversation_id=?1 and commit_id=?2
             union all
             select group_id,receipt_acked from mls_rejoin_welcome_inbox
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
            |r| Ok((r.get(0)?, r.get(1)?)),
        ).optional()?;
        let (group, acknowledged) = saved.ok_or(EpochJoinError::Conflict)?;
        if acknowledged != 1 && !self.unacked_epoch_welcomes()?.contains(&(conversation, commit)) {
            return Err(EpochJoinError::Conflict);
        }
        let group: [u8; 32] = group.try_into().map_err(|_| EpochJoinError::CorruptState)?;
        let current = self.current_epoch_snapshot(conversation, group)?;
        self.open_current_group(group, &current)?;
        let changed = self.connection().execute(
            "update mls_epoch_welcome_inbox set receipt_acked=1
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
        )? + self.connection().execute(
            "update mls_rejoin_welcome_inbox set receipt_acked=1
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
        )?;
        if changed != 1 { return Err(EpochJoinError::CorruptState); }
        tx.commit().map_err(|_| EpochJoinError::Storage)
    }
}

fn validate(row: &EpochWelcomeDelivery<'_>) -> Result<(), EpochJoinError> {
    if row.conversation_id == [0; 16] || row.commit_id == [0; 16] ||
        row.group_id == [0; 32] || row.sender_id == [0; 16] ||
        !valid_device_id(row.sender_device_id) || row.own_package_ref == [0; 32] ||
        row.from_epoch == 0 || row.from_epoch >= i64::MAX as u64 - 1 ||
        row.to_epoch != row.from_epoch + 1 || row.from_revision == 0 ||
        row.to_revision < row.from_revision || row.to_revision > i32::MAX as u32 ||
        row.wire_version != 1 || row.delivery_order <= 0 ||
        !(32..=MAX_WIRE).contains(&row.welcome_wire.len())
    { return Err(EpochJoinError::InvalidInput); }
    Ok(())
}

fn canonical_roster(members: &[Member]) -> Result<Vec<u8>, EpochJoinError> {
    // A new member can join a previously single-leaf group; the successor still contains both.
    if !(1..=256).contains(&members.len()) { return Err(EpochJoinError::IncompleteRoster); }
    let mut seen = BTreeSet::new();
    let mut keys = BTreeSet::new();
    for member in members {
        if member.user_id == [0; 16] || !valid_device_id(&member.device_id) ||
            member.signature_key == [0; 32] || member.directory_revision <= 0 ||
            !seen.insert((member.user_id, member.device_id.as_str())) ||
            !keys.insert(member.signature_key)
        { return Err(EpochJoinError::IncompleteRoster); }
    }
    let mut ordered = members.to_vec();
    ordered.sort_by_key(Member::credential);
    let encoded = serde_json::to_vec(&ordered).map_err(|_| EpochJoinError::Storage)?;
    if encoded.len() > MAX_WIRE { return Err(EpochJoinError::InvalidInput); }
    Ok(encoded)
}
