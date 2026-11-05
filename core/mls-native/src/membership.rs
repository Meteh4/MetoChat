//! A *reserved*, immutable membership transition is signed by the current MLS group. The
//! reservation survives a crash BEFORE the server claims single-use KeyPackages. The staged
//! Commit, optional Welcome, package refs and previous roster are then stored in one SQLCipher
//! transaction BEFORE publication. Neither relay metadata nor a first-observed key independently
//! authenticates an identity. A signed Commit plus exact active relay state is necessary for
//! sending after a device-only roster change; no manual comparison is required.

use std::collections::{BTreeMap, BTreeSet};

use openmls::prelude::{tls_codec::Deserialize as _, *};
use rusqlite::{params, OptionalExtension};

use crate::{application::ApplicationError, epoch::EpochError,
    initial::{BootstrapError, ClaimedPackage, Member, PackageTarget},
    MlsDeviceStore, Transaction, SUITE};

const MAX_WIRE: usize = 262_144;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MembershipError {
    InvalidInput, IncompleteRoster, UntrustedRoster, WrongSigner, InvalidKeyPackage,
    InvalidCommit, Conflict, OutOfOrder, StaleEpoch, PendingApplication, CorruptState,
    Storage, Protocol,
}

impl From<rusqlite::Error> for MembershipError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}
impl From<BootstrapError> for MembershipError {
    fn from(value: BootstrapError) -> Self {
        match value {
            BootstrapError::MissingPin => Self::UntrustedRoster,
            BootstrapError::IncompleteRoster => Self::IncompleteRoster,
            BootstrapError::WrongSigner => Self::WrongSigner,
            BootstrapError::InvalidKeyPackage | BootstrapError::PackageRefMismatch => Self::InvalidKeyPackage,
            BootstrapError::Conflict => Self::Conflict,
            BootstrapError::Storage => Self::Storage,
            BootstrapError::Protocol | BootstrapError::WrongWelcome => Self::Protocol,
            BootstrapError::InvalidInput => Self::InvalidInput,
        }
    }
}
impl From<EpochError> for MembershipError {
    fn from(value: EpochError) -> Self {
        match value {
            EpochError::Storage => Self::Storage,
            EpochError::PendingApplication => Self::PendingApplication,
            EpochError::StaleEpoch => Self::StaleEpoch,
            _ => Self::CorruptState,
        }
    }
}
impl From<ApplicationError> for MembershipError {
    fn from(value: ApplicationError) -> Self {
        match value {
            ApplicationError::UntrustedRoster => Self::UntrustedRoster,
            ApplicationError::WrongSigner => Self::WrongSigner,
            ApplicationError::Storage => Self::Storage,
            ApplicationError::StaleEpoch => Self::StaleEpoch,
            // PendingAttempt can also mean a staged Commit, not only an unsent application.
            ApplicationError::PendingAttempt => Self::Conflict,
            _ => Self::CorruptState,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MembershipIntent {
    pub conversation_id: [u8; 16],
    pub commit_id: [u8; 16],
    pub group_id: [u8; 32],
    pub from_epoch: u64,
    pub from_revision: u32,
    pub to_revision: u32,
    pub to_roster: Vec<Member>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PreparedMembership {
    pub intent: MembershipIntent,
    pub from_roster: Vec<Member>,
    pub recipients: Vec<PackageTarget>,
    pub commit_wire: Vec<u8>,
    pub welcome_wire: Option<Vec<u8>>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MembershipOutcome { Applied, AlreadyStored }

/// The relay orders the Commit but cannot attest the membership change. OpenMLS validates the
/// sender signature and the complete successor tree before any new pins or cursor are written.
pub struct MembershipDelivery<'a> {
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
    pub commit_wire: &'a [u8],
    pub wire_version: u32,
    pub delivery_order: i64,
}

fn encoded(members: &[Member]) -> Result<Vec<u8>, MembershipError> {
    // A two-person group can retain one signed leaf after the other account exits.
    if !(1..=256).contains(&members.len()) { return Err(MembershipError::IncompleteRoster); }
    let mut ids = BTreeSet::new();
    let mut keys = BTreeSet::new();
    let mut revisions = BTreeMap::new();
    for member in members {
        if member.user_id == [0; 16] || !crate::valid_device_id(&member.device_id) ||
            member.signature_key == [0; 32] || member.directory_revision <= 0 ||
            !ids.insert((member.user_id, member.device_id.as_str())) ||
            !keys.insert(member.signature_key) ||
            revisions.insert(member.user_id, member.directory_revision)
                .is_some_and(|old| old != member.directory_revision)
        { return Err(MembershipError::IncompleteRoster); }
    }
    let mut ordered = members.to_vec();
    ordered.sort_by_key(Member::credential);
    if ordered != members { return Err(MembershipError::IncompleteRoster); }
    let bytes = serde_json::to_vec(members).map_err(|_| MembershipError::Storage)?;
    if bytes.len() > MAX_WIRE { return Err(MembershipError::InvalidInput); }
    Ok(bytes)
}

fn transition(from: &[Member], to: &[Member], from_revision: u32, to_revision: u32)
    -> Result<(Vec<u8>, Vec<u8>, Vec<Member>, Vec<Member>), MembershipError> {
    if from_revision == 0 || to_revision < from_revision || to_revision > i32::MAX as u32 {
        return Err(MembershipError::InvalidInput);
    }
    let old = encoded(from)?;
    let new = encoded(to)?;
    if old == new { return Err(MembershipError::InvalidInput); }
    let removed = from.iter().filter(|member| !to.iter().any(|next|
        next.user_id == member.user_id && next.device_id == member.device_id)).cloned().collect();
    let added = to.iter().filter(|member| !from.iter().any(|old|
        old.user_id == member.user_id && old.device_id == member.device_id)).cloned().collect();
    for member in to {
        if let Some(previous) = from.iter().find(|old|
            old.user_id == member.user_id && old.device_id == member.device_id) {
            if previous.signature_key != member.signature_key ||
                member.directory_revision < previous.directory_revision
            { return Err(MembershipError::UntrustedRoster); }
        }
    }
    // Directory revisions may advance even when the device list does not change, but this is
    // NEVER a key-rotation mechanism: an unchanged credential with a changed signer is rejected.
    Ok((old, new, removed, added))
}

impl MlsDeviceStore {
    /// An account-wide observed directory can already reflect a different chat's signed
    /// transition. For every retained account, require its complete pins to match either the
    /// authenticated predecessor roster or the exact intended successor, never a third state.
    /// A newly added account with existing pins must match those pins too. This is checked again
    /// before signing, because another chat can finish while an intent waits for KeyPackages.
    fn check_transition_pins(&self, from: &[Member], to: &[Member])
        -> Result<(), MembershipError> {
        let users: BTreeSet<_> = from.iter().chain(to).map(|member| member.user_id).collect();
        for user in users {
            let old: Vec<_> = from.iter().filter(|member| member.user_id == user).cloned().collect();
            let next: Vec<_> = to.iter().filter(|member| member.user_id == user).cloned().collect();
            if next.is_empty() { continue; } // A signed removal needs no new pin for the departed.
            if old.is_empty() {
                let saved: Option<i64> = self.connection().query_row(
                    "select revision from observed_directory_revision where user_id=?1",
                    params![user.as_slice()], |row| row.get(0),
                ).optional()?;
                if saved.is_some() { self.check_roster(&next)?; }
                continue;
            }
            match self.check_roster(&old) {
                Ok(_) => {},
                Err(BootstrapError::Storage) => return Err(MembershipError::Storage),
                Err(_) => { self.check_roster(&next)?; },
            }
        }
        Ok(())
    }

    /// Called BEFORE the server's claim RPC. An exact reservation survives crash/reconnect; a
    /// different retry is a conflict, not another Commit ID or another set of claimed packages.
    pub fn reserve_membership(&self, intent: &MembershipIntent)
        -> Result<MembershipIntent, MembershipError> {
        if intent.conversation_id == [0; 16] || intent.commit_id == [0; 16] ||
            intent.group_id == [0; 32] || intent.from_epoch == 0 ||
            intent.from_epoch >= i64::MAX as u64 - 1
        { return Err(MembershipError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| MembershipError::Storage)?;
        let snapshot = self.current_epoch_snapshot(intent.conversation_id, intent.group_id)?;
        let (_from, to, _removed, _added) = transition(&snapshot.members, &intent.to_roster,
            intent.from_revision, intent.to_revision)?;
        if snapshot.epoch != intent.from_epoch || snapshot.revision != intent.from_revision {
            return Err(MembershipError::StaleEpoch);
        }
        self.own_member(&intent.to_roster)?;
        self.check_transition_pins(&snapshot.members, &intent.to_roster)?;
        if self.unfinished_application(intent.conversation_id)? {
            return Err(MembershipError::PendingApplication);
        }
        let group = self.open_current_group(intent.group_id, &snapshot)?;
        let saved = self.membership_intent(intent.conversation_id)?;
        if let Some(previous) = saved {
            if previous != *intent { return Err(MembershipError::Conflict); }
            tx.commit().map_err(|_| MembershipError::Storage)?;
            return Ok(previous);
        }
        let competing: i64 = self.connection().query_row(
            "select exists(select 1 from mls_rotation_outbox where conversation_id=?1 and
                 activation_confirmed=0 and from_epoch>=coalesce((select max(to_epoch)
                     from mls_rejoin_welcome_inbox where conversation_id=?1),1)) +
                 exists(select 1 from mls_rotation_outbox where
                 conversation_id=?1 and from_epoch=?2) +
                 exists(select 1 from mls_membership_inbox where conversation_id=?1 and
                 from_epoch=?2)",
            params![intent.conversation_id.as_slice(), intent.from_epoch as i64], |r| r.get(0))?;
        if competing != 0 || group.pending_commit().is_some() ||
            group.pending_proposals().next().is_some()
        { return Err(MembershipError::Conflict); }
        self.connection().execute(
            "insert into mls_membership_intent(conversation_id,commit_id,group_id,from_epoch,
                from_revision,to_revision,to_roster) values(?1,?2,?3,?4,?5,?6,?7)",
            params![intent.conversation_id.as_slice(), intent.commit_id.as_slice(),
                intent.group_id.as_slice(), intent.from_epoch as i64,
                i64::from(intent.from_revision), i64::from(intent.to_revision), to],
        )?;
        tx.commit().map_err(|_| MembershipError::Storage)?;
        Ok(intent.clone())
    }

    fn membership_intent(&self, conversation: [u8; 16])
        -> Result<Option<MembershipIntent>, MembershipError> {
        let saved: Option<(Vec<u8>, Vec<u8>, i64, i64, i64, Vec<u8>)> = self.connection().query_row(
            "select i.commit_id,i.group_id,i.from_epoch,i.from_revision,i.to_revision,
                i.to_roster from mls_membership_intent i
                left join mls_membership_outbox o on o.commit_id=i.commit_id
                where i.conversation_id=?1 and
                    i.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=?1),1) and
                    (o.commit_id is null or o.activation_confirmed=0)
                order by i.from_epoch desc limit 1",
            params![conversation.as_slice()], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?,
                r.get(3)?, r.get(4)?, r.get(5)?)),
        ).optional()?;
        saved.map(|(id, group, epoch, from_revision, to_revision, roster)| {
            let members: Vec<Member> = serde_json::from_slice(&roster)
                .map_err(|_| MembershipError::CorruptState)?;
            if encoded(&members)? != roster { return Err(MembershipError::CorruptState); }
            Ok(MembershipIntent { conversation_id: conversation,
                commit_id: id.try_into().map_err(|_| MembershipError::CorruptState)?,
                group_id: group.try_into().map_err(|_| MembershipError::CorruptState)?,
                from_epoch: epoch.try_into().map_err(|_| MembershipError::CorruptState)?,
                from_revision: from_revision.try_into().map_err(|_| MembershipError::CorruptState)?,
                to_revision: to_revision.try_into().map_err(|_| MembershipError::CorruptState)?,
                to_roster: members })
        }).transpose()
    }

    /// Reserved-but-not-staged intents and staged-but-not-activated Commits both need recovery.
    pub fn pending_memberships(&self) -> Result<Vec<MembershipIntent>, MembershipError> {
        let ids = {
            let mut stmt = self.connection().prepare(
                "select i.conversation_id from mls_membership_intent i
                 left join mls_membership_outbox o on o.commit_id=i.commit_id
                 where i.from_epoch>=coalesce((select max(to_epoch)
                     from mls_rejoin_welcome_inbox where conversation_id=i.conversation_id),1)
                   and (o.commit_id is null or o.activation_confirmed=0)
                 order by i.conversation_id,i.from_epoch")?;
            let collected = stmt.query_map([], |r| r.get::<_, Vec<u8>>(0))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        let mut seen = BTreeSet::new();
        ids.into_iter().map(|bytes| {
            let conversation: [u8; 16] = bytes.try_into().map_err(|_| MembershipError::CorruptState)?;
            if !seen.insert(conversation) { return Err(MembershipError::CorruptState); }
            self.membership_intent(conversation)?.ok_or(MembershipError::CorruptState)
        }).collect()
    }

    /// Stage the signed transition and private pending Commit atomically with the claimed refs
    /// and wire. A retry always loads identical bytes; it cannot re-encrypt a different Commit.
    pub fn prepare_membership(&self, conversation: [u8; 16], claimed: &[ClaimedPackage])
        -> Result<PreparedMembership, MembershipError> {
        if let Some(prepared) = self.load_prepared_membership(conversation)? {
            let targets: Vec<_> = claimed.iter().map(|entry| entry.target.clone()).collect();
            if targets != prepared.recipients { return Err(MembershipError::Conflict); }
            return Ok(prepared);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| MembershipError::Storage)?;
        let intent = self.membership_intent(conversation)?.ok_or(MembershipError::Conflict)?;
        let snapshot = self.current_epoch_snapshot(conversation, intent.group_id)?;
        if snapshot.epoch != intent.from_epoch || snapshot.revision != intent.from_revision {
            return Err(MembershipError::StaleEpoch);
        }
        let (from, to, removed, added) = transition(&snapshot.members, &intent.to_roster,
            intent.from_revision, intent.to_revision)?;
        self.check_transition_pins(&snapshot.members, &intent.to_roster)?;
        if claimed.len() != added.len() { return Err(MembershipError::InvalidKeyPackage); }
        if self.unfinished_application(conversation)? {
            return Err(MembershipError::PendingApplication);
        }
        let targets: Vec<PackageTarget> = claimed.iter().map(|entry| entry.target.clone()).collect();
        let mut refs = BTreeSet::new();
        let mut packages = Vec::new();
        for (entry, expected) in claimed.iter().zip(added.iter()) {
            if entry.target.member != *expected || entry.target.package_ref == [0; 32] ||
                !refs.insert(entry.target.package_ref) || !(32..=MAX_WIRE).contains(&entry.wire.len())
            { return Err(MembershipError::InvalidKeyPackage); }
            let package = KeyPackageIn::tls_deserialize_exact(&entry.wire)
                .map_err(|_| MembershipError::InvalidKeyPackage)?
                .validate(self.crypto(), ProtocolVersion::Mls10)
                .map_err(|_| MembershipError::InvalidKeyPackage)?;
            if package.ciphersuite() != SUITE ||
                package.leaf_node().credential().credential_type() != CredentialType::Basic ||
                package.leaf_node().credential().serialized_content() != expected.credential() ||
                package.leaf_node().signature_key().as_slice() != expected.signature_key.as_slice() ||
                package.hash_ref(self.crypto()).map_err(|_| MembershipError::Protocol)?
                    .as_slice() != entry.target.package_ref.as_slice()
            { return Err(MembershipError::InvalidKeyPackage); }
            packages.push(package);
        }
        let mut group = self.open_current_group(intent.group_id, &snapshot)?;
        if group.pending_commit().is_some() || group.pending_proposals().next().is_some() {
            return Err(MembershipError::Conflict);
        }
        let removal_indexes: Vec<_> = group.members().filter(|member|
            removed.iter().any(|old| old.credential().as_slice() ==
                member.credential.serialized_content()))
            .map(|member| member.index).collect();
        if removal_indexes.len() != removed.len() { return Err(MembershipError::IncompleteRoster); }
        let signer = self.signer()?;
        // OpenMLS applies the build predicate to our explicit Add/Remove proposals too, not
        // just proposals already queued on the group. Rejecting everything silently creates a
        // self-update without the requested membership change (and no successor Welcome).
        // Pending proposals were rejected above; exclude the queue explicitly, then include
        // every proposal constructed from this immutable, locally reserved transition.
        let bundle = group.commit_builder().consume_proposal_store(false)
            .propose_removals(removal_indexes).propose_adds(packages)
            .force_self_update(true).load_psks(self.storage())
            .map_err(|_| MembershipError::Protocol)?
            .build(self.rand(), self.crypto(), &signer, |_| true)
            .map_err(|_| MembershipError::Protocol)?
            .stage_commit(self).map_err(|_| MembershipError::Protocol)?;
        let pending = group.pending_commit().ok_or(MembershipError::InvalidCommit)?;
        if pending.epoch().as_u64() != intent.from_epoch + 1 ||
            pending.queued_proposals().count() != added.len() + removed.len() ||
            pending.queued_proposals().filter(|proposal|
                matches!(proposal.proposal(), Proposal::Add(_))).count() != added.len() ||
            pending.queued_proposals().filter(|proposal|
                matches!(proposal.proposal(), Proposal::Remove(_))).count() != removed.len()
        { return Err(MembershipError::InvalidCommit); }
        let commit_wire = bundle.commit().to_bytes().map_err(|_| MembershipError::Protocol)?;
        if !(32..=MAX_WIRE).contains(&commit_wire.len()) {
            return Err(MembershipError::InvalidCommit);
        }
        let welcome_wire = bundle.to_welcome_msg().map(|message| message.to_bytes()
            .map_err(|_| MembershipError::Protocol)).transpose()?;
        if added.is_empty() != welcome_wire.is_none() ||
            welcome_wire.as_ref().is_some_and(|wire| !(32..=MAX_WIRE).contains(&wire.len()))
        { return Err(MembershipError::Protocol); }
        if let Some(wire) = &welcome_wire {
            let message = MlsMessageIn::tls_deserialize_exact(wire)
                .map_err(|_| MembershipError::Protocol)?;
            let welcome = match message.extract() {
                MlsMessageBodyIn::Welcome(welcome) => welcome,
                _ => return Err(MembershipError::Protocol),
            };
            if welcome.ciphersuite() != SUITE || welcome.secrets().len() != targets.len() ||
                welcome.secrets().iter().map(|secret| secret.new_member().as_slice().to_vec())
                    .collect::<BTreeSet<_>>() != refs.iter().map(|r| r.to_vec()).collect()
            { return Err(MembershipError::InvalidKeyPackage); }
        }
        let recipients = serde_json::to_vec(&targets).map_err(|_| MembershipError::Storage)?;
        if recipients.len() > MAX_WIRE { return Err(MembershipError::InvalidInput); }
        for target in &targets {
            self.connection().execute(
                "insert into mls_claimed_refs(package_ref,conversation_id) values(?1,?2)",
                params![target.package_ref.as_slice(), conversation.as_slice()],
            ).map_err(|_| MembershipError::Conflict)?;
        }
        self.connection().execute(
            "insert into mls_membership_outbox(commit_id,conversation_id,group_id,from_epoch,
                from_revision,to_revision,from_roster,to_roster,recipients,wire,welcome_wire)
                values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11)",
            params![intent.commit_id.as_slice(), conversation.as_slice(), intent.group_id.as_slice(),
                intent.from_epoch as i64, i64::from(intent.from_revision), i64::from(intent.to_revision),
                from, to, recipients, commit_wire, welcome_wire],
        )?;
        tx.commit().map_err(|_| MembershipError::Storage)?;
        self.load_prepared_membership(conversation)?.ok_or(MembershipError::CorruptState)
    }

    /// An author may retry only this immutable, SQLCipher-backed wire after an uncertain RPC.
    pub fn load_prepared_membership(&self, conversation: [u8; 16])
        -> Result<Option<PreparedMembership>, MembershipError> {
        if conversation == [0; 16] { return Err(MembershipError::InvalidInput); }
        let saved: Option<(Vec<u8>, Vec<u8>, Vec<u8>, Vec<u8>, Vec<u8>, Option<Vec<u8>>,
            Vec<u8>, i64, i64, i64)> = self.connection().query_row(
                "select from_roster,to_roster,recipients,wire,commit_id,welcome_wire,
                 group_id,from_epoch,from_revision,to_revision
                 from mls_membership_outbox where conversation_id=?1 and activation_confirmed=0
                   and from_epoch>=coalesce((select max(to_epoch)
                       from mls_rejoin_welcome_inbox where conversation_id=?1),1)
                 order by from_epoch desc limit 1",
                params![conversation.as_slice()], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?,
                    r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?, r.get(8)?, r.get(9)?)),
            ).optional()?;
        let Some((old, next, targets, wire, id, welcome, group, epoch, from_rev, to_rev)) = saved
            else { return Ok(None); };
        let intent = self.membership_intent(conversation)?.ok_or(MembershipError::CorruptState)?;
        if id.as_slice() != intent.commit_id.as_slice() ||
            group.as_slice() != intent.group_id.as_slice() ||
            epoch != intent.from_epoch as i64 || from_rev != i64::from(intent.from_revision) ||
            to_rev != i64::from(intent.to_revision) ||
            next != encoded(&intent.to_roster)? || !(32..=MAX_WIRE).contains(&wire.len())
        { return Err(MembershipError::CorruptState); }
        let from_roster: Vec<Member> = serde_json::from_slice(&old)
            .map_err(|_| MembershipError::CorruptState)?;
        let (_from, _to, _, added) = transition(&from_roster, &intent.to_roster,
            intent.from_revision, intent.to_revision)?;
        let recipients: Vec<PackageTarget> = serde_json::from_slice(&targets)
            .map_err(|_| MembershipError::CorruptState)?;
        if recipients.len() != added.len() || recipients.iter().zip(added.iter())
            .any(|(target, member)| target.member != *member) ||
            serde_json::to_vec(&recipients).ok().as_deref() != Some(targets.as_slice()) ||
            welcome.is_none() != added.is_empty()
        { return Err(MembershipError::CorruptState); }
        self.check_binding(conversation, intent.group_id)?;
        for target in &recipients { self.check_claimed_ref(target.package_ref, conversation)?; }
        Ok(Some(PreparedMembership { intent, from_roster, recipients,
            commit_wire: wire, welcome_wire: welcome }))
    }
}

impl MlsDeviceStore {
    /// The author merges ONLY its exact staged Commit after a confirmed relay row; other
    /// retained members process the signed wire. Both paths validate the COMPLETE new tree and
    /// pin transition inside the same transaction as the epoch ledger and delivery cursor.
    pub fn accept_membership_commit(&self, row: &MembershipDelivery<'_>)
        -> Result<MembershipOutcome, MembershipError> {
        if row.conversation_id == [0; 16] || row.commit_id == [0; 16] || row.group_id == [0; 32] ||
            row.sender_id == [0; 16] || !crate::valid_device_id(row.sender_device_id) ||
            row.from_epoch == 0 || row.from_epoch >= i64::MAX as u64 - 1 ||
            row.to_epoch != row.from_epoch + 1 || row.wire_version != 1 ||
            row.delivery_order <= 0 || !(32..=MAX_WIRE).contains(&row.commit_wire.len())
        { return Err(MembershipError::InvalidInput); }
        let (from, to, _removed, _added) = transition(row.from_roster, row.to_roster,
            row.from_revision, row.to_revision)?;
        let sender = row.from_roster.iter().find(|member|
            member.user_id == row.sender_id && member.device_id == row.sender_device_id)
            .ok_or(MembershipError::WrongSigner)?;
        if !row.to_roster.iter().any(|member| member.user_id == sender.user_id &&
            member.device_id == sender.device_id && member.signature_key == sender.signature_key)
        { return Err(MembershipError::WrongSigner); }
        let own = self.own_member(row.to_roster)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| MembershipError::Storage)?;
        // Do not re-merge after a lost ACK. An exact duplicate is harmless; a changed sender,
        // roster, order or wire cannot ride along the old committed ratchet.
        let saved: Option<(Vec<u8>, Vec<u8>, i64, i64, i64, Vec<u8>, Vec<u8>, i64,
            Vec<u8>, Vec<u8>, Vec<u8>)> = self.connection().query_row(
            "select commit_id,group_id,from_epoch,from_revision,to_revision,from_roster,
                to_roster,delivery_order,sender_credential,sender_key,wire
                from mls_membership_inbox where conversation_id=?1 and from_epoch=?2",
            params![row.conversation_id.as_slice(), row.from_epoch as i64], |r| Ok((r.get(0)?,
                r.get(1)?,r.get(2)?,r.get(3)?,r.get(4)?,r.get(5)?,r.get(6)?,r.get(7)?,
                r.get(8)?,r.get(9)?,r.get(10)?)),
        ).optional()?;
        if let Some((id, group, epoch, from_rev, to_rev, old, next, order,
            credential, key, wire)) = saved {
            if id.as_slice() != row.commit_id.as_slice() || group.as_slice() != row.group_id.as_slice() ||
                epoch != row.from_epoch as i64 || from_rev != i64::from(row.from_revision) ||
                to_rev != i64::from(row.to_revision) || old != from || next != to ||
                order != row.delivery_order || credential != sender.credential() ||
                key.as_slice() != sender.signature_key.as_slice() || wire != row.commit_wire
            { return Err(MembershipError::Conflict); }
            let snapshot = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
            self.open_current_group(row.group_id, &snapshot)?;
            if snapshot.epoch < row.to_epoch ||
                self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                    cursor.delivery_order < row.delivery_order ||
                    cursor.delivery_order == row.delivery_order && cursor.message_id != row.commit_id)
            { return Err(MembershipError::CorruptState); }
            tx.commit().map_err(|_| MembershipError::Storage)?;
            return Ok(MembershipOutcome::AlreadyStored);
        }
        let snapshot = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
        if snapshot.epoch != row.from_epoch || snapshot.revision != row.from_revision ||
            snapshot.encoded != from
        { return Err(MembershipError::StaleEpoch); }
        if self.application_cursor(row.conversation_id)?.is_some_and(|cursor|
            row.delivery_order <= cursor.delivery_order)
        { return Err(MembershipError::OutOfOrder); }
        if self.unfinished_application(row.conversation_id)? {
            return Err(MembershipError::PendingApplication);
        }
        let conflict: i64 = self.connection().query_row(
            "select exists(select 1 from mls_rotation_inbox where conversation_id=?1 and
                (from_epoch=?2 or delivery_order=?3)) +
                exists(select 1 from mls_epoch_welcome_inbox where conversation_id=?1 and
                delivery_order=?3) +
                exists(select 1 from mls_rejoin_welcome_inbox where conversation_id=?1 and
                delivery_order=?3) +
                exists(select 1 from mls_receive_inbox where conversation_id=?1 and
                (message_id=?4 or delivery_order=?3)) +
                exists(select 1 from mls_membership_inbox where conversation_id=?1 and
                (commit_id=?4 or delivery_order=?3)) +
                exists(select 1 from mls_rotation_outbox where conversation_id=?1 and
                from_epoch=?2)",
            params![row.conversation_id.as_slice(), row.from_epoch as i64,
                row.delivery_order, row.commit_id.as_slice()], |r| r.get(0))?;
        if conflict != 0 { return Err(MembershipError::Conflict); }
        let mut group = self.open_current_group(row.group_id, &snapshot)?;
        let prepared = self.load_prepared_membership(row.conversation_id)?;
        if let Some(local) = prepared.as_ref() {
            if local.intent.commit_id != row.commit_id || local.intent.group_id != row.group_id ||
                local.intent.from_epoch != row.from_epoch || local.intent.from_revision != row.from_revision ||
                local.intent.to_revision != row.to_revision || local.from_roster != row.from_roster ||
                local.intent.to_roster != row.to_roster || local.commit_wire != row.commit_wire ||
                sender.user_id != self.owner() || sender.device_id != self.device_id() ||
                group.pending_commit().is_none_or(|pending| pending.epoch().as_u64() != row.to_epoch)
            { return Err(MembershipError::Conflict); }
            group.merge_pending_commit(self).map_err(|_| MembershipError::InvalidCommit)?;
        } else {
            if group.pending_commit().is_some() || group.pending_proposals().next().is_some() {
                return Err(MembershipError::Conflict);
            }
            let incoming = MlsMessageIn::tls_deserialize_exact(row.commit_wire)
                .map_err(|_| MembershipError::InvalidCommit)?
                .try_into_protocol_message().map_err(|_| MembershipError::InvalidCommit)?;
            if incoming.group_id().as_slice() != row.group_id.as_slice() ||
                incoming.epoch().as_u64() != row.from_epoch || !incoming.is_handshake_message()
            { return Err(MembershipError::InvalidCommit); }
            let processed = group.process_message(self, incoming)
                .map_err(|_| MembershipError::InvalidCommit)?;
            let index = match processed.sender() {
                Sender::Member(index) => *index,
                _ => return Err(MembershipError::WrongSigner),
            };
            let actual = group.members().find(|member| member.index == index)
                .ok_or(MembershipError::WrongSigner)?;
            if processed.credential().credential_type() != CredentialType::Basic ||
                processed.credential().serialized_content() != sender.credential() ||
                &actual.credential != processed.credential() ||
                actual.signature_key.as_slice() != sender.signature_key.as_slice()
            { return Err(MembershipError::WrongSigner); }
            let staged = match processed.into_content() {
                ProcessedMessageContent::StagedCommitMessage(staged) => *staged,
                _ => return Err(MembershipError::InvalidCommit),
            };
            if staged.epoch().as_u64() != row.to_epoch || staged.self_removed() ||
                staged.queued_proposals().any(|proposal| !matches!(proposal.proposal(),
                    Proposal::Add(_) | Proposal::Remove(_)))
            { return Err(MembershipError::InvalidCommit); }
            group.merge_staged_commit(self, staged)
                .map_err(|_| MembershipError::InvalidCommit)?;
        }
        if !group.is_active() || group.epoch().as_u64() != row.to_epoch ||
            group.pending_commit().is_some() || !group.own_leaf_node()
                .is_some_and(|leaf| crate::initial::leaf_matches(leaf, own))
        { return Err(MembershipError::InvalidCommit); }
        MlsDeviceStore::check_members_unpinned(group.members(), row.to_roster)?;
        // Updating first-observed pins BEFORE the signed MLS tree is verified would turn an
        // attacker-supplied directory row into authority. Both pin and tree writes roll back.
        self.pin_signed_transition(row.from_roster, row.to_roster)?;
        self.check_members(group.members(), row.to_roster)?;
        self.connection().execute(
            "insert into mls_membership_inbox(commit_id,conversation_id,group_id,from_epoch,
                from_revision,to_revision,from_roster,to_roster,delivery_order,sender_credential,
                sender_key,wire) values(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12)",
            params![row.commit_id.as_slice(), row.conversation_id.as_slice(), row.group_id.as_slice(),
                row.from_epoch as i64, i64::from(row.from_revision), i64::from(row.to_revision),
                from, to, row.delivery_order, sender.credential(), sender.signature_key.as_slice(),
                row.commit_wire],
        )?;
        self.connection().execute(
            "insert into mls_receive_cursor(conversation_id,delivery_order,message_id)
                values(?1,?2,?3) on conflict(conversation_id) do update
                set delivery_order=excluded.delivery_order,message_id=excluded.message_id
                where excluded.delivery_order > mls_receive_cursor.delivery_order",
            params![row.conversation_id.as_slice(), row.delivery_order, row.commit_id.as_slice()],
        )?;
        tx.commit().map_err(|_| MembershipError::Storage)?;
        let current = self.current_epoch_snapshot(row.conversation_id, row.group_id)?;
        self.open_current_group(row.group_id, &current)?;
        if current.epoch != row.to_epoch || current.revision != row.to_revision ||
            current.encoded != encoded(row.to_roster)? ||
            self.application_cursor(row.conversation_id)?.is_none_or(|cursor|
                cursor.delivery_order != row.delivery_order || cursor.message_id != row.commit_id)
        { return Err(MembershipError::CorruptState); }
        Ok(MembershipOutcome::Applied)
    }

    /// First-observed pins are changed ONLY by a verified predecessor-tree Commit; existing
    /// credential/key bindings cannot change, revisions cannot roll back and new accounts with
    /// pins from another chat must match EXACTLY. Removed accounts retain historical pins for
    /// unrelated conversations and no recipient gains independent identity assurance here.
    fn pin_signed_transition(&self, from: &[Member], to: &[Member])
        -> Result<(), MembershipError> {
        // A removed installation or changed signer loses its independent local approval in
        // this SQLCipher transaction. Re-adding it requires a fresh out-of-band comparison;
        // no historical receipt silently follows an authorized membership change. This may
        // conservatively require rechecking it in another conversation too.
        for departed in from.iter().filter(|old| !to.iter().any(|next|
            next.user_id == old.user_id && next.device_id == old.device_id &&
                next.signature_key == old.signature_key)) {
            self.connection().execute(
                "delete from mls_device_verification where user_id=?1 and device_id=?2",
                params![departed.user_id.as_slice(), &departed.device_id],
            )?;
        }
        let mut accounts = BTreeMap::<[u8; 16], Vec<&Member>>::new();
        for member in to { accounts.entry(member.user_id).or_default().push(member); }
        for (user, members) in accounts {
            let revision = members[0].directory_revision;
            let previous: Vec<_> = from.iter().filter(|member| member.user_id == user).collect();
            let saved: Option<i64> = self.connection().query_row(
                "select revision from observed_directory_revision where user_id=?1",
                params![user.as_slice()], |r| r.get(0),
            ).optional()?;
            if !previous.is_empty() {
                let old_revision = previous[0].directory_revision;
                let old: Vec<_> = previous.iter().map(|member| (*member).clone()).collect();
                let next: Vec<_> = members.iter().map(|member| (*member).clone()).collect();
                if saved == Some(revision) && revision > old_revision {
                    // A different conversation already authenticated this EXACT successor.
                    // Do not roll its global pins back or silently replace them.
                    self.check_roster(&next)?;
                    continue;
                }
                if saved != Some(old_revision) || revision < old_revision {
                    return Err(MembershipError::UntrustedRoster);
                }
                self.check_roster(&old)?;
                self.connection().execute(
                    "update observed_directory_revision set revision=?2 where user_id=?1",
                    params![user.as_slice(), revision],
                )?;
                self.connection().execute(
                    "delete from observed_device_identity where user_id=?1 and assurance=0",
                    params![user.as_slice()],
                )?;
            } else if saved.is_some() {
                if saved != Some(revision) { return Err(MembershipError::UntrustedRoster); }
                let persisted: Vec<(String, Vec<u8>)> = {
                    let mut stmt = self.connection().prepare(
                        "select device_id,signature_key from observed_device_identity
                            where user_id=?1 and assurance=0 order by device_id")?;
                    let collected = stmt.query_map(params![user.as_slice()], |r| Ok((r.get(0)?, r.get(1)?)))?
                        .collect::<Result<Vec<_>, _>>()?;
                    collected
                };
                if persisted.len() != members.len() || members.iter().any(|member|
                    !persisted.iter().any(|(id, key)| id == &member.device_id &&
                        key.as_slice() == member.signature_key.as_slice()))
                { return Err(MembershipError::UntrustedRoster); }
                continue;
            } else {
                self.connection().execute(
                    "insert into observed_directory_revision(user_id,revision) values(?1,?2)",
                    params![user.as_slice(), revision],
                )?;
            }
            for member in members {
                self.connection().execute(
                    "insert into observed_device_identity(user_id,device_id,signature_key,assurance)
                        values(?1,?2,?3,0)",
                    params![user.as_slice(), &member.device_id, member.signature_key.as_slice()],
                )?;
            }
        }
        Ok(())
    }

    pub fn unacknowledged_memberships(&self)
        -> Result<Vec<([u8; 16], [u8; 16])>, MembershipError> {
        let ids = {
            let mut stmt = self.connection().prepare(
                "select conversation_id,commit_id,group_id,from_epoch,to_revision,to_roster,
                    delivery_order from mls_membership_inbox i where i.receipt_acked=0 and
                    i.from_epoch>=coalesce((select max(to_epoch)
                        from mls_rejoin_welcome_inbox where conversation_id=i.conversation_id),1)
                    order by i.rowid")?;
            let collected = stmt.query_map([], |r| Ok((r.get::<_, Vec<u8>>(0)?, r.get::<_, Vec<u8>>(1)?,
                r.get::<_, Vec<u8>>(2)?, r.get::<_, i64>(3)?, r.get::<_, i64>(4)?,
                r.get::<_, Vec<u8>>(5)?, r.get::<_, i64>(6)?)))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        ids.into_iter().map(|(conversation, commit, group, from_epoch, revision, roster, order)| {
            let conversation: [u8; 16] = conversation.try_into().map_err(|_| MembershipError::CorruptState)?;
            let commit: [u8; 16] = commit.try_into().map_err(|_| MembershipError::CorruptState)?;
            let group: [u8; 32] = group.try_into().map_err(|_| MembershipError::CorruptState)?;
            let epoch = u64::try_from(from_epoch).map_err(|_| MembershipError::CorruptState)?;
            let snapshot = self.epoch_snapshot(conversation, group, epoch + 1)?;
            if snapshot.revision != revision as u32 || snapshot.encoded != roster ||
                self.application_cursor(conversation)?.is_none_or(|cursor|
                    cursor.delivery_order < order ||
                    cursor.delivery_order == order && cursor.message_id != commit)
            { return Err(MembershipError::CorruptState); }
            let current = self.current_epoch_snapshot(conversation, group)?;
            self.open_current_group(group, &current)?;
            Ok((conversation, commit))
        }).collect()
    }

    pub fn mark_membership_acknowledged(&self, conversation: [u8; 16], commit: [u8; 16])
        -> Result<(), MembershipError> {
        if conversation == [0; 16] || commit == [0; 16] { return Err(MembershipError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| MembershipError::Storage)?;
        let known: Option<i64> = self.connection().query_row(
            "select receipt_acked from mls_membership_inbox where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()], |r| r.get(0),
        ).optional()?;
        match known {
            Some(0) => {
                if !self.unacknowledged_memberships()?.contains(&(conversation, commit)) {
                    return Err(MembershipError::CorruptState);
                }
                self.connection().execute("update mls_membership_inbox set receipt_acked=1
                    where conversation_id=?1 and commit_id=?2",
                    params![conversation.as_slice(), commit.as_slice()])?;
            }
            Some(1) => {
                // Preserve idempotency without trusting a forged ACK: reopen this exact chain.
                let group: Vec<u8> = self.connection().query_row(
                    "select group_id from mls_membership_inbox where conversation_id=?1 and commit_id=?2",
                    params![conversation.as_slice(), commit.as_slice()], |r| r.get(0))?;
                let group: [u8; 32] = group.try_into().map_err(|_| MembershipError::CorruptState)?;
                let current = self.current_epoch_snapshot(conversation, group)?;
                self.open_current_group(group, &current)?;
            }
            _ => return Err(MembershipError::Conflict),
        }
        tx.commit().map_err(|_| MembershipError::Storage)
    }

    /// Only the author records the server's activated state. This does not authorize a send or
    /// confer identity verification; it merely retires the durable publication/retry obligation.
    pub fn mark_membership_activated(&self, conversation: [u8; 16], commit: [u8; 16])
        -> Result<(), MembershipError> {
        if conversation == [0; 16] || commit == [0; 16] { return Err(MembershipError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| MembershipError::Storage)?;
        let saved: Option<(Vec<u8>, i64)> = self.connection().query_row(
            "select group_id,activation_confirmed from mls_membership_outbox
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()], |r| Ok((r.get(0)?, r.get(1)?)),
        ).optional()?;
        let (group, confirmed) = saved.ok_or(MembershipError::Conflict)?;
        let group: [u8; 32] = group.try_into().map_err(|_| MembershipError::CorruptState)?;
        let prepared = if confirmed == 0 {
            let pending = self.load_prepared_membership(conversation)?
                .ok_or(MembershipError::CorruptState)?;
            if pending.intent.commit_id != commit { return Err(MembershipError::Conflict); }
            Some(pending)
        } else { None };
        let current = self.current_epoch_snapshot(conversation, group)?;
        self.open_current_group(group, &current)?;
        let stored: Option<(i64, i64)> = self.connection().query_row(
            "select from_epoch,to_revision from mls_membership_inbox
                where conversation_id=?1 and commit_id=?2",
            params![conversation.as_slice(), commit.as_slice()], |r| Ok((r.get(0)?, r.get(1)?)),
        ).optional()?;
        let (from_epoch, _revision) = stored.ok_or(MembershipError::CorruptState)?;
        if current.epoch <= from_epoch as u64 ||
            prepared.as_ref().is_some_and(|p|
                p.intent.from_epoch != from_epoch as u64 || p.intent.group_id != group)
        { return Err(MembershipError::CorruptState); }
        if confirmed == 0 {
            self.connection().execute("update mls_membership_outbox set activation_confirmed=1
                where conversation_id=?1 and commit_id=?2",
                params![conversation.as_slice(), commit.as_slice()])?;
        }
        tx.commit().map_err(|_| MembershipError::Storage)
    }
}
