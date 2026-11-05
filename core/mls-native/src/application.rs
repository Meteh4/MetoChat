//! Application ratchets, immutable outbox, ordered receipt and protected local history.
//!
//! Uses the *same* owner/installation-bound SQLCipher connection, OpenMLS provider and signer as
//! `initial`/`epoch`. No plaintext SQLite fallback, relay trust or legacy message fallback. Only
//! signed membership transitions share this store with same-roster rotations; first-observed
//! identities are NOT independently authenticated. The caller must match the owner-bound
//! signed tree to the active live relay roster/epoch before publishing content or retrying wire.

use std::collections::HashSet;

use openmls::prelude::{tls_codec::Deserialize as _, *};
use rusqlite::{params, OptionalExtension};
use serde::Deserialize;

use crate::{format_uuid, initial::{BootstrapError, Member}, MlsDeviceStore, Transaction};

const MAX_CONTENT: usize = 65_536;
const MAX_WIRE: usize = 262_144;
const MAGIC: &[u8; 4] = b"MCML";
const VERSION: u8 = 1;
const HEADER: usize = 4 + 1 + 32 + 16 + 16 + 8 + 4;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ApplicationError {
    InvalidInput,
    MissingGroup,
    InactiveGroup,
    StaleEpoch,
    UntrustedRoster,
    WrongSigner,
    PendingAttempt,
    DuplicateClientId,
    MissingOutbox,
    CorruptState,
    ReplayConflict,
    OutOfOrder,
    InvalidWire,
    WrongSender,
    EnvelopeMismatch,
    UnsupportedMessage,
    Storage,
    Protocol,
}

impl From<rusqlite::Error> for ApplicationError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}

impl From<BootstrapError> for ApplicationError {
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

/// Exact committed wire: its client ID must never be encrypted a second time. The saved roster
/// contains *first-observed*, NOT independently verified, identities. Never display it as trusted.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PreparedApplication {
    pub conversation_id: [u8; 16],
    pub client_id: [u8; 16],
    pub group_id: [u8; 32],
    pub epoch: u64,
    pub membership_revision: u32,
    pub wire_version: u32,
    pub sender_device_id: String,
    pub roster: Vec<Member>,
    pub wire: Vec<u8>,
}

/// Claimed server metadata. The authenticated sender and inner context come *only* from MLS or
/// from a byte-for-byte match to this installation's durable sender outbox (own-device echo).
pub struct ApplicationDelivery<'a> {
    pub message_id: [u8; 16],
    pub conversation_id: [u8; 16],
    pub client_id: [u8; 16],
    pub group_id: [u8; 32],
    pub epoch: u64,
    pub membership_revision: u32,
    pub wire_version: u32,
    pub sender_id: [u8; 16],
    pub sender_device_id: &'a str,
    pub roster: &'a [Member],
    pub wire: &'a [u8],
    pub delivery_order: i64,
    pub created_at_us: i64,
    /// Server-frozen role at this send; never authorizes MLS identity or an application send.
    pub sender_was_group_admin: bool,
}

/// Only content from an authenticated MLS sender or the exact locally committed sender outbox.
#[derive(Clone, PartialEq, Eq)]
pub struct OpenedApplication {
    pub message_id: [u8; 16],
    pub conversation_id: [u8; 16],
    pub client_id: [u8; 16],
    pub group_id: [u8; 32],
    pub epoch: u64,
    pub created_at_us: i64,
    /// The relay's immutable commit order, not wall-clock time. v12 sender ACKs can be unknown
    /// until their exact own-device echo or a subsequent readback supplies the same order.
    pub delivery_order: Option<i64>,
    pub sender_id: [u8; 16],
    pub sender_device_id: String,
    pub content: Vec<u8>,
    /// Immutable, server-captured role metadata stored beside this authenticated MLS row.
    pub sender_was_group_admin: bool,
    /// Local-only metadata inside the owner's SQLCipher DB. Never part of an MLS wire.
    pub is_starred: bool,
    /// Delete-for-me is a personal UI mask; the authenticated row and receive cursor remain.
    pub is_hidden: bool,
}

// A failing assertion or log must never accidentally print decrypted message content.
impl std::fmt::Debug for OpenedApplication {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("OpenedApplication")
            .field("message_id", &self.message_id)
            .field("content_length", &self.content.len())
            .finish_non_exhaustive()
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ApplicationCursor {
    pub delivery_order: i64,
    pub message_id: [u8; 16],
}

pub(crate) struct Snapshot {
    pub(crate) members: Vec<Member>,
    pub(crate) encoded: Vec<u8>,
    pub(crate) revision: u32,
    pub(crate) epoch: u64,
}

struct OutboxRow {
    conversation: Vec<u8>, group: Vec<u8>, epoch: i64, revision: i64,
    roster: Vec<u8>, credential: Vec<u8>, key: Vec<u8>,
    content: Vec<u8>, wire: Vec<u8>, message_id: Option<Vec<u8>>, time: Option<i64>,
    order: Option<i64>, sender_was_group_admin: bool,
}

impl MlsDeviceStore {
    /// A native group alone is not evidence of server activation or independent verification.
    pub fn has_initial_group(&self, conversation: [u8; 16]) -> Result<bool, ApplicationError> {
        if conversation == [0; 16] { return Err(ApplicationError::InvalidInput); }
        let group: Option<Vec<u8>> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![conversation.as_slice()], |row| row.get(0),
        ).optional()?;
        let Some(group) = group else { return Ok(false); };
        let id: [u8; 32] = group.try_into().map_err(|_| ApplicationError::CorruptState)?;
        let snapshot = self.current_epoch_snapshot(conversation, id)?;
        self.open_current_group(id, &snapshot)?;
        Ok(true)
    }

    /// The caller must check the owner-bound signed tree against fresh live relay state.
    /// The UNTRUSTED complete live roster is compared to the signed native tree INSIDE the
    /// ratchet transaction. A substituted/omitted signer cannot advance a sender generation.
    /// This match does not independently authenticate first-observed recipient identities.
    /// No ciphertext escapes until the ratchet, wire and local history have all committed.
    pub fn prepare_application_for_roster(
        &self, conversation: [u8; 16], client: [u8; 16], content: &[u8],
        group_id: [u8; 32], epoch: u64, revision: u32, expected_roster: &[Member],
    ) -> Result<PreparedApplication, ApplicationError> {
        self.prepare_application_inner(conversation, client, content, group_id, epoch, revision,
            Some(expected_roster))
    }

    /// Existing native-only cryptographic fixtures deliberately bypass the *host's* relay
    /// request; this API does not exist in shipping builds. The product ABI calls the bound API.
    #[cfg(test)]
    pub fn prepare_application(
        &self, conversation: [u8; 16], client: [u8; 16], content: &[u8],
        group_id: [u8; 32], epoch: u64, revision: u32,
    ) -> Result<PreparedApplication, ApplicationError> {
        self.prepare_application_inner(conversation, client, content, group_id, epoch, revision, None)
    }

    fn prepare_application_inner(
        &self, conversation: [u8; 16], client: [u8; 16], content: &[u8],
        group_id: [u8; 32], epoch: u64, revision: u32, expected_roster: Option<&[Member]>,
    ) -> Result<PreparedApplication, ApplicationError> {
        validate_context(conversation, client)?;
        validate_content(content, conversation, client)?;
        if group_id == [0; 32] || epoch == 0 || epoch >= i64::MAX as u64 || revision == 0 {
            return Err(ApplicationError::StaleEpoch);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        if self.outbox_row(client)?.is_some() { return Err(ApplicationError::DuplicateClientId); }
        let pending: i64 = self.connection().query_row(
            "select exists(select 1 from mls_send_outbox where group_id=?1 and
                message_id is null and epoch>=coalesce((select max(to_epoch)
                    from mls_rejoin_welcome_inbox where conversation_id=?2),1))",
            params![group_id.as_slice(), conversation.as_slice()], |row| row.get(0),
        )?;
        let membership: i64 = self.connection().query_row(
            "select exists(select 1 from mls_membership_intent i
                left join mls_membership_outbox o on o.commit_id=i.commit_id
                where i.conversation_id=?1 and
                i.from_epoch>=coalesce((select max(to_epoch) from mls_rejoin_welcome_inbox
                    where conversation_id=?1),1) and
                (o.commit_id is null or o.activation_confirmed=0))",
            params![conversation.as_slice()], |r| r.get(0),
        )?;
        if pending != 0 || membership != 0 { return Err(ApplicationError::PendingAttempt); }
        let snapshot = self.current_epoch_snapshot(conversation, group_id)?;
        if snapshot.revision != revision || snapshot.epoch != epoch {
            return Err(ApplicationError::StaleEpoch);
        }
        if expected_roster.is_some_and(|expected| snapshot.members.as_slice() != expected) ||
            self.check_roster(&snapshot.members)? != snapshot.encoded
        {
            // Historical signed trees remain readable after another conversation advances
            // an account's pins, but they must never authorize a NEW sender ratchet step.
            return Err(ApplicationError::UntrustedRoster);
        }
        let mut group = self.open_current_group(group_id, &snapshot)?;
        if group.epoch().as_u64() != epoch { return Err(ApplicationError::StaleEpoch); }
        if group.pending_commit().is_some() { return Err(ApplicationError::PendingAttempt); }
        let own = self.own_member(&snapshot.members)?;
        let signer = self.signer()?;
        let payload = encode_payload(group_id, conversation, client, epoch, content);
        let wire = group.create_message(self, &signer, &payload)
            .map_err(|_| ApplicationError::Protocol)?.to_bytes()
            .map_err(|_| ApplicationError::Protocol)?;
        if wire.len() < 32 || wire.len() > MAX_WIRE { return Err(ApplicationError::InvalidWire); }
        self.connection().execute(
            "insert into mls_send_outbox(client_id,conversation_id,group_id,epoch,
                membership_revision,roster,sender_credential,sender_key,content,wire)
             values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10)",
            params![client.as_slice(), conversation.as_slice(), group_id.as_slice(),
                epoch as i64, i64::from(revision), snapshot.encoded, own.credential(),
                own.signature_key.as_slice(), content, &wire],
        )?;
        tx.commit().map_err(|_| ApplicationError::Storage)?;
        // If the post-commit load fails, an uncertain result is retried with the *same* client ID.
        self.prepared_for_content(conversation, client, content)?
            .ok_or(ApplicationError::CorruptState)
    }

    /// None only if the client ID was never committed. A different plaintext/context for a
    /// committed ID is a hard conflict even after a lost native result or relay response.
    pub fn prepared_for_content(
        &self, conversation: [u8; 16], client: [u8; 16], content: &[u8],
    ) -> Result<Option<PreparedApplication>, ApplicationError> {
        validate_context(conversation, client)?;
        validate_content(content, conversation, client)?;
        let Some(row) = self.outbox_row(client)? else { return Ok(None); };
        if row.conversation.as_slice() != conversation.as_slice() || row.content.as_slice() != content {
            return Err(ApplicationError::DuplicateClientId);
        }
        self.load_application(client)?.ok_or(ApplicationError::CorruptState).map(Some)
    }

    pub fn load_application(&self, client: [u8; 16])
        -> Result<Option<PreparedApplication>, ApplicationError> {
        if client == [0; 16] { return Err(ApplicationError::InvalidInput); }
        let Some(row) = self.outbox_row(client)? else { return Ok(None); };
        let conversation = fixed::<16>(&row.conversation)?;
        let group = fixed::<32>(&row.group)?;
        let epoch = u64::try_from(row.epoch).map_err(|_| ApplicationError::CorruptState)?;
        let revision = u32::try_from(row.revision).map_err(|_| ApplicationError::CorruptState)?;
        validate_content(&row.content, conversation, client).map_err(|_| ApplicationError::CorruptState)?;
        let join_epoch: i64 = self.connection().query_row(
            "select coalesce(max(to_epoch),1) from mls_rejoin_welcome_inbox
                where conversation_id=?1", params![conversation.as_slice()], |r| r.get(0),
        )?;
        // Old ACKed sends remain historical; an old UNSENT wire cannot be replayed after exit.
        if row.message_id.is_none() && row.epoch < join_epoch {
            return Err(ApplicationError::StaleEpoch);
        }
        if epoch == 0 || epoch >= i64::MAX as u64 || revision == 0 ||
            row.wire.len() < 32 || row.wire.len() > MAX_WIRE ||
            row.message_id.is_some() != row.time.is_some() ||
            row.time.is_some_and(|value| value <= 0) ||
            row.message_id.as_ref().is_some_and(|id| id.len() != 16) ||
            row.order.is_some_and(|order| order <= 0 || row.message_id.is_none())
        {
            return Err(ApplicationError::CorruptState);
        }
        let snapshot = self.epoch_snapshot(conversation, group, epoch)?;
        if snapshot.encoded != row.roster || snapshot.revision != revision {
            return Err(ApplicationError::StaleEpoch);
        }
        let current = self.current_epoch_snapshot(conversation, group)?;
        let mls = self.open_current_group(group, &current)?;
        if mls.epoch().as_u64() < epoch { return Err(ApplicationError::StaleEpoch); }
        if row.message_id.is_none() && self.check_roster(&current.members)? != current.encoded {
            // Do not replay an unacknowledged ciphertext to a roster whose account pins were
            // advanced by another chat; an ACKed historical row remains readable.
            return Err(ApplicationError::UntrustedRoster);
        }
        let own = self.own_member(&snapshot.members)?;
        if row.credential != own.credential() || row.key.as_slice() != own.signature_key.as_slice() ||
            self.signer()?.to_public_vec() != row.key
        {
            return Err(ApplicationError::WrongSigner);
        }
        Ok(Some(PreparedApplication {
            conversation_id: conversation, client_id: client, group_id: group, epoch,
            membership_revision: revision, wire_version: VERSION as u32,
            sender_device_id: self.device_id().into(),
            roster: snapshot.members, wire: row.wire,
        }))
    }

    pub fn pending_applications(&self) -> Result<Vec<PreparedApplication>, ApplicationError> {
        let ids = {
            let mut stmt = self.connection().prepare(
                "select client_id from mls_send_outbox s where s.message_id is null and
                    s.epoch>=coalesce((select max(to_epoch) from mls_rejoin_welcome_inbox
                        where conversation_id=s.conversation_id),1) order by s.rowid")?;
            let ids = stmt.query_map([], |row| row.get::<_, Vec<u8>>(0))?
                .collect::<Result<Vec<_>, _>>()?;
            ids
        };
        ids.into_iter().map(|id| self.load_application(fixed::<16>(&id)?)?
            .ok_or(ApplicationError::CorruptState)).collect()
    }

    /// Called only after the host compares the EXACT confirmed relay wire/roster/identity to
    /// `load_application`. Acknowledgment never moves the receive cursor or consumes an MLS wire.
    #[cfg(test)]
    pub fn acknowledge_application(
        &self, client: [u8; 16], message: [u8; 16], created_at_us: i64,
        sender_was_group_admin: bool,
    ) -> Result<(), ApplicationError> {
        self.acknowledge_application_inner(client, message, created_at_us, None,
            sender_was_group_admin)
    }

    /// Product sender ACKs persist the exact relay order along with the immutable wire and
    /// server ID/time. A receipt is never permission to advance the receive-feed cursor.
    pub fn acknowledge_application_ordered(
        &self, client: [u8; 16], message: [u8; 16], created_at_us: i64,
        delivery_order: i64, sender_was_group_admin: bool,
    ) -> Result<(), ApplicationError> {
        if delivery_order <= 0 { return Err(ApplicationError::InvalidInput); }
        self.acknowledge_application_inner(client, message, created_at_us,
            Some(delivery_order), sender_was_group_admin)
    }

    fn acknowledge_application_inner(
        &self, client: [u8; 16], message: [u8; 16], created_at_us: i64,
        delivery_order: Option<i64>, sender_was_group_admin: bool,
    ) -> Result<(), ApplicationError> {
        if client == [0; 16] || message == [0; 16] || created_at_us <= 0 {
            return Err(ApplicationError::InvalidInput);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let row = self.outbox_row(client)?.ok_or(ApplicationError::MissingOutbox)?;
        let conversation = fixed::<16>(&row.conversation)?;
        let group = fixed::<32>(&row.group)?;
        let epoch = u64::try_from(row.epoch).map_err(|_| ApplicationError::CorruptState)?;
        let snapshot = self.epoch_snapshot(conversation, group, epoch)?;
        if snapshot.encoded != row.roster || snapshot.revision as i64 != row.revision {
            return Err(ApplicationError::StaleEpoch);
        }
        let current = self.current_epoch_snapshot(conversation, group)?;
        self.open_current_group(group, &current)?;
        validate_content(&row.content, conversation, client).map_err(|_| ApplicationError::CorruptState)?;
        let own = self.own_member(&snapshot.members)?;
        if row.credential != own.credential() || row.key.as_slice() != own.signature_key.as_slice() {
            return Err(ApplicationError::WrongSigner);
        }
        let already: Option<(Vec<u8>, Vec<u8>, i64, i64)> = self.connection().query_row(
            "select client_id,wire,sender_was_group_admin,delivery_order
             from mls_receive_inbox where message_id=?1",
            params![message.as_slice()], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        ).optional()?;
        if already.is_some_and(|(saved_id, saved_wire, saved_role, saved_order)|
            saved_id != client || saved_wire != row.wire ||
            saved_role != i64::from(sender_was_group_admin) ||
            delivery_order.is_some_and(|order| order != saved_order)) {
            return Err(ApplicationError::ReplayConflict);
        }
        if let Some(order) = delivery_order {
            let conflict: i64 = self.connection().query_row(
                "select exists(select 1 from mls_receive_inbox where conversation_id=?1
                    and delivery_order=?2 and message_id!=?3) +
                    exists(select 1 from mls_send_outbox where conversation_id=?1
                    and delivery_order=?2 and client_id!=?4)",
                params![conversation.as_slice(), order, message.as_slice(), client.as_slice()],
                |r| r.get(0),
            )?;
            if conflict != 0 { return Err(ApplicationError::ReplayConflict); }
        }
        if let Some(saved) = row.message_id {
            if saved != message || row.time != Some(created_at_us) ||
                row.sender_was_group_admin != sender_was_group_admin ||
                delivery_order.is_some_and(|order| row.order.is_some_and(|old| old != order))
            { return Err(ApplicationError::ReplayConflict); }
            // Backfill a v12 sender ACK ONLY from the same exact readback/echo. Never guess from
            // created_at, and never change an already-recorded order.
            if let Some(order) = delivery_order {
                self.connection().execute(
                    "update mls_send_outbox set delivery_order=?2
                     where client_id=?1 and delivery_order is null",
                    params![client.as_slice(), order],
                )?;
            }
            tx.commit().map_err(|_| ApplicationError::Storage)?;
            return Ok(());
        }
        let changed = self.connection().execute(
            "update mls_send_outbox set message_id=?2,created_at_us=?3,
                sender_was_group_admin=?4,delivery_order=?5
             where client_id=?1 and message_id is null",
            params![client.as_slice(), message.as_slice(), created_at_us,
                i64::from(sender_was_group_admin), delivery_order],
        )?;
        if changed != 1 { return Err(ApplicationError::ReplayConflict); }
        self.index_group_title(conversation, client, message, created_at_us, &row.content,
            sender_was_group_admin)?;
        tx.commit().map_err(|_| ApplicationError::Storage)
    }

    /// Strictly monotonic **committed** global delivery_order. It is NOT necessarily old+1:
    /// orders from other conversations and rolled-back transactions create legitimate gaps.
    pub fn application_cursor(&self, conversation: [u8; 16])
        -> Result<Option<ApplicationCursor>, ApplicationError> {
        if conversation == [0; 16] { return Err(ApplicationError::InvalidInput); }
        let saved: Option<(i64, Vec<u8>)> = self.connection().query_row(
            "select delivery_order,message_id from mls_receive_cursor where conversation_id=?1",
            params![conversation.as_slice()], |row| Ok((row.get(0)?, row.get(1)?)),
        ).optional()?;
        saved.map(|(delivery_order, id)| {
            let message_id = fixed::<16>(&id)?;
            let exists: i64 = self.connection().query_row(
                "select exists(select 1 from mls_receive_inbox where message_id=?1
                    and conversation_id=?2 and delivery_order=?3 and completed=1) +
                    exists(select 1 from mls_rotation_inbox where commit_id=?1
                    and conversation_id=?2 and delivery_order=?3) +
                    exists(select 1 from mls_epoch_welcome_inbox where commit_id=?1
                    and conversation_id=?2 and delivery_order=?3) +
                    exists(select 1 from mls_rejoin_welcome_inbox where commit_id=?1
                    and conversation_id=?2 and delivery_order=?3) +
                    exists(select 1 from mls_membership_inbox where commit_id=?1
                    and conversation_id=?2 and delivery_order=?3)",
                params![id, conversation.as_slice(), delivery_order], |row| row.get(0),
            )?;
            if delivery_order <= 0 || exists != 1 { return Err(ApplicationError::CorruptState); }
            Ok(ApplicationCursor { delivery_order, message_id })
        }).transpose()
    }

    /// Commit the OpenMLS receive ratchet and local history before returning plaintext or
    /// allowing any server order advancement. Repeating an exact staged row after a crash is OK;
    /// a changed ciphertext, order or sender claim is not. Only one uncompleted row per group.
    pub fn stage_application(&self, row: &ApplicationDelivery<'_>)
        -> Result<OpenedApplication, ApplicationError> {
        validate_delivery(row)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let snapshot = self.epoch_snapshot(row.conversation_id, row.group_id, row.epoch)?;
        if snapshot.revision != row.membership_revision || snapshot.members != canonical(row.roster) {
            return Err(ApplicationError::UntrustedRoster);
        }
        if let Some(saved) = self.inbox_row(row.message_id)? {
            let opened = self.open_staged(&saved, row, &snapshot)?;
            let current = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
            self.open_current_group(row.group_id, &current)?;
            if current.epoch < row.epoch || (saved.completed &&
                self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                    cursor.delivery_order < row.delivery_order))
            { return Err(ApplicationError::CorruptState); }
            tx.commit().map_err(|_| ApplicationError::Storage)?;
            return Ok(opened);
        }
        let mut group = self.open_current_group(row.group_id, &snapshot)?;
        if self.application_cursor(row.conversation_id)?.is_some_and(|cursor|
            row.delivery_order <= cursor.delivery_order
        ) { return Err(ApplicationError::OutOfOrder); }
        let conflict: i64 = self.connection().query_row(
            "select exists(select 1 from mls_receive_inbox where
                (group_id=?1 and (client_id=?2 or wire=?3)) or
                (conversation_id=?4 and delivery_order=?5) or
                (conversation_id=?4 and completed=0 and
                    epoch>=coalesce((select max(to_epoch) from mls_rejoin_welcome_inbox
                        where conversation_id=?4),1))) +
                exists(select 1 from mls_send_outbox where conversation_id=?4
                    and delivery_order=?5 and client_id!=?2)",
            params![row.group_id.as_slice(), row.client_id.as_slice(), row.wire,
                row.conversation_id.as_slice(), row.delivery_order], |r| r.get(0),
        )?;
        if conflict != 0 { return Err(ApplicationError::ReplayConflict); }
        let expected = snapshot.members.iter().find(|member|
            member.user_id == row.sender_id && member.device_id == row.sender_device_id
        ).ok_or(ApplicationError::WrongSender)?;
        let (sender, content) = if row.sender_id == self.owner() &&
            row.sender_device_id == self.device_id()
        {
            // OpenMLS cannot decrypt our own sender ciphertext. The *identical* encrypted wire
            // and context are already durably linked to our own content in the SQLCipher outbox.
            let saved = self.outbox_row(row.client_id)?.ok_or(ApplicationError::WrongSender)?;
            if saved.conversation.as_slice() != row.conversation_id.as_slice() || saved.group.as_slice() != row.group_id.as_slice() ||
                saved.epoch != row.epoch as i64 || saved.revision != i64::from(row.membership_revision) ||
                saved.roster != snapshot.encoded || saved.wire.as_slice() != row.wire ||
                saved.credential != expected.credential() || saved.key.as_slice() != expected.signature_key.as_slice() ||
                saved.message_id.as_ref().is_some_and(|id| id != &row.message_id) ||
                saved.time.is_some_and(|time| time != row.created_at_us) ||
                saved.order.is_some_and(|order| order != row.delivery_order)
            {
                return Err(ApplicationError::ReplayConflict);
            }
            validate_content(&saved.content, row.conversation_id, row.client_id)
                .map_err(|_| ApplicationError::CorruptState)?;
            (expected.clone(), saved.content)
        } else {
            let incoming = MlsMessageIn::tls_deserialize_exact(row.wire)
                .map_err(|_| ApplicationError::InvalidWire)?
                .try_into_protocol_message().map_err(|_| ApplicationError::UnsupportedMessage)?;
            if incoming.group_id().as_slice() != row.group_id.as_slice() {
                return Err(ApplicationError::EnvelopeMismatch);
            }
            if incoming.is_handshake_message() { return Err(ApplicationError::UnsupportedMessage); }
            if incoming.epoch().as_u64() != row.epoch { return Err(ApplicationError::StaleEpoch); }
            let processed = group.process_message(self, incoming)
                .map_err(|_| ApplicationError::InvalidWire)?;
            let index = match processed.sender() {
                Sender::Member(index) => *index,
                _ => return Err(ApplicationError::WrongSender),
            };
            let member = group.members().find(|member| member.index == index)
                .ok_or(ApplicationError::WrongSender)?;
            if processed.credential().credential_type() != CredentialType::Basic ||
                &member.credential != processed.credential() ||
                processed.credential().serialized_content() != expected.credential() ||
                member.signature_key.as_slice() != expected.signature_key.as_slice()
            {
                return Err(ApplicationError::WrongSender);
            }
            let opened = match processed.into_content() {
                ProcessedMessageContent::ApplicationMessage(message) => message.into_bytes(),
                _ => return Err(ApplicationError::UnsupportedMessage),
            };
            let content = decode_payload(&opened, row.group_id, row.conversation_id,
                row.client_id, row.epoch)?.to_vec();
            validate_content(&content, row.conversation_id, row.client_id)
                .map_err(|_| ApplicationError::EnvelopeMismatch)?;
            (expected.clone(), content)
        };
        self.connection().execute(
            "insert into mls_receive_inbox(message_id,conversation_id,client_id,group_id,
                epoch,membership_revision,roster,delivery_order,created_at_us,wire,
                sender_credential,sender_key,content,sender_was_group_admin)
             values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14)",
            params![row.message_id.as_slice(), row.conversation_id.as_slice(),
                row.client_id.as_slice(), row.group_id.as_slice(), row.epoch as i64,
                i64::from(row.membership_revision), snapshot.encoded, row.delivery_order,
                row.created_at_us, row.wire, sender.credential(), sender.signature_key.as_slice(),
                &content, i64::from(row.sender_was_group_admin)],
        )?;
        tx.commit().map_err(|_| ApplicationError::Storage)?;
        Ok(opened_application(row.message_id, row.conversation_id, row.client_id,
            row.group_id, row.epoch, row.created_at_us, Some(row.delivery_order), &sender, content,
            row.sender_was_group_admin))
    }

    /// Bind the *same* staged row to the cursor after the host independently validates the v2
    /// content and row identity. Any gap in the globally generated order is legal; skipping a
    /// locally staged predecessor or completing a different wire is not.
    pub fn complete_application(&self, row: &ApplicationDelivery<'_>)
        -> Result<OpenedApplication, ApplicationError> {
        validate_delivery(row)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let snapshot = self.epoch_snapshot(row.conversation_id, row.group_id, row.epoch)?;
        if snapshot.revision != row.membership_revision || snapshot.members != canonical(row.roster) {
            return Err(ApplicationError::UntrustedRoster);
        }
        let saved = self.inbox_row(row.message_id)?.ok_or(ApplicationError::OutOfOrder)?;
        let opened = self.open_staged(&saved, row, &snapshot)?;
        let current = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
        self.open_current_group(row.group_id, &current)?;
        if current.epoch < row.epoch || (!saved.completed && current.epoch != row.epoch) {
            return Err(ApplicationError::StaleEpoch);
        }
        let cursor = self.application_cursor(row.conversation_id)?;
        if saved.completed {
            if cursor.is_none_or(|prior| prior.delivery_order < row.delivery_order) {
                return Err(ApplicationError::CorruptState);
            }
        } else {
            if cursor.is_some_and(|prior| prior.delivery_order >= row.delivery_order) {
                return Err(ApplicationError::OutOfOrder);
            }
            let earlier: i64 = self.connection().query_row(
                "select exists(select 1 from mls_receive_inbox where conversation_id=?1
                    and completed=0 and delivery_order<?2 and
                    epoch>=coalesce((select max(to_epoch) from mls_rejoin_welcome_inbox
                        where conversation_id=?1),1))",
                params![row.conversation_id.as_slice(), row.delivery_order], |r| r.get(0),
            )?;
            if earlier != 0 { return Err(ApplicationError::OutOfOrder); }
            if self.connection().execute(
                "update mls_receive_inbox set completed=1 where message_id=?1 and completed=0",
                params![row.message_id.as_slice()],
            )? != 1 { return Err(ApplicationError::CorruptState); }
            self.connection().execute(
                "insert into mls_receive_cursor(conversation_id,delivery_order,message_id)
                 values(?1,?2,?3) on conflict(conversation_id) do update set
                 delivery_order=excluded.delivery_order,message_id=excluded.message_id",
                params![row.conversation_id.as_slice(), row.delivery_order, row.message_id.as_slice()],
            )?;
            if row.sender_id == self.owner() && row.sender_device_id == self.device_id() {
                // An exact own echo also resolves a lost send ACK, never by opening our own MLS
                // ciphertext and never by advancing the cursor just because send was ACKed.
                self.acknowledge_echo(row)?;
            }
            self.index_group_title(row.conversation_id, row.client_id, row.message_id,
                row.created_at_us, &opened.content, row.sender_was_group_admin)?;
        }
        tx.commit().map_err(|_| ApplicationError::Storage)?;
        Ok(opened)
    }

    pub fn application_history(
        &self, conversation: [u8; 16], before: Option<(i64, [u8; 16])>, limit: u32,
    ) -> Result<Vec<OpenedApplication>, ApplicationError> {
        self.authenticated_history(conversation, before, None, limit, None, false, false)
    }

    /// Durable, locally hidden messages for retrying owner-only archive erasure after a
    /// network failure or restart. The protected hide index is a cursor only: EACH selected
    /// row must still open against the current MLS pins and its exact completed history.
    pub fn hidden_applications(
        &self, conversation: [u8; 16], before: Option<(i64, [u8; 16])>, limit: u32,
    ) -> Result<Vec<OpenedApplication>, ApplicationError> {
        if conversation == [0; 16] || limit == 0 || limit > 100 ||
            before.is_some_and(|(time, id)| time <= 0 || id == [0; 16])
        { return Err(ApplicationError::InvalidInput); }
        // Even an empty page must have a live, authenticated local group.
        self.application_history(conversation, None, 1)?;
        let (before_time, before_id) = before.map_or((None, None), |(time, id)|
            (Some(time), Some(id.to_vec())));
        let mut stmt = self.connection().prepare(
            "select message_id,created_at_us from mls_message_hide
             where conversation_id=?1 and (?2 is null or created_at_us<?2 or
                 (created_at_us=?2 and message_id<?3))
             order by created_at_us desc,message_id desc limit ?4")?;
        let positions = stmt.query_map(params![conversation.as_slice(), before_time, before_id,
            i64::from(limit)], |r| Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, i64>(1)?)))?
            .collect::<Result<Vec<_>, _>>()?;
        positions.into_iter().map(|(id, time)| {
            let id = fixed::<16>(&id)?;
            let row = self.application_record(conversation, id)?
                .ok_or(ApplicationError::CorruptState)?;
            if !row.is_hidden || row.created_at_us != time {
                return Err(ApplicationError::CorruptState);
            }
            Ok(row)
        }).collect()
    }

    /// A v12 sender ACK can lack order until its exact echo or readback. Keep historical
    /// timestamp projection for that conversation until EVERY visible completed row has a
    /// positive order; do not invent order from a timestamp or message UUID.
    pub fn has_complete_application_order(&self, conversation: [u8; 16])
        -> Result<bool, ApplicationError> {
        self.has_initial_group(conversation)?;
        let missing: i64 = self.connection().query_row(
            "select exists(select 1 from mls_send_outbox s where s.conversation_id=?1
                and s.message_id is not null and s.delivery_order is null
                and not exists(select 1 from mls_receive_inbox i
                    where i.message_id=s.message_id and i.completed=1))",
            params![conversation.as_slice()], |r| r.get(0),
        )?;
        Ok(missing == 0)
    }

    /// Relay-order keyset for edits, retractions, reactions and ballots. Timestamp-ordered
    /// timeline pagination is intentionally independent from mutation precedence.
    pub fn application_history_by_order(&self, conversation: [u8; 16],
        before_order: Option<i64>, limit: u32) -> Result<Vec<OpenedApplication>, ApplicationError> {
        if before_order.is_some_and(|order| order <= 0) { return Err(ApplicationError::InvalidInput); }
        self.authenticated_history(conversation, None, before_order, limit, None, false, true)
    }

    /// Exact native ID lookup uses the SAME pin/roster/content validation as paged history.
    /// Include hidden rows ONLY for read-boundary authentication and local updates; they must
    /// not reappear in the chat, search, previews, widgets or the global starred page.
    pub fn application_record(
        &self, conversation: [u8; 16], message_id: [u8; 16],
    ) -> Result<Option<OpenedApplication>, ApplicationError> {
        let mut rows = self.authenticated_history(conversation, None, None, 2, Some(message_id), true, false)?;
        if rows.len() > 1 { return Err(ApplicationError::CorruptState); }
        Ok(rows.pop())
    }

    fn authenticated_history(
        &self, conversation: [u8; 16], before: Option<(i64, [u8; 16])>,
        before_order: Option<i64>, limit: u32, exact: Option<[u8; 16]>,
        include_hidden: bool, ordered: bool,
    ) -> Result<Vec<OpenedApplication>, ApplicationError> {
        if conversation == [0; 16] || limit == 0 || limit > 100 ||
            exact.is_some_and(|id| id == [0; 16]) ||
            before.is_some_and(|(time, id)| time <= 0 || id == [0; 16]) ||
            before_order.is_some_and(|order| order <= 0) ||
            ordered && (before.is_some() || exact.is_some() || include_hidden) ||
            !ordered && before_order.is_some()
        {
            return Err(ApplicationError::InvalidInput);
        }
        // Both confirmed local sends and completed receives live *only* in this SQLCipher DB.
        // Own echoes replace the optimistic send row, not a duplicate timeline entry. Validate
        // the unchanged group/pin snapshot and contiguous rotation ledger ONCE per page.
        let group: Option<Vec<u8>> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![conversation.as_slice()], |row| row.get(0),
        ).optional()?;
        let group = fixed::<32>(&group.ok_or(ApplicationError::MissingGroup)?)?;
        let snapshot = self.current_epoch_snapshot(conversation, group)?;
        self.open_current_group(group, &snapshot)?;
        let (before_time, before_id) = before.map_or((None, None), |(time, id)|
            (Some(time), Some(id.to_vec())));
        let mut stmt = self.connection().prepare(
            "select h.message_id,h.conversation_id,h.client_id,h.group_id,h.epoch,h.created_at_us,
                    h.sender_credential,h.sender_key,h.content,h.membership_revision,h.roster,
                    h.sender_was_group_admin,star.created_at_us,star.conversation_id,
                    hide.created_at_us,hide.conversation_id,h.delivery_order from (
                select message_id,conversation_id,client_id,group_id,epoch,created_at_us,
                    sender_credential,sender_key,content,membership_revision,roster,
                    sender_was_group_admin,delivery_order
                    from mls_receive_inbox where completed=1 and conversation_id=?1
                union all
                select s.message_id,s.conversation_id,s.client_id,s.group_id,s.epoch,
                    s.created_at_us,s.sender_credential,s.sender_key,s.content,
                    s.membership_revision,s.roster,s.sender_was_group_admin,s.delivery_order
                from mls_send_outbox s where s.conversation_id=?1 and s.message_id is not null
                    and not exists(select 1 from mls_receive_inbox i
                        where i.message_id=s.message_id and i.completed=1)
             ) h left join mls_message_star star on star.message_id=h.message_id
                 left join mls_message_hide hide on hide.message_id=h.message_id
             where (?2 is null or h.created_at_us<?2 or
                (h.created_at_us=?2 and h.message_id<?3))
               and (?5 is null or h.message_id=?5)
               and (?6=1 or hide.message_id is null)
               and (?7 is null or h.delivery_order<?7)
             order by case when ?8=1 then h.delivery_order end desc,
                      case when ?8=0 then h.created_at_us end desc,
                      case when ?8=0 then h.message_id end desc limit ?4")?;
        let rows = stmt.query_map(params![conversation.as_slice(), before_time,
            before_id, i64::from(limit), exact.map(|id| id.to_vec()), include_hidden as i64,
            before_order, ordered as i64], |r| {
            Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?, r.get::<_, Vec<u8>>(3)?, r.get::<_, i64>(4)?,
                r.get::<_, i64>(5)?, r.get::<_, Vec<u8>>(6)?, r.get::<_, Vec<u8>>(7)?,
                r.get::<_, Vec<u8>>(8)?, r.get::<_, i64>(9)?, r.get::<_, Vec<u8>>(10)?,
                r.get::<_, i64>(11)?, r.get::<_, Option<i64>>(12)?,
                r.get::<_, Option<Vec<u8>>>(13)?, r.get::<_, Option<i64>>(14)?,
                r.get::<_, Option<Vec<u8>>>(15)?, r.get::<_, Option<i64>>(16)?))
        })?.collect::<Result<Vec<_>, _>>()?;
        rows.into_iter().map(|(message, saved_conversation, client, saved_group, epoch, time,
            credential, key, content, revision, roster, sender_was_group_admin,
            star_time, star_conversation, hide_time, hide_conversation, order)| {
            let id = fixed::<16>(&message)?;
            let client = fixed::<16>(&client)?;
            if saved_conversation.as_slice() != conversation.as_slice() ||
                saved_group.as_slice() != group.as_slice() ||
                epoch < 1 || epoch > snapshot.epoch as i64 || time <= 0 ||
                !matches!(sender_was_group_admin, 0 | 1) ||
                order.is_some_and(|value| value <= 0) || ordered && order.is_none() ||
                star_time.is_some() != star_conversation.is_some() ||
                star_time.is_some_and(|saved| saved != time) ||
                star_conversation.as_ref().is_some_and(|saved| saved.as_slice() != conversation.as_slice()) ||
                hide_time.is_some() != hide_conversation.is_some() ||
                hide_time.is_some_and(|saved| saved != time) ||
                hide_conversation.as_ref().is_some_and(|saved| saved.as_slice() != conversation.as_slice()) ||
                hide_time.is_some() && star_time.is_some()
            { return Err(ApplicationError::CorruptState); }
            let historical = self.epoch_snapshot(conversation, group, epoch as u64)?;
            if revision != i64::from(historical.revision) || roster != historical.encoded {
                return Err(ApplicationError::CorruptState);
            }
            let sender = historical.members.iter().find(|member|
                member.credential() == credential && member.signature_key.as_slice() == key.as_slice()
            ).ok_or(ApplicationError::CorruptState)?;
            validate_content(&content, conversation, client)
                .map_err(|_| ApplicationError::CorruptState)?;
            let mut opened = opened_application(id, conversation, client, group, epoch as u64,
                time, order, sender, content, sender_was_group_admin == 1);
            opened.is_starred = star_time.is_some();
            opened.is_hidden = hide_time.is_some();
            Ok(opened)
        }).collect()
    }

    /// Star metadata is personal to this installation. The relay must never learn that a
    /// message is starred, nor can an unconfirmed/unopened server ID become a local star.
    pub fn set_application_starred(
        &self, conversation: [u8; 16], message_id: [u8; 16], starred: bool,
    ) -> Result<(), ApplicationError> {
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let opened = self.application_record(conversation, message_id)?
            .ok_or(ApplicationError::MissingOutbox)?;
        if opened.is_hidden { return Err(ApplicationError::MissingOutbox); }
        if starred {
            self.connection().execute(
                "insert into mls_message_star(message_id,conversation_id,created_at_us)
                 values(?1,?2,?3) on conflict(message_id) do nothing",
                params![message_id.as_slice(), conversation.as_slice(), opened.created_at_us],
            )?;
        } else {
            self.connection().execute(
                "delete from mls_message_star where message_id=?1 and conversation_id=?2",
                params![message_id.as_slice(), conversation.as_slice()],
            )?;
        }
        tx.commit().map_err(|_| ApplicationError::Storage)
    }

    /// Locally hide a whole visible-chat selection in ONE owner-bound SQLCipher transaction.
    /// Never delete the authenticated receive/outbox row or move its delivery cursor: a delayed
    /// read boundary or a later replay must still authenticate the exact completed message.
    pub fn hide_applications_for_me(
        &self, conversation: [u8; 16], message_ids: &[[u8; 16]],
    ) -> Result<(), ApplicationError> {
        let mut seen = HashSet::new();
        if conversation == [0; 16] || message_ids.is_empty() || message_ids.len() > 100 ||
            message_ids.iter().any(|id| *id == [0; 16] || !seen.insert(*id))
        { return Err(ApplicationError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        // Preflight ALL IDs against completed native history and current pins before changing
        // even one local flag. Missing/staged IDs, cross-chat selections and tampered rows fail.
        let opened: Vec<_> = message_ids.iter().map(|id| self.application_record(conversation, *id)?
            .ok_or(ApplicationError::MissingOutbox)).collect::<Result<_, _>>()?;
        for row in opened {
            self.connection().execute(
                "insert into mls_message_hide(message_id,conversation_id,created_at_us)
                 values(?1,?2,?3) on conflict(message_id) do nothing",
                params![row.message_id.as_slice(), conversation.as_slice(), row.created_at_us],
            )?;
            self.connection().execute(
                "delete from mls_message_star where message_id=?1 and conversation_id=?2",
                params![row.message_id.as_slice(), conversation.as_slice()],
            )?;
        }
        tx.commit().map_err(|_| ApplicationError::Storage)
    }

    /// Page across this owner's *locally starred* authenticated history. Every index row is
    /// re-opened against the current pinned group snapshot; stale or forged rows fail the page,
    /// rather than showing content from a server star RPC or a different conversation.
    pub fn starred_applications(
        &self, before_created_at_us: Option<i64>, limit: u32,
    ) -> Result<Vec<OpenedApplication>, ApplicationError> {
        // Keep the older v2 ABI timestamp-only operation compatible. A zero byte-array is lower
        // than every valid UUID, so equal-time rows remain excluded for its legacy caller.
        self.starred_applications_page(before_created_at_us.map(|time| (time, [0; 16])), limit)
    }

    /// New keyset page for the mixed native/legacy screen. A time-only cursor would skip IDs
    /// sharing that timestamp; message UUIDs sort by bytes on both sides of this boundary.
    pub fn starred_applications_page(
        &self, before: Option<(i64, [u8; 16])>, limit: u32,
    ) -> Result<Vec<OpenedApplication>, ApplicationError> {
        if before.is_some_and(|(time, _)| time <= 0) || limit == 0 || limit > 100 {
            return Err(ApplicationError::InvalidInput);
        }
        let (before_time, before_id) = before.map_or((None, None), |(time, id)|
            (Some(time), Some(id.to_vec())));
        let mut stmt = self.connection().prepare(
            "select message_id,conversation_id,created_at_us from mls_message_star
             where (?1 is null or created_at_us<?1 or
                 (created_at_us=?1 and message_id<?2))
             order by created_at_us desc,message_id desc limit ?3",
        )?;
        let rows = stmt.query_map(params![before_time, before_id, i64::from(limit)], |row| {
            Ok((row.get::<_, Vec<u8>>(0)?, row.get::<_, Vec<u8>>(1)?, row.get::<_, i64>(2)?))
        })?.collect::<Result<Vec<_>, _>>()?;
        rows.into_iter().map(|(message, conversation, time)| {
            let id = fixed::<16>(&message)?;
            let conversation = fixed::<16>(&conversation)?;
            let opened = self.application_record(conversation, id)?
                .ok_or(ApplicationError::CorruptState)?;
            if !opened.is_starred || opened.created_at_us != time {
                return Err(ApplicationError::CorruptState);
            }
            Ok(opened)
        }).collect()
    }

    /// A draft is plaintext *only within SQLCipher*. The host owns its format and must not copy
    /// it to legacy Room drafts, telemetry, local notifications or unencrypted backup.
    pub fn save_application_draft(&self, conversation: [u8; 16], draft: &[u8])
        -> Result<(), ApplicationError> {
        if conversation == [0; 16] || draft.is_empty() || draft.len() > MAX_CONTENT {
            return Err(ApplicationError::InvalidInput);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let group: Option<Vec<u8>> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![conversation.as_slice()], |r| r.get(0),
        ).optional()?;
        let group = fixed::<32>(&group.ok_or(ApplicationError::MissingGroup)?)?;
        let snapshot = self.current_epoch_snapshot(conversation, group)?;
        self.open_current_group(group, &snapshot)?;
        self.connection().execute(
            "insert into mls_protected_draft(conversation_id,content) values(?1,?2)
             on conflict(conversation_id) do update set content=excluded.content",
            params![conversation.as_slice(), draft],
        )?;
        tx.commit().map_err(|_| ApplicationError::Storage)
    }

    pub fn read_application_draft(&self, conversation: [u8; 16])
        -> Result<Option<Vec<u8>>, ApplicationError> {
        if !self.has_initial_group(conversation)? { return Err(ApplicationError::MissingGroup); }
        self.connection().query_row(
            "select content from mls_protected_draft where conversation_id=?1",
            params![conversation.as_slice()], |r| r.get(0),
        ).optional().map_err(Into::into)
    }

    pub fn clear_application_draft(&self, conversation: [u8; 16])
        -> Result<(), ApplicationError> {
        if !self.has_initial_group(conversation)? { return Err(ApplicationError::MissingGroup); }
        self.connection().execute("delete from mls_protected_draft where conversation_id=?1",
            params![conversation.as_slice()])?;
        Ok(())
    }

    fn base_snapshot(&self, conversation: [u8; 16], group: [u8; 32])
        -> Result<Snapshot, ApplicationError> {
        self.check_binding(conversation, group)?;
        // Exactly one origin per conversation. A new installation may start at epoch N via an
        // authenticated successor Welcome and must never claim access to pre-join history.
        let mut stmt = self.connection().prepare(
            "select membership_revision,roster,1 from mls_initial_welcome_outbox
                where conversation_id=?1 and group_id=?2
             union all
             select membership_revision,roster,1 from mls_initial_welcome_inbox
                where conversation_id=?1 and group_id=?2
             union all
             select to_revision,to_roster,to_epoch from mls_epoch_welcome_inbox
                where conversation_id=?1 and group_id=?2")?;
        let rows = stmt.query_map(params![conversation.as_slice(), group.as_slice()],
            |r| Ok((r.get::<_, i64>(0)?, r.get::<_, Vec<u8>>(1)?, r.get::<_, i64>(2)?)))?
            .collect::<Result<Vec<_>, _>>()?;
        let [(revision, encoded, epoch)] = rows.as_slice() else { return Err(ApplicationError::CorruptState); };
        let revision = u32::try_from(*revision).map_err(|_| ApplicationError::CorruptState)?;
        let epoch = u64::try_from(*epoch).map_err(|_| ApplicationError::CorruptState)?;
        if revision == 0 || epoch == 0 || epoch >= i64::MAX as u64 {
            return Err(ApplicationError::CorruptState);
        }
        let members: Vec<Member> = serde_json::from_slice(encoded)
            .map_err(|_| ApplicationError::CorruptState)?;
        let mut ordered = members.clone();
        ordered.sort_by_key(Member::credential);
        if ordered != members || serde_json::to_vec(&ordered).ok().as_deref() != Some(encoded.as_slice()) {
            return Err(ApplicationError::CorruptState);
        }
        self.own_member(&members)?;
        Ok(Snapshot { members, encoded: encoded.clone(), revision, epoch })
    }

    /// Within each membership segment, Commits form one contiguous epoch chain. A later
    /// owner-bound Welcome can start a NEW segment after a confirmed server exit: neither the
    /// removed interval nor pre-join epoch keys are reconstructed from relay claims. Historical
    /// rosters stay in SQLCipher. Global account pins may be newer after a signed transition
    /// in another conversation; only fresh outbound operations require an exact pin match.
    pub(crate) fn epoch_snapshot(&self, conversation: [u8; 16], group: [u8; 32], epoch: u64)
        -> Result<Snapshot, ApplicationError> {
        if epoch == 0 || epoch >= i64::MAX as u64 { return Err(ApplicationError::StaleEpoch); }
        let mut snapshot = self.base_snapshot(conversation, group)?;
        let latest = self.latest_epoch(conversation, snapshot.epoch)?;
        if epoch < snapshot.epoch || epoch > latest { return Err(ApplicationError::StaleEpoch); }
        let inaccessible: i64 = self.connection().query_row(
            "select exists(select 1 from mls_rejoin_welcome_inbox
                where conversation_id=?1 and group_id=?2 and prior_epoch<?3 and to_epoch>?3)",
            params![conversation.as_slice(), group.as_slice(), epoch as i64], |r| r.get(0),
        )?;
        if inaccessible != 0 { return Err(ApplicationError::StaleEpoch); }
        let anchor: Option<(i64, Vec<u8>, i64)> = self.connection().query_row(
            "select to_revision,to_roster,to_epoch from mls_rejoin_welcome_inbox
                where conversation_id=?1 and group_id=?2 and to_epoch<=?3
                order by to_epoch desc limit 1",
            params![conversation.as_slice(), group.as_slice(), epoch as i64],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        ).optional()?;
        if let Some((revision, encoded, joined_epoch)) = anchor {
            let revision = u32::try_from(revision).map_err(|_| ApplicationError::CorruptState)?;
            let joined_epoch = u64::try_from(joined_epoch).map_err(|_| ApplicationError::CorruptState)?;
            let members: Vec<Member> = serde_json::from_slice(&encoded)
                .map_err(|_| ApplicationError::CorruptState)?;
            let mut ordered = members.clone();
            ordered.sort_by_key(Member::credential);
            if revision == 0 || joined_epoch < 2 || joined_epoch > epoch ||
                !(1..=256).contains(&members.len()) || ordered != members ||
                serde_json::to_vec(&members).ok().as_deref() != Some(encoded.as_slice())
            { return Err(ApplicationError::CorruptState); }
            self.own_member(&members)?;
            snapshot = Snapshot { members, encoded, revision, epoch: joined_epoch };
        }
        let total: i64 = self.connection().query_row(
            "select (select count(*) from mls_rotation_inbox where conversation_id=?1 and
                 from_epoch>=?2 and from_epoch<?3) +
                (select count(*) from mls_membership_inbox where conversation_id=?1 and
                 from_epoch>=?2 and from_epoch<?3)",
            params![conversation.as_slice(), snapshot.epoch as i64, epoch as i64], |r| r.get(0),
        )?;
        if total != (epoch - snapshot.epoch) as i64 { return Err(ApplicationError::CorruptState); }
        while snapshot.epoch < epoch {
            let mut stmt = self.connection().prepare(
                "select group_id,membership_revision,roster,membership_revision,roster,
                    sender_credential,sender_key from mls_rotation_inbox
                    where conversation_id=?1 and from_epoch=?2
                 union all
                 select group_id,from_revision,from_roster,to_revision,to_roster,
                    sender_credential,sender_key from mls_membership_inbox
                    where conversation_id=?1 and from_epoch=?2")?;
            let steps = stmt.query_map(params![conversation.as_slice(), snapshot.epoch as i64], |r|
                Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, i64>(1)?, r.get::<_, Vec<u8>>(2)?,
                    r.get::<_, i64>(3)?, r.get::<_, Vec<u8>>(4)?, r.get::<_, Vec<u8>>(5)?,
                    r.get::<_, Vec<u8>>(6)?)))?.collect::<Result<Vec<_>, _>>()?;
            let [(saved_group, from_revision, from_roster, to_revision, to_roster,
                sender_credential, sender_key)] = steps.as_slice()
            else { return Err(ApplicationError::CorruptState); };
            if saved_group.as_slice() != group.as_slice() ||
                *from_revision != i64::from(snapshot.revision) || from_roster != &snapshot.encoded ||
                *to_revision <= 0 || *to_revision > i32::MAX as i64 ||
                !snapshot.members.iter().any(|member| member.credential().as_slice() == sender_credential.as_slice() &&
                    member.signature_key.as_slice() == sender_key.as_slice())
            { return Err(ApplicationError::CorruptState); }
            let members: Vec<Member> = serde_json::from_slice(to_roster)
                .map_err(|_| ApplicationError::CorruptState)?;
            let mut ordered = members.clone();
            ordered.sort_by_key(Member::credential);
            if !(1..=256).contains(&members.len()) || members != ordered ||
                serde_json::to_vec(&members).ok().as_deref() != Some(to_roster.as_slice())
            { return Err(ApplicationError::CorruptState); }
            snapshot.members = members;
            snapshot.encoded = to_roster.clone();
            snapshot.revision = *to_revision as u32;
            snapshot.epoch += 1;
        }
        Ok(snapshot)
    }

    fn latest_epoch(&self, conversation: [u8; 16], base: u64) -> Result<u64, ApplicationError> {
        let last: Option<i64> = self.connection().query_row(
            "select max(from_epoch) from (
                select from_epoch from mls_rotation_inbox where conversation_id=?1
                union all
                select from_epoch from mls_membership_inbox where conversation_id=?1
                union all
                select to_epoch - 1 from mls_rejoin_welcome_inbox where conversation_id=?1)",
            params![conversation.as_slice()], |r| r.get(0),
        )?;
        match last {
            Some(from) if from >= base as i64 && from < i64::MAX - 1 => Ok(from as u64 + 1),
            None => Ok(base),
            _ => Err(ApplicationError::CorruptState),
        }
    }

    pub(crate) fn current_epoch_snapshot(&self, conversation: [u8; 16], group: [u8; 32])
        -> Result<Snapshot, ApplicationError> {
        let base = self.base_snapshot(conversation, group)?;
        self.epoch_snapshot(conversation, group, self.latest_epoch(conversation, base.epoch)?)
    }

    /// Reopen the signed local tree against its SQLCipher epoch ledger. A different conversation
    /// may have already advanced the global directory pins; callers that SEND or display a
    /// stable current identity must additionally check the complete, current pinned roster.
    pub(crate) fn open_current_group(&self, group: [u8; 32], snapshot: &Snapshot)
        -> Result<MlsGroup, ApplicationError> {
        let mls = MlsGroup::load(self.storage(), &GroupId::from_slice(&group))
            .map_err(|_| ApplicationError::Storage)?.ok_or(ApplicationError::MissingGroup)?;
        if !mls.is_active() { return Err(ApplicationError::InactiveGroup); }
        if mls.epoch().as_u64() != snapshot.epoch { return Err(ApplicationError::StaleEpoch); }
        Self::check_members_unpinned(mls.members(), &snapshot.members)?;
        let own = self.own_member(&snapshot.members)?;
        if !mls.own_leaf_node().is_some_and(|leaf|
            leaf.credential().serialized_content() == own.credential() &&
            leaf.signature_key().as_slice() == own.signature_key.as_slice()
        ) { return Err(ApplicationError::WrongSigner); }
        Ok(mls)
    }

    fn outbox_row(&self, client: [u8; 16]) -> Result<Option<OutboxRow>, ApplicationError> {
        self.connection().query_row(
            "select conversation_id,group_id,epoch,membership_revision,roster,
                sender_credential,sender_key,content,wire,message_id,created_at_us,
                sender_was_group_admin,delivery_order from mls_send_outbox where client_id=?1",
            params![client.as_slice()], |r| Ok(OutboxRow {
                conversation: r.get(0)?, group: r.get(1)?, epoch: r.get(2)?, revision: r.get(3)?,
                roster: r.get(4)?, credential: r.get(5)?, key: r.get(6)?, content: r.get(7)?,
                wire: r.get(8)?, message_id: r.get(9)?, time: r.get(10)?,
                sender_was_group_admin: r.get::<_, i64>(11)? == 1,
                order: r.get(12)?,
            }),
        ).optional().map_err(Into::into)
    }

    fn inbox_row(&self, message: [u8; 16]) -> Result<Option<InboxRow>, ApplicationError> {
        self.connection().query_row(
            "select conversation_id,client_id,group_id,epoch,membership_revision,roster,
                delivery_order,created_at_us,wire,sender_credential,sender_key,content,completed,
                sender_was_group_admin from mls_receive_inbox where message_id=?1",
            params![message.as_slice()], |r| Ok(InboxRow {
                conversation: r.get(0)?, client: r.get(1)?, group: r.get(2)?,
                epoch: r.get(3)?, revision: r.get(4)?, roster: r.get(5)?,
                order: r.get(6)?, time: r.get(7)?, wire: r.get(8)?,
                credential: r.get(9)?, key: r.get(10)?, content: r.get(11)?,
                completed: r.get::<_, i64>(12)? == 1,
                sender_was_group_admin: r.get::<_, i64>(13)? == 1,
            }),
        ).optional().map_err(Into::into)
    }

    fn open_staged(&self, saved: &InboxRow, row: &ApplicationDelivery<'_>, snapshot: &Snapshot)
        -> Result<OpenedApplication, ApplicationError> {
        let sender = snapshot.members.iter().find(|member|
            member.user_id == row.sender_id && member.device_id == row.sender_device_id
        ).ok_or(ApplicationError::WrongSender)?;
        if saved.conversation.as_slice() != row.conversation_id.as_slice() || saved.client.as_slice() != row.client_id.as_slice() ||
            saved.group.as_slice() != row.group_id.as_slice() || saved.epoch != row.epoch as i64 ||
            saved.revision != i64::from(row.membership_revision) ||
            saved.roster != snapshot.encoded || saved.order != row.delivery_order ||
            saved.time != row.created_at_us || saved.wire.as_slice() != row.wire ||
            saved.sender_was_group_admin != row.sender_was_group_admin ||
            saved.credential != sender.credential() || saved.key.as_slice() != sender.signature_key.as_slice()
        { return Err(ApplicationError::ReplayConflict); }
        validate_content(&saved.content, row.conversation_id, row.client_id)
            .map_err(|_| ApplicationError::CorruptState)?;
        Ok(opened_application(row.message_id, row.conversation_id, row.client_id,
            row.group_id, row.epoch, row.created_at_us, Some(row.delivery_order), sender,
            saved.content.clone(), saved.sender_was_group_admin))
    }

    fn acknowledge_echo(&self, row: &ApplicationDelivery<'_>) -> Result<(), ApplicationError> {
        let saved = self.outbox_row(row.client_id)?.ok_or(ApplicationError::CorruptState)?;
        if saved.wire.as_slice() != row.wire || saved.message_id.as_ref().is_some_and(|id| id != &row.message_id) ||
            saved.time.is_some_and(|time| time != row.created_at_us) ||
            saved.order.is_some_and(|order| order != row.delivery_order) ||
            saved.message_id.is_some() && saved.sender_was_group_admin != row.sender_was_group_admin
        { return Err(ApplicationError::ReplayConflict); }
        self.connection().execute(
            "update mls_send_outbox set message_id=?2,created_at_us=?3,
                sender_was_group_admin=?4,delivery_order=?5
             where client_id=?1 and (message_id is null or delivery_order is null)",
            params![row.client_id.as_slice(), row.message_id.as_slice(), row.created_at_us,
                i64::from(row.sender_was_group_admin), row.delivery_order],
        )?;
        Ok(())
    }
}

struct InboxRow {
    conversation: Vec<u8>, client: Vec<u8>, group: Vec<u8>, epoch: i64, revision: i64,
    roster: Vec<u8>, order: i64, time: i64, wire: Vec<u8>, credential: Vec<u8>,
    key: Vec<u8>, content: Vec<u8>, completed: bool, sender_was_group_admin: bool,
}

fn fixed<const N: usize>(bytes: &[u8]) -> Result<[u8; N], ApplicationError> {
    bytes.try_into().map_err(|_| ApplicationError::CorruptState)
}

fn canonical(members: &[Member]) -> Vec<Member> {
    let mut result = members.to_vec();
    result.sort_by_key(Member::credential);
    result
}

fn validate_context(conversation: [u8; 16], client: [u8; 16])
    -> Result<(), ApplicationError> {
    if conversation == [0; 16] || client == [0; 16] {
        return Err(ApplicationError::InvalidInput);
    }
    Ok(())
}

// Only the stable context is interpreted here. Optional replyTo/mentions (inside the exact MLS
// ciphertext) are preserved byte-for-byte in the protected outbox/history. Kotlin openMls checks
// their schema after authenticated opening; a server cannot add or change these JSON fields.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct BoundContent {
    conversation_id: String,
    client_id: Option<String>,
    content: serde_json::Value,
}

fn validate_content(content: &[u8], conversation: [u8; 16], client: [u8; 16])
    -> Result<(), ApplicationError> {
    if content.len() < 2 || content.len() > MAX_CONTENT || content[0] != 2 {
        return Err(ApplicationError::InvalidInput);
    }
    let bound: BoundContent = serde_json::from_slice(&content[1..])
        .map_err(|_| ApplicationError::InvalidInput)?;
    if bound.conversation_id != format_uuid(conversation) ||
        bound.client_id.as_deref() != Some(format_uuid(client).as_str()) ||
        !bound.content.is_object()
    { return Err(ApplicationError::InvalidInput); }
    Ok(())
}

fn validate_delivery(row: &ApplicationDelivery<'_>) -> Result<(), ApplicationError> {
    validate_context(row.conversation_id, row.client_id)?;
    if row.message_id == [0; 16] || row.group_id == [0; 32] ||
        row.epoch == 0 || row.epoch >= i64::MAX as u64 ||
        row.membership_revision == 0 || row.wire_version != VERSION as u32 ||
        row.sender_id == [0; 16] ||
        row.sender_device_id.is_empty() || row.delivery_order <= 0 || row.created_at_us <= 0 ||
        row.wire.len() < 32 || row.wire.len() > MAX_WIRE || row.roster.is_empty()
    { return Err(ApplicationError::InvalidInput); }
    Ok(())
}

fn encode_payload(group: [u8; 32], conversation: [u8; 16], client: [u8; 16],
    epoch: u64, content: &[u8]) -> Vec<u8> {
    let mut result = Vec::with_capacity(HEADER + content.len());
    result.extend_from_slice(MAGIC);
    result.push(VERSION);
    result.extend_from_slice(&group);
    result.extend_from_slice(&conversation);
    result.extend_from_slice(&client);
    result.extend_from_slice(&epoch.to_be_bytes());
    result.extend_from_slice(&(content.len() as u32).to_be_bytes());
    result.extend_from_slice(content);
    result
}

fn decode_payload<'a>(raw: &'a [u8], group: [u8; 32], conversation: [u8; 16],
    client: [u8; 16], epoch: u64) -> Result<&'a [u8], ApplicationError> {
    if raw.len() < HEADER + 2 || &raw[..4] != MAGIC || raw[4] != VERSION ||
        raw[5..37] != group || raw[37..53] != conversation || raw[53..69] != client ||
        raw[69..77] != epoch.to_be_bytes()
    { return Err(ApplicationError::EnvelopeMismatch); }
    let length = u32::from_be_bytes(raw[77..81].try_into()
        .map_err(|_| ApplicationError::EnvelopeMismatch)?) as usize;
    if !(2..=MAX_CONTENT).contains(&length) || raw.len() != HEADER + length {
        return Err(ApplicationError::EnvelopeMismatch);
    }
    Ok(&raw[HEADER..])
}

fn opened_application(message_id: [u8; 16], conversation_id: [u8; 16], client_id: [u8; 16],
    group_id: [u8; 32], epoch: u64, created_at_us: i64, delivery_order: Option<i64>,
    sender: &Member, content: Vec<u8>, sender_was_group_admin: bool,
) -> OpenedApplication {
    OpenedApplication {
        message_id, conversation_id, client_id, group_id, epoch, created_at_us, delivery_order,
        sender_id: sender.user_id, sender_device_id: sender.device_id.clone(), content,
        sender_was_group_admin, is_starred: false, is_hidden: false,
    }
}

#[cfg(test)]
mod bound_content_tests {
    use super::*;

    #[test]
    fn encrypted_reply_and_mentions_keep_the_v2_context_binding() {
        let conversation = [1u8; 16];
        let client = [2u8; 16];
        let json = serde_json::json!({
            "conversationId": format_uuid(conversation),
            "clientId": format_uuid(client),
            "content": {"type": "com.metoly.metochat.core.model.message.MessageContent.Text", "body": "hello"},
            "replyTo": {"messageId": "quoted", "senderId": "peer", "kind": "Text", "text": "private"},
            "mentions": ["peer"],
        });
        let mut payload = vec![2u8];
        payload.extend_from_slice(&serde_json::to_vec(&json).unwrap());
        assert!(validate_content(&payload, conversation, client).is_ok());
        assert_eq!(validate_content(&payload, conversation, [3u8; 16]),
            Err(ApplicationError::InvalidInput));
        payload[0] = 1;
        assert_eq!(validate_content(&payload, conversation, client),
            Err(ApplicationError::InvalidInput));
    }
}
