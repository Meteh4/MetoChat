//! Authenticated, owner-bound MLS epoch rotation for an UNCHANGED pinned roster.
//!
//! The opaque SQL relay cannot verify a Commit. Preparing a rotation stages an OpenMLS pending
//! Commit and exact retry wire in one SQLCipher transaction; consuming the ordered event merges
//! that pending Commit (or verifies a peer's signed Commit) and advances the shared application /
//! Commit cursor in the SAME transaction. A lost server ACK is retried from the durable inbox.
//! Device additions/removals, changed signer pins and Welcomes are deliberately NOT accepted by
//! this narrow path. They need an explicit, authenticated membership transition, not a server
//! receipt or an automatic rewrite of first-observed directory pins.

use openmls::prelude::{tls_codec::Deserialize as _, *};
use rusqlite::{params, OptionalExtension};

use crate::{application::ApplicationError, initial::{BootstrapError, Member},
    MlsDeviceStore, Transaction};

const MAX_COMMIT_WIRE: usize = 262_144;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EpochError {
    InvalidInput, MissingGroup, StaleEpoch, UntrustedRoster, WrongSigner,
    PendingApplication, Conflict, OutOfOrder, InvalidCommit, CorruptState, Storage, Protocol,
}

impl From<rusqlite::Error> for EpochError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}
impl From<BootstrapError> for EpochError {
    fn from(value: BootstrapError) -> Self {
        match value {
            BootstrapError::MissingPin | BootstrapError::IncompleteRoster => Self::UntrustedRoster,
            BootstrapError::WrongSigner => Self::WrongSigner,
            BootstrapError::Conflict => Self::MissingGroup,
            BootstrapError::Storage => Self::Storage,
            BootstrapError::Protocol => Self::Protocol,
            _ => Self::InvalidInput,
        }
    }
}
impl From<ApplicationError> for EpochError {
    fn from(value: ApplicationError) -> Self {
        match value {
            ApplicationError::MissingGroup => Self::MissingGroup,
            ApplicationError::StaleEpoch => Self::StaleEpoch,
            ApplicationError::UntrustedRoster => Self::UntrustedRoster,
            ApplicationError::WrongSigner => Self::WrongSigner,
            ApplicationError::CorruptState => Self::CorruptState,
            ApplicationError::Storage => Self::Storage,
            _ => Self::Conflict,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PreparedRotation {
    pub conversation_id: [u8; 16],
    pub commit_id: [u8; 16],
    pub group_id: [u8; 32],
    pub from_epoch: u64,
    pub membership_revision: u32,
    pub roster: Vec<Member>,
    pub commit_wire: Vec<u8>,
}

pub struct RotationDelivery<'a> {
    pub conversation_id: [u8; 16],
    pub commit_id: [u8; 16],
    pub sender_id: [u8; 16],
    pub sender_device_id: &'a str,
    pub group_id: [u8; 32],
    pub from_epoch: u64,
    pub to_epoch: u64,
    pub from_revision: u32,
    pub to_revision: u32,
    pub from_roster: &'a [Member],
    pub to_roster: &'a [Member],
    pub commit_wire: &'a [u8],
    pub wire_version: u32,
    pub delivery_order: i64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RotationOutcome { Applied, AlreadyStored }

impl MlsDeviceStore {
    /// Never generate a second Commit after an uncertain native/relay response. The host calls
    /// `pending_rotations` and compares a confirmed relay row BEFORE preparing another ID.
    pub fn prepare_rotation(&self, conversation: [u8; 16], commit: [u8; 16],
        group_id: [u8; 32], from_epoch: u64, revision: u32,
    ) -> Result<PreparedRotation, EpochError> {
        validate_context(conversation, commit, group_id, from_epoch, revision)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochError::Storage)?;
        let snapshot = self.epoch_snapshot(conversation, group_id, from_epoch)?;
        if snapshot.revision != revision { return Err(EpochError::StaleEpoch); }
        if self.check_roster(&snapshot.members)? != snapshot.encoded {
            // An earlier signed tree may lag global pins advanced by another conversation.
            // It can be read for catch-up, but must not sign a new same-roster rotation.
            return Err(EpochError::UntrustedRoster);
        }
        let mut group = self.open_current_group(group_id, &snapshot)?;
        if group.epoch().as_u64() != from_epoch { return Err(EpochError::StaleEpoch); }
        if group.pending_commit().is_some() || group.pending_proposals().next().is_some() ||
            self.rotation_outbox(conversation, from_epoch)?.is_some() ||
            self.unfinished_application(conversation)? ||
            self.connection().query_row(
                "select exists(select 1 from mls_membership_intent i
                    left join mls_membership_outbox o on o.commit_id=i.commit_id
                    where i.conversation_id=?1 and
                    i.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=?1),1) and
                    (o.commit_id is null or o.activation_confirmed=0))",
                params![conversation.as_slice()], |r| r.get::<_, i64>(0),
            )? != 0
        { return Err(EpochError::PendingApplication); }
        let signer = self.signer()?;
        let bundle = group.commit_builder().consume_proposal_store(false)
            .force_self_update(true).load_psks(self.storage())
            .map_err(|_| EpochError::Protocol)?
            .build(self.rand(), self.crypto(), &signer, |_| false)
            .map_err(|_| EpochError::Protocol)?
            .stage_commit(self).map_err(|_| EpochError::Protocol)?;
        if bundle.welcome().is_some() ||
            group.pending_commit().is_none_or(|staged|
                staged.epoch().as_u64() != from_epoch + 1 ||
                staged.queued_proposals().next().is_some())
        { return Err(EpochError::InvalidCommit); }
        let wire = bundle.commit().to_bytes().map_err(|_| EpochError::Protocol)?;
        if !(32..=MAX_COMMIT_WIRE).contains(&wire.len()) { return Err(EpochError::InvalidCommit); }
        self.connection().execute(
            "insert into mls_rotation_outbox(commit_id,conversation_id,group_id,from_epoch,
                membership_revision,roster,wire) values(?1,?2,?3,?4,?5,?6,?7)",
            params![commit.as_slice(), conversation.as_slice(), group_id.as_slice(),
                from_epoch as i64, i64::from(revision), &snapshot.encoded, &wire],
        )?;
        tx.commit().map_err(|_| EpochError::Storage)?;
        // Reopening is also the lost-result recovery check. The wire is never re-encrypted.
        self.load_rotation(commit)?.ok_or(EpochError::CorruptState)
    }

    pub fn load_rotation(&self, commit: [u8; 16]) -> Result<Option<PreparedRotation>, EpochError> {
        if commit == [0; 16] { return Err(EpochError::InvalidInput); }
        let saved: Option<(Vec<u8>, Vec<u8>, i64, i64, Vec<u8>, Vec<u8>)> =
            self.connection().query_row(
                "select conversation_id,group_id,from_epoch,membership_revision,roster,wire
                 from mls_rotation_outbox where commit_id=?1",
                params![commit.as_slice()], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?,
                    r.get(3)?, r.get(4)?, r.get(5)?)),
            ).optional()?;
        let Some((conversation, group, epoch, revision, roster, wire)) = saved else { return Ok(None); };
        let conversation: [u8; 16] = conversation.try_into().map_err(|_| EpochError::CorruptState)?;
        let group_id: [u8; 32] = group.try_into().map_err(|_| EpochError::CorruptState)?;
        let from_epoch = u64::try_from(epoch).map_err(|_| EpochError::CorruptState)?;
        let revision = u32::try_from(revision).map_err(|_| EpochError::CorruptState)?;
        validate_context(conversation, commit, group_id, from_epoch, revision)
            .map_err(|_| EpochError::CorruptState)?;
        if !(32..=MAX_COMMIT_WIRE).contains(&wire.len()) { return Err(EpochError::CorruptState); }
        let snapshot = self.epoch_snapshot(conversation, group_id, from_epoch)?;
        if snapshot.encoded != roster || snapshot.revision != revision { return Err(EpochError::CorruptState); }
        let current = self.current_epoch_snapshot(conversation, group_id)?;
        let mls = self.open_current_group(group_id, &current)?;
        if mls.epoch().as_u64() == from_epoch {
            if self.check_roster(&current.members)? != current.encoded {
                // An unpublished self-update cannot be retried against pins already changed
                // by another chat. A previously merged ACK may still be reconciled below.
                return Err(EpochError::UntrustedRoster);
            }
            if mls.pending_commit().is_none_or(|pending| pending.epoch().as_u64() != from_epoch + 1)
            { return Err(EpochError::CorruptState); }
        } else if mls.epoch().as_u64() > from_epoch {
            let receipt: Option<Vec<u8>> = self.connection().query_row(
                "select wire from mls_rotation_inbox where conversation_id=?1 and commit_id=?2
                    and from_epoch=?3 and membership_revision=?4 and roster=?5",
                params![conversation.as_slice(), commit.as_slice(), epoch, i64::from(revision), &roster],
                |r| r.get(0),
            ).optional()?;
            if receipt.as_deref() != Some(wire.as_slice()) { return Err(EpochError::CorruptState); }
        } else { return Err(EpochError::CorruptState); }
        Ok(Some(PreparedRotation { conversation_id: conversation, commit_id: commit,
            group_id, from_epoch, membership_revision: revision,
            roster: snapshot.members, commit_wire: wire }))
    }

    pub fn pending_rotations(&self) -> Result<Vec<PreparedRotation>, EpochError> {
        let ids = {
            let mut stmt = self.connection().prepare(
                "select o.commit_id from mls_rotation_outbox o where o.activation_confirmed=0
                    and o.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=o.conversation_id),1)
                    order by o.rowid")?;
            let collected = stmt.query_map([], |r| r.get::<_, Vec<u8>>(0))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        ids.into_iter().map(|id| self.load_rotation(
            id.try_into().map_err(|_| EpochError::CorruptState)?)?
            .ok_or(EpochError::CorruptState)).collect()
    }

    /// Only a same-roster, one-epoch Commit signed by a PREVIOUS pinned group member is allowed
    /// here. The relay's claimed fields are not accepted until OpenMLS verifies the actual wire.
    pub fn apply_rotation(&self, row: &RotationDelivery<'_>) -> Result<RotationOutcome, EpochError> {
        validate_context(row.conversation_id, row.commit_id, row.group_id,
            row.from_epoch, row.from_revision)?;
        if row.wire_version != 1 || row.to_epoch != row.from_epoch + 1 ||
            row.to_revision != row.from_revision || row.delivery_order <= 0 ||
            !(32..=MAX_COMMIT_WIRE).contains(&row.commit_wire.len()) ||
            row.from_roster != row.to_roster || row.sender_id == [0; 16]
        { return Err(EpochError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochError::Storage)?;
        let snapshot = self.epoch_snapshot(row.conversation_id, row.group_id, row.from_epoch)?;
        if snapshot.revision != row.from_revision ||
            snapshot.members != canonical(row.from_roster) ||
            snapshot.members != canonical(row.to_roster)
        { return Err(EpochError::UntrustedRoster); }
        let sender = snapshot.members.iter().find(|member| member.user_id == row.sender_id &&
            member.device_id == row.sender_device_id).ok_or(EpochError::WrongSigner)?;
        let existing: Option<(Vec<u8>, Vec<u8>, i64, i64, Vec<u8>, i64, Vec<u8>, Vec<u8>, Vec<u8>)> =
            self.connection().query_row(
                "select conversation_id,group_id,from_epoch,membership_revision,roster,
                    delivery_order,sender_credential,sender_key,wire
                 from mls_rotation_inbox where commit_id=?1",
                params![row.commit_id.as_slice()], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?,
                    r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?, r.get(8)?)),
            ).optional()?;
        if let Some((conversation, group, epoch, revision, roster, order, credential, key, wire)) = existing {
            if conversation.as_slice() != row.conversation_id.as_slice() ||
                group.as_slice() != row.group_id.as_slice() || epoch != row.from_epoch as i64 ||
                revision != i64::from(row.from_revision) || roster != snapshot.encoded ||
                order != row.delivery_order || credential != sender.credential() ||
                key.as_slice() != sender.signature_key.as_slice() || wire != row.commit_wire
            { return Err(EpochError::Conflict); }
            let current = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
            let group = self.open_current_group(row.group_id, &current)?;
            if group.epoch().as_u64() < row.to_epoch ||
                self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                    cursor.delivery_order < row.delivery_order)
            { return Err(EpochError::CorruptState); }
            tx.commit().map_err(|_| EpochError::Storage)?;
            return Ok(RotationOutcome::AlreadyStored);
        }
        if self.application_cursor(row.conversation_id)?.is_some_and(|cursor|
            cursor.delivery_order >= row.delivery_order)
        { return Err(EpochError::OutOfOrder); }
        if self.unfinished_application(row.conversation_id)? { return Err(EpochError::PendingApplication); }
        let competing: i64 = self.connection().query_row(
            "select exists(select 1 from mls_membership_inbox where conversation_id=?1 and
                (from_epoch=?2 or delivery_order=?3 or commit_id=?4)) +
                exists(select 1 from mls_membership_intent i
                left join mls_membership_outbox o on o.commit_id=i.commit_id
                where i.conversation_id=?1 and
                    i.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=?1),1) and
                    (o.commit_id is null or o.activation_confirmed=0))",
            params![row.conversation_id.as_slice(), row.from_epoch as i64,
                row.delivery_order, row.commit_id.as_slice()], |r| r.get(0),
        )?;
        if competing != 0 { return Err(EpochError::Conflict); }
        let mut group = self.open_current_group(row.group_id, &snapshot)?;
        if group.epoch().as_u64() != row.from_epoch { return Err(EpochError::StaleEpoch); }
        let local_attempt = self.rotation_outbox(row.conversation_id, row.from_epoch)?;
        if let Some((id, wire)) = local_attempt.as_ref() {
            if id.as_slice() != row.commit_id.as_slice() || wire.as_slice() != row.commit_wire ||
                row.sender_id != self.owner() || row.sender_device_id != self.device_id() ||
                group.pending_commit().is_none_or(|pending| pending.epoch().as_u64() != row.to_epoch)
            { return Err(EpochError::Conflict); }
            group.merge_pending_commit(self).map_err(|_| EpochError::InvalidCommit)?;
        } else {
            if group.pending_commit().is_some() { return Err(EpochError::Conflict); }
            let incoming = MlsMessageIn::tls_deserialize_exact(row.commit_wire)
                .map_err(|_| EpochError::InvalidCommit)?
                .try_into_protocol_message().map_err(|_| EpochError::InvalidCommit)?;
            if incoming.group_id().as_slice() != row.group_id.as_slice() ||
                incoming.epoch().as_u64() != row.from_epoch || !incoming.is_handshake_message()
            { return Err(EpochError::InvalidCommit); }
            let processed = group.process_message(self, incoming).map_err(|_| EpochError::InvalidCommit)?;
            let index = match processed.sender() {
                Sender::Member(index) => *index,
                _ => return Err(EpochError::WrongSigner),
            };
            let actual = group.members().find(|member| member.index == index)
                .ok_or(EpochError::WrongSigner)?;
            if processed.credential().credential_type() != CredentialType::Basic ||
                processed.credential().serialized_content() != sender.credential() ||
                &actual.credential != processed.credential() ||
                actual.signature_key.as_slice() != sender.signature_key.as_slice()
            { return Err(EpochError::WrongSigner); }
            let staged = match processed.into_content() {
                ProcessedMessageContent::StagedCommitMessage(staged) => *staged,
                _ => return Err(EpochError::InvalidCommit),
            };
            if staged.epoch().as_u64() != row.to_epoch ||
                staged.queued_proposals().next().is_some() || staged.self_removed()
            { return Err(EpochError::InvalidCommit); }
            group.merge_staged_commit(self, staged).map_err(|_| EpochError::InvalidCommit)?;
        }
        if group.epoch().as_u64() != row.to_epoch || !group.is_active() ||
            group.pending_commit().is_some()
        { return Err(EpochError::InvalidCommit); }
        self.check_members(group.members(), &snapshot.members)?;
        let own = self.own_member(&snapshot.members)?;
        if !group.own_leaf_node().is_some_and(|leaf|
            leaf.credential().serialized_content() == own.credential() &&
            leaf.signature_key().as_slice() == own.signature_key.as_slice())
        { return Err(EpochError::WrongSigner); }
        self.connection().execute(
            "insert into mls_rotation_inbox(commit_id,conversation_id,group_id,from_epoch,
                membership_revision,roster,delivery_order,sender_credential,sender_key,wire)
                values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10)",
            params![row.commit_id.as_slice(), row.conversation_id.as_slice(),
                row.group_id.as_slice(), row.from_epoch as i64, i64::from(row.from_revision),
                &snapshot.encoded, row.delivery_order, sender.credential(),
                sender.signature_key.as_slice(), row.commit_wire],
        )?;
        self.connection().execute(
            "insert into mls_receive_cursor(conversation_id,delivery_order,message_id)
                values(?1,?2,?3) on conflict(conversation_id) do update set
                delivery_order=excluded.delivery_order,message_id=excluded.message_id",
            params![row.conversation_id.as_slice(), row.delivery_order, row.commit_id.as_slice()],
        )?;
        tx.commit().map_err(|_| EpochError::Storage)?;
        // A failed reopen is an uncertain outcome, not permission to replay a different Commit.
        let current = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
        let reopened = self.open_current_group(row.group_id, &current)?;
        if reopened.epoch().as_u64() != row.to_epoch { return Err(EpochError::CorruptState); }
        Ok(RotationOutcome::Applied)
    }

    /// Local retry marker only. The host first confirms the exact published server row AND
    /// successor state; this flag never changes MLS keys, pins or the host's live-roster send gate.
    pub fn mark_rotation_activated(&self, conversation: [u8; 16], commit: [u8; 16])
        -> Result<(), EpochError> {
        if conversation == [0; 16] || commit == [0; 16] { return Err(EpochError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochError::Storage)?;
        let saved: Option<(Vec<u8>, i64)> = self.connection().query_row(
            "select o.group_id,o.from_epoch from mls_rotation_outbox o
                join mls_rotation_inbox i on i.commit_id=o.commit_id and
                    i.conversation_id=o.conversation_id and i.from_epoch=o.from_epoch and
                    i.group_id=o.group_id and i.roster=o.roster and i.wire=o.wire
                where o.conversation_id=?1 and o.commit_id=?2 and i.receipt_acked=1",
            params![conversation.as_slice(), commit.as_slice()], |r| Ok((r.get(0)?, r.get(1)?)),
        ).optional()?;
        let (group, from_epoch) = saved.ok_or(EpochError::Conflict)?;
        let from_epoch = u64::try_from(from_epoch).map_err(|_| EpochError::CorruptState)?;
        if from_epoch == 0 || from_epoch >= i64::MAX as u64 - 1 {
            return Err(EpochError::CorruptState);
        }
        let group: [u8; 32] = group.try_into().map_err(|_| EpochError::CorruptState)?;
        let current = self.current_epoch_snapshot(conversation, group)?;
        let mls = self.open_current_group(group, &current)?;
        if mls.epoch().as_u64() < from_epoch + 1 { return Err(EpochError::CorruptState); }
        self.connection().execute(
            "update mls_rotation_outbox set activation_confirmed=1
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
        )?;
        tx.commit().map_err(|_| EpochError::Storage)
    }

    pub fn unacked_rotations(&self) -> Result<Vec<([u8; 16], [u8; 16])>, EpochError> {
        // Reopen the native group and cursor BEFORE exposing any receipt for a remote ACK. An
        // unvalidated SQLite ID or a server-side acknowledged_at is never enough.
        let rows = {
            let mut stmt = self.connection().prepare(
                "select conversation_id,commit_id,group_id,from_epoch,membership_revision,
                    roster,delivery_order,sender_credential,sender_key,wire
                 from mls_rotation_inbox i where i.receipt_acked=0 and
                    i.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=i.conversation_id),1)
                 order by i.rowid")?;
            let collected = stmt.query_map([], |r| Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?, r.get::<_, i64>(3)?, r.get::<_, i64>(4)?,
                r.get::<_, Vec<u8>>(5)?, r.get::<_, i64>(6)?, r.get::<_, Vec<u8>>(7)?,
                r.get::<_, Vec<u8>>(8)?, r.get::<_, Vec<u8>>(9)?)))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        rows.into_iter().map(|(conversation, id, group, from, revision, roster, order,
            credential, key, wire)| {
            let conversation: [u8; 16] = conversation.try_into().map_err(|_| EpochError::CorruptState)?;
            let id: [u8; 16] = id.try_into().map_err(|_| EpochError::CorruptState)?;
            let group: [u8; 32] = group.try_into().map_err(|_| EpochError::CorruptState)?;
            let from = u64::try_from(from).map_err(|_| EpochError::CorruptState)?;
            if from == 0 || from >= i64::MAX as u64 - 1 || order <= 0 ||
                !(32..=MAX_COMMIT_WIRE).contains(&wire.len())
            { return Err(EpochError::CorruptState); }
            let prior = self.epoch_snapshot(conversation, group, from)?;
            let successor = self.epoch_snapshot(conversation, group, from + 1)?;
            if revision != i64::from(prior.revision) || roster != prior.encoded ||
                successor.encoded != roster || !prior.members.iter().any(|member|
                    member.credential() == credential && member.signature_key.as_slice() == key.as_slice())
            { return Err(EpochError::CorruptState); }
            let current = self.current_epoch_snapshot(conversation, group)?;
            self.open_current_group(group, &current)?;
            if current.epoch <= from ||
                self.application_cursor(conversation)?.is_none_or(|cursor|
                    cursor.delivery_order < order)
            { return Err(EpochError::CorruptState); }
            Ok((conversation, id))
        }).collect()
    }

    /// The relay ACK is not MLS evidence. Only this installed, authenticated inbox entry is
    /// eligible; marking an ACK must never advance the application/Commit cursor.
    pub fn mark_rotation_acknowledged(&self, conversation: [u8; 16], commit: [u8; 16])
        -> Result<(), EpochError> {
        if conversation == [0; 16] || commit == [0; 16] { return Err(EpochError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| EpochError::Storage)?;
        let saved: Option<(Vec<u8>, Vec<u8>, i64)> = self.connection().query_row(
            "select group_id,roster,from_epoch from mls_rotation_inbox
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        ).optional()?;
        let (group, roster, from_epoch) = saved.ok_or(EpochError::Conflict)?;
        let from_epoch = u64::try_from(from_epoch).map_err(|_| EpochError::CorruptState)?;
        if from_epoch == 0 || from_epoch >= i64::MAX as u64 - 1 {
            return Err(EpochError::CorruptState);
        }
        let group: [u8; 32] = group.try_into().map_err(|_| EpochError::CorruptState)?;
        let snapshot = self.epoch_snapshot(conversation, group, from_epoch + 1)?;
        if snapshot.encoded != roster { return Err(EpochError::CorruptState); }
        let current = self.current_epoch_snapshot(conversation, group)?;
        let mls = self.open_current_group(group, &current)?;
        if mls.epoch().as_u64() < from_epoch + 1 { return Err(EpochError::CorruptState); }
        self.connection().execute(
            "update mls_rotation_inbox set receipt_acked=1 where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()],
        )?;
        tx.commit().map_err(|_| EpochError::Storage)
    }

    pub(crate) fn unfinished_application(&self, conversation: [u8; 16]) -> Result<bool, EpochError> {
        let count: i64 = self.connection().query_row(
            "select exists(select 1 from mls_receive_inbox i where i.conversation_id=?1
                    and i.completed=0 and i.epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=?1),1))
                or exists(select 1 from mls_send_outbox s where s.conversation_id=?1 and
                  s.epoch>=coalesce((select max(to_epoch)
                      from mls_rejoin_welcome_inbox where conversation_id=?1),1) and
                  not exists(select 1 from mls_receive_inbox i where i.message_id=s.message_id
                    and i.conversation_id=s.conversation_id and i.completed=1))",
            params![conversation.as_slice()], |r| r.get(0),
        )?;
        Ok(count != 0)
    }

    fn rotation_outbox(&self, conversation: [u8; 16], epoch: u64)
        -> Result<Option<(Vec<u8>, Vec<u8>)>, EpochError> {
        self.connection().query_row(
            "select commit_id,wire from mls_rotation_outbox where conversation_id=?1 and from_epoch=?2",
            params![conversation.as_slice(), epoch as i64], |r| Ok((r.get(0)?, r.get(1)?)),
        ).optional().map_err(Into::into)
    }
}

fn validate_context(conversation: [u8; 16], commit: [u8; 16], group: [u8; 32],
    epoch: u64, revision: u32) -> Result<(), EpochError> {
    if conversation == [0; 16] || commit == [0; 16] || group == [0; 32] ||
        epoch == 0 || epoch >= i64::MAX as u64 || revision == 0 || revision > i32::MAX as u32
    { return Err(EpochError::InvalidInput); }
    Ok(())
}

fn canonical(members: &[Member]) -> Vec<Member> {
    let mut sorted = members.to_vec();
    sorted.sort_by_key(Member::credential);
    sorted
}
