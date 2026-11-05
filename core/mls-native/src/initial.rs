//! First MLS group, Welcome publication and recipient join on the SAME SQLCipher connection as
//! the device signer, KeyPackages and first-observed directory pins. This is not a shipping
//! session provider yet: host vault bindings, independently approved first-contact policy,
//! application/host integration and ordered membership Commits remain separate release gates.

use std::collections::{BTreeMap, BTreeSet};

use openmls::prelude::{tls_codec::Deserialize as _, Member as OpenMlsMember, *};
use openmls_basic_credential::SignatureKeyPair;
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};

use crate::{format_uuid, valid_device_id, MlsDeviceStore, Transaction, SUITE};

const MAX_MEMBERS: usize = 256;
const MAX_WELCOME: usize = 262_144;

/// One directory row. `directory_revision` is the whole target account's observed revision,
/// not an independently verified identity; a server reply alone NEVER elevates assurance.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Member {
    pub user_id: [u8; 16],
    pub device_id: String,
    pub signature_key: [u8; 32],
    pub directory_revision: i64,
}

impl Member {
    pub fn credential(&self) -> Vec<u8> {
        format!("metochat:mls:v1:{}:{}", format_uuid(self.user_id), self.device_id).into_bytes()
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct PackageTarget {
    pub member: Member,
    pub package_ref: [u8; 32],
}

/// The relay's claimed wire and reference are both UNTRUSTED until OpenMLS verifies them.
#[derive(Clone, Debug)]
pub struct ClaimedPackage {
    pub target: PackageTarget,
    pub wire: Vec<u8>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PreparedWelcome {
    pub conversation_id: [u8; 16],
    pub bootstrap_id: [u8; 16],
    pub group_id: [u8; 32],
    pub membership_revision: u32,
    pub roster: Vec<Member>,
    pub recipients: Vec<PackageTarget>,
    pub wire: Vec<u8>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum JoinOutcome {
    Applied,
    AlreadyStored,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BootstrapError {
    InvalidInput,
    IncompleteRoster,
    MissingPin,
    WrongSigner,
    InvalidKeyPackage,
    PackageRefMismatch,
    WrongWelcome,
    Conflict,
    Storage,
    Protocol,
}

impl From<rusqlite::Error> for BootstrapError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}

impl MlsDeviceStore {
    /// Create an epoch-1 group and persist its exact Welcome and group ratchet atomically.
    /// The caller must have FIRST durably reserved `bootstrap_id` before consuming any remote
    /// KeyPackages. An uncertain result is recovered with `load_prepared_initial`, NEVER by
    /// preparing a second group. No wire escapes before the SQLCipher transaction commits.
    pub fn prepare_initial(
        &self, conversation_id: [u8; 16], bootstrap_id: [u8; 16],
        membership_revision: u32, expected: &[Member], claimed: &[ClaimedPackage],
    ) -> Result<PreparedWelcome, BootstrapError> {
        validate_ids(conversation_id, bootstrap_id, membership_revision)?;
        let tx = Transaction::begin(self.connection()).map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_roster(expected)?;
        let ordered_roster: Vec<Member> = serde_json::from_slice(&roster)
            .map_err(|_| BootstrapError::Storage)?;
        let own = self.own_member(expected)?;
        let targets: Vec<_> = claimed.iter().map(|item| item.target.clone()).collect();
        validate_targets(expected, own, &targets)?;
        if self.connection().query_row(
            "select 1 from mls_initial_welcome_outbox where conversation_id=?1",
            params![conversation_id.as_slice()], |row| row.get::<_, i64>(0),
        ).optional()?.is_some() {
            // Another attempt is already committed. Only load/compare that exact attempt.
            return Err(BootstrapError::Conflict);
        }
        let mut packages = Vec::with_capacity(claimed.len());
        for entry in claimed {
            if entry.wire.len() < 32 || entry.wire.len() > MAX_WELCOME {
                return Err(BootstrapError::InvalidKeyPackage);
            }
            let verified = KeyPackageIn::tls_deserialize_exact(&entry.wire)
                .map_err(|_| BootstrapError::InvalidKeyPackage)?
                .validate(self.crypto(), ProtocolVersion::Mls10)
                .map_err(|_| BootstrapError::InvalidKeyPackage)?;
            let identity = entry.target.member.credential();
            if verified.ciphersuite() != SUITE ||
                verified.leaf_node().credential().credential_type() != CredentialType::Basic ||
                verified.leaf_node().credential().serialized_content() != identity.as_slice() ||
                verified.leaf_node().signature_key().as_slice() != entry.target.member.signature_key.as_slice() ||
                verified.hash_ref(self.crypto()).map_err(|_| BootstrapError::Protocol)?
                    .as_slice() != entry.target.package_ref.as_slice()
            {
                return Err(BootstrapError::PackageRefMismatch);
            }
            packages.push(verified);
        }
        // The group id comes from the native CSPRNG, never from the relay or a reusable public
        // conversation id. A collision fails closed; do not publish or advance any ratchet.
        let random = self.rand().random_vec(32).map_err(|_| BootstrapError::Protocol)?;
        let group_id: [u8; 32] = random.try_into().map_err(|_| BootstrapError::Protocol)?;
        if group_id == [0; 32] { return Err(BootstrapError::Protocol); }
        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(SUITE).use_ratchet_tree_extension(true).build();
        let signer = self.signer()?;
        let credential = CredentialWithKey {
            credential: BasicCredential::new(own.credential()).into(),
            signature_key: self.signature_key().to_vec().into(),
        };
        let mut group = MlsGroup::new_with_group_id(
            self, &signer, &config, GroupId::from_slice(&group_id), credential,
        ).map_err(|_| BootstrapError::Protocol)?;
        let (_commit, welcome, _) = group.add_members(self, &signer, &packages)
            .map_err(|_| BootstrapError::Protocol)?;
        let wire = welcome.to_bytes().map_err(|_| BootstrapError::Protocol)?;
        if !(32..=MAX_WELCOME).contains(&wire.len()) { return Err(BootstrapError::Protocol); }
        verify_welcome_refs(&wire, &targets)?;
        group.merge_pending_commit(self).map_err(|_| BootstrapError::Protocol)?;
        if !group.is_active() || group.epoch().as_u64() != 1 ||
            !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        {
            return Err(BootstrapError::Protocol);
        }
        self.check_members(group.members(), expected)?;
        let recipients = encode_targets(&targets)?;
        let ordered_recipients = decode_targets(&recipients)?;
        for target in &targets {
            self.connection().execute(
                "insert into mls_claimed_refs(package_ref,conversation_id) values (?1,?2)",
                params![target.package_ref.as_slice(), conversation_id.as_slice()],
            ).map_err(|_| BootstrapError::Conflict)?;
        }
        self.connection().execute(
            "insert into mls_group_binding(conversation_id,group_id) values(?1,?2)",
            params![conversation_id.as_slice(), group_id.as_slice()],
        ).map_err(|_| BootstrapError::Conflict)?;
        self.connection().execute(
            "insert into mls_initial_welcome_outbox(
                conversation_id,bootstrap_id,group_id,membership_revision,roster,recipients,wire
             ) values(?1,?2,?3,?4,?5,?6,?7)",
            params![conversation_id.as_slice(), bootstrap_id.as_slice(), group_id.as_slice(),
                i64::from(membership_revision), &roster, &recipients, &wire],
        )?;
        tx.commit().map_err(|_| BootstrapError::Storage)?;
        // A failure after commit is an uncertain outcome, never a reason to create another
        // group. The caller must load this exact durable attempt before publishing.
        let reloaded = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Storage)?;
        if !reloaded.is_active() || reloaded.epoch().as_u64() != 1 ||
            !reloaded.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        {
            return Err(BootstrapError::Conflict);
        }
        self.check_members(reloaded.members(), expected)?;
        Ok(PreparedWelcome { conversation_id, bootstrap_id, group_id,
            membership_revision, roster: ordered_roster, recipients: ordered_recipients, wire })
    }

    /// Re-open a committed Welcome and its group, checking current exact pins and MLS members.
    /// A changed server roster is never silently substituted on a retry.
    pub fn load_prepared_initial(
        &self, conversation_id: [u8; 16],
    ) -> Result<Option<PreparedWelcome>, BootstrapError> {
        if conversation_id == [0; 16] { return Err(BootstrapError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| BootstrapError::Storage)?;
        let saved = self.connection().query_row(
            "select bootstrap_id,group_id,membership_revision,roster,recipients,wire
             from mls_initial_welcome_outbox where conversation_id=?1",
            params![conversation_id.as_slice()],
            |row| Ok((row.get::<_, Vec<u8>>(0)?, row.get::<_, Vec<u8>>(1)?,
                row.get::<_, i64>(2)?, row.get::<_, Vec<u8>>(3)?,
                row.get::<_, Vec<u8>>(4)?, row.get::<_, Vec<u8>>(5)?)),
        ).optional()?;
        let Some((bootstrap, group, revision, saved_roster, encoded, wire)) = saved else {
            tx.commit().map_err(|_| BootstrapError::Storage)?;
            return Ok(None);
        };
        let expected: Vec<Member> = serde_json::from_slice(&saved_roster)
            .map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_roster(&expected)?;
        let own = self.own_member(&expected)?;
        self.signer()?;
        let bootstrap_id: [u8; 16] = bootstrap.try_into().map_err(|_| BootstrapError::Storage)?;
        let group_id: [u8; 32] = group.try_into().map_err(|_| BootstrapError::Storage)?;
        let membership_revision: u32 = revision.try_into().map_err(|_| BootstrapError::Storage)?;
        validate_ids(conversation_id, bootstrap_id, membership_revision)?;
        if group_id == [0; 32] || saved_roster != roster {
            return Err(BootstrapError::IncompleteRoster);
        }
        let targets = decode_targets(&encoded)?;
        validate_targets(&expected, own, &targets)?;
        verify_welcome_refs(&wire, &targets)?;
        self.check_binding(conversation_id, group_id)?;
        for target in &targets { self.check_claimed_ref(target.package_ref, conversation_id)?; }
        let group = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Conflict)?;
        if !group.is_active() || group.epoch().as_u64() != 1 ||
            !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        {
            return Err(BootstrapError::Conflict);
        }
        self.check_members(group.members(), &expected)?;
        tx.commit().map_err(|_| BootstrapError::Storage)?;
        Ok(Some(PreparedWelcome { conversation_id, bootstrap_id, group_id,
            membership_revision, roster: expected, recipients: targets, wire }))
    }

    /// Verify the exact sender, *all* devices, group/epoch, own single-use KeyPackage and wire
    /// BEFORE ACKing on the server. A successful return is backed by a committed, reopened
    /// SQLCipher/OpenMLS group; a different replay must never return AlreadyStored.
    #[allow(clippy::too_many_arguments)]
    pub fn accept_initial(
        &self, conversation_id: [u8; 16], bootstrap_id: [u8; 16], group_id: [u8; 32],
        membership_revision: u32, sender: &Member, expected: &[Member],
        recipients: &[PackageTarget], own_package_ref: [u8; 32], wire: &[u8],
    ) -> Result<JoinOutcome, BootstrapError> {
        validate_ids(conversation_id, bootstrap_id, membership_revision)?;
        if group_id == [0; 32] || own_package_ref == [0; 32] ||
            wire.len() < 32 || wire.len() > MAX_WELCOME
        {
            return Err(BootstrapError::InvalidInput);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_roster(expected)?;
        let own = self.own_member(expected)?;
        self.signer()?;
        if sender == own || !expected.contains(sender) { return Err(BootstrapError::WrongSigner); }
        validate_targets(expected, sender, recipients)?;
        if !recipients.iter().any(|item| item.member == *own && item.package_ref == own_package_ref) {
            return Err(BootstrapError::PackageRefMismatch);
        }
        verify_welcome_refs(wire, recipients)?;
        let encoded = encode_targets(recipients)?;
        let saved = self.connection().query_row(
            "select bootstrap_id,group_id,membership_revision,own_package_ref,
                    sender_credential,roster,recipients,wire
             from mls_initial_welcome_inbox where conversation_id=?1",
            params![conversation_id.as_slice()],
            |row| Ok((row.get::<_, Vec<u8>>(0)?, row.get::<_, Vec<u8>>(1)?,
                row.get::<_, i64>(2)?, row.get::<_, Vec<u8>>(3)?,
                row.get::<_, Vec<u8>>(4)?, row.get::<_, Vec<u8>>(5)?,
                row.get::<_, Vec<u8>>(6)?, row.get::<_, Vec<u8>>(7)?)),
        ).optional()?;
        if let Some((prior_bootstrap, prior_group, prior_revision, prior_ref,
            prior_sender, prior_roster, prior_recipients, prior_wire)) = saved
        {
            if prior_bootstrap.as_slice() != bootstrap_id.as_slice() ||
                prior_group.as_slice() != group_id.as_slice() ||
                prior_revision != i64::from(membership_revision) ||
                prior_ref.as_slice() != own_package_ref.as_slice() ||
                prior_sender != sender.credential() || prior_roster != roster ||
                prior_recipients != encoded || prior_wire != wire
            {
                return Err(BootstrapError::Conflict);
            }
            self.check_binding(conversation_id, group_id)?;
            self.check_accepted_ref(own_package_ref, conversation_id)?;
            // An initial Welcome ACK can time out AFTER native join. An ordered, signed
            // self-update may then advance this very group before the next foreground retry.
            // Reopen its verified current epoch ledger, but permit retry only while the ENTIRE
            // original roster is still unchanged and the stored Welcome is byte-for-byte exact.
            // A later membership change or a relay-substituted Welcome cannot reuse this proof.
            let snapshot = self.current_epoch_snapshot(conversation_id, group_id)
                .map_err(|_| BootstrapError::WrongWelcome)?;
            if snapshot.revision != membership_revision || snapshot.encoded != roster {
                return Err(BootstrapError::WrongWelcome);
            }
            let group = self.open_current_group(group_id, &snapshot)
                .map_err(|_| BootstrapError::WrongWelcome)?;
            if group.epoch().as_u64() < 1 ||
                !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
            {
                return Err(BootstrapError::WrongWelcome);
            }
            self.check_members(group.members(), expected)?;
            tx.commit().map_err(|_| BootstrapError::Storage)?;
            return Ok(JoinOutcome::AlreadyStored);
        }
        if MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.is_some() {
            return Err(BootstrapError::Conflict);
        }
        // A matching public ref in the server's JSON is not proof that this installation owns
        // the private KeyPackage. Verify it against our owner-bound, locally persisted package.
        let own_wire: Option<Vec<u8>> = self.connection().query_row(
            "select wire from package_outbox where package_ref=?1",
            params![own_package_ref.as_slice()], |row| row.get(0),
        ).optional()?;
        let own_wire = own_wire.ok_or(BootstrapError::InvalidKeyPackage)?;
        let local = KeyPackageIn::tls_deserialize_exact(&own_wire)
            .map_err(|_| BootstrapError::InvalidKeyPackage)?
            .validate(self.crypto(), ProtocolVersion::Mls10)
            .map_err(|_| BootstrapError::InvalidKeyPackage)?;
        if local.ciphersuite() != SUITE ||
            local.hash_ref(self.crypto()).map_err(|_| BootstrapError::Protocol)?
                .as_slice() != own_package_ref.as_slice() ||
            local.leaf_node().credential().serialized_content() != own.credential().as_slice() ||
            local.leaf_node().signature_key().as_slice() != own.signature_key.as_slice()
        {
            return Err(BootstrapError::PackageRefMismatch);
        }
        if self.connection().query_row(
            "select 1 from mls_accepted_refs where package_ref=?1",
            params![own_package_ref.as_slice()], |row| row.get::<_, i64>(0),
        ).optional()?.is_some() {
            return Err(BootstrapError::Conflict);
        }
        let welcome = parse_welcome(wire)?;
        if welcome.ciphersuite() != SUITE { return Err(BootstrapError::WrongWelcome); }
        let join_config = MlsGroupJoinConfig::builder()
            .use_ratchet_tree_extension(true).build();
        // OpenMLS consumes the local private KeyPackage during staging. A bad pinned signer,
        // wrong group or incomplete roster rolls back that consumption on this SAME connection.
        let staged = StagedWelcome::new_from_welcome(self, &join_config, welcome, None)
            .map_err(|_| BootstrapError::WrongWelcome)?;
        if staged.group_context().group_id().as_slice() != group_id.as_slice() ||
            staged.group_context().epoch().as_u64() != 1 ||
            !leaf_matches(staged.welcome_sender().map_err(|_| BootstrapError::WrongWelcome)?, sender) ||
            !staged.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        {
            return Err(BootstrapError::WrongWelcome);
        }
        self.check_members(staged.members(), expected)?;
        let group = staged.into_group(self).map_err(|_| BootstrapError::WrongWelcome)?;
        if !group.is_active() || group.epoch().as_u64() != 1 ||
            !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own))
        {
            return Err(BootstrapError::WrongWelcome);
        }
        self.connection().execute(
            "insert into mls_group_binding(conversation_id,group_id) values(?1,?2)",
            params![conversation_id.as_slice(), group_id.as_slice()],
        ).map_err(|_| BootstrapError::Conflict)?;
        self.connection().execute(
            "insert into mls_accepted_refs(package_ref,conversation_id) values(?1,?2)",
            params![own_package_ref.as_slice(), conversation_id.as_slice()],
        ).map_err(|_| BootstrapError::Conflict)?;
        self.connection().execute(
            "insert into mls_initial_welcome_inbox(
                conversation_id,bootstrap_id,group_id,membership_revision,own_package_ref,
                sender_credential,roster,recipients,wire
             ) values(?1,?2,?3,?4,?5,?6,?7,?8,?9)",
            params![conversation_id.as_slice(), bootstrap_id.as_slice(), group_id.as_slice(),
                i64::from(membership_revision), own_package_ref.as_slice(), sender.credential(),
                &roster, &encoded, wire],
        )?;
        tx.commit().map_err(|_| BootstrapError::Storage)?;
        // ACK only after a re-open proves the group survived commit. An uncertain outcome is
        // retried against the exact locally stored inbox without creating a second group.
        let reloaded = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Storage)?;
        self.check_members(reloaded.members(), expected)?;
        if !reloaded.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own)) {
            return Err(BootstrapError::WrongWelcome);
        }
        Ok(JoinOutcome::Applied)
    }

    pub(crate) fn signer(&self) -> Result<SignatureKeyPair, BootstrapError> {
        let signer = SignatureKeyPair::read(
            self.storage(), &self.signature_key(), SUITE.signature_algorithm(),
        ).ok_or(BootstrapError::WrongSigner)?;
        if signer.to_public_vec().as_slice() != self.signature_key().as_slice() {
            return Err(BootstrapError::WrongSigner);
        }
        Ok(signer)
    }

    pub(crate) fn own_member<'a>(&self, members: &'a [Member]) -> Result<&'a Member, BootstrapError> {
        let matched = members.iter().filter(|member| member.user_id == self.owner() &&
            member.device_id == self.device_id() && member.signature_key == self.signature_key());
        let own = matched.clone().next().ok_or(BootstrapError::WrongSigner)?;
        if matched.count() != 1 { return Err(BootstrapError::WrongSigner); }
        Ok(own)
    }

    /// A server may omit an installation and return all other pins unchanged. Compare the
    /// complete set AND each owner's revision with the locally persisted roster in SQLCipher.
    pub(crate) fn check_roster(&self, expected: &[Member]) -> Result<Vec<u8>, BootstrapError> {
        // The initial Welcome still needs another installation (validate_targets). A verified
        // successor after a two-person group exit can legitimately have only one MLS leaf.
        if !(1..=MAX_MEMBERS).contains(&expected.len()) { return Err(BootstrapError::IncompleteRoster); }
        let mut members = expected.to_vec();
        members.sort_by_key(Member::credential);
        let mut account_counts = BTreeMap::<[u8; 16], (i64, usize)>::new();
        let mut keys = BTreeSet::new();
        let mut identities = BTreeSet::new();
        for member in &members {
            if member.user_id == [0; 16] || !valid_device_id(&member.device_id) ||
                member.signature_key == [0; 32] || member.directory_revision <= 0 ||
                !identities.insert((member.user_id, member.device_id.as_str())) ||
                !keys.insert(member.signature_key)
            {
                return Err(BootstrapError::IncompleteRoster);
            }
            let saved: Option<(i64, Vec<u8>)> = self.connection().query_row(
                "select r.revision,d.signature_key from observed_directory_revision r
                 join observed_device_identity d on d.user_id=r.user_id
                 where d.user_id=?1 and d.device_id=?2 and d.assurance=0",
                params![member.user_id.as_slice(), &member.device_id],
                |row| Ok((row.get(0)?, row.get(1)?)),
            ).optional()?;
            if saved.as_ref().is_none_or(|(revision, key)|
                *revision != member.directory_revision || key.as_slice() != member.signature_key.as_slice()
            ) {
                return Err(BootstrapError::MissingPin);
            }
            let account = account_counts.entry(member.user_id)
                .or_insert((member.directory_revision, 0));
            if account.0 != member.directory_revision { return Err(BootstrapError::IncompleteRoster); }
            account.1 += 1;
        }
        for (user_id, (_, count)) in account_counts {
            let saved: i64 = self.connection().query_row(
                "select count(*) from observed_device_identity where user_id=?1 and assurance=0",
                params![user_id.as_slice()], |row| row.get(0),
            )?;
            if saved != count as i64 { return Err(BootstrapError::IncompleteRoster); }
        }
        let encoded = serde_json::to_vec(&members).map_err(|_| BootstrapError::Storage)?;
        if encoded.len() > MAX_WELCOME { return Err(BootstrapError::InvalidInput); }
        Ok(encoded)
    }

    pub(crate) fn check_members(&self, actual: impl Iterator<Item = OpenMlsMember>, expected: &[Member])
        -> Result<(), BootstrapError> {
        Self::check_members_unpinned(actual, expected)?;
        self.check_roster(expected)?;
        Ok(())
    }

    /// Compare the signed MLS tree to the *whole* claimed roster before first-observed pins are
    /// written for a new installation. Calling this alone NEVER authorizes a send or an ACK.
    pub(crate) fn check_members_unpinned(actual: impl Iterator<Item = OpenMlsMember>, expected: &[Member])
        -> Result<(), BootstrapError> {
        let mut opened = actual.map(|member| {
            if member.credential.credential_type() != CredentialType::Basic {
                return Err(BootstrapError::IncompleteRoster);
            }
            let credential = member.credential.serialized_content();
            let pin = expected.iter().find(|pin| pin.credential().as_slice() == credential)
                .ok_or(BootstrapError::IncompleteRoster)?;
            let key: [u8; 32] = member.signature_key.try_into()
                .map_err(|_| BootstrapError::IncompleteRoster)?;
            if key != pin.signature_key { return Err(BootstrapError::MissingPin); }
            Ok(pin.clone())
        }).collect::<Result<Vec<_>, _>>()?;
        let mut canonical = expected.to_vec();
        opened.sort_by_key(Member::credential);
        canonical.sort_by_key(Member::credential);
        if opened != canonical { return Err(BootstrapError::IncompleteRoster); }
        Ok(())
    }

    pub(crate) fn check_binding(&self, conversation_id: [u8; 16], group_id: [u8; 32])
        -> Result<(), BootstrapError> {
        let bound: Option<Vec<u8>> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![conversation_id.as_slice()], |row| row.get(0),
        ).optional()?;
        if bound.as_deref() != Some(group_id.as_slice()) { return Err(BootstrapError::Conflict); }
        Ok(())
    }

    fn check_accepted_ref(&self, reference: [u8; 32], conversation_id: [u8; 16])
        -> Result<(), BootstrapError> {
        self.check_ref("mls_accepted_refs", reference, conversation_id)
    }

    pub(crate) fn check_claimed_ref(&self, reference: [u8; 32], conversation_id: [u8; 16])
        -> Result<(), BootstrapError> {
        self.check_ref("mls_claimed_refs", reference, conversation_id)
    }

    fn check_ref(&self, table: &str, reference: [u8; 32], conversation_id: [u8; 16])
        -> Result<(), BootstrapError> {
        // Only these two constant strings can reach the SQL statement.
        let sql = match table {
            "mls_claimed_refs" => "select conversation_id from mls_claimed_refs where package_ref=?1",
            "mls_accepted_refs" => "select conversation_id from mls_accepted_refs where package_ref=?1",
            _ => return Err(BootstrapError::Storage),
        };
        let bound: Option<Vec<u8>> = self.connection().query_row(
            sql, params![reference.as_slice()], |row| row.get(0),
        ).optional()?;
        if bound.as_deref() != Some(conversation_id.as_slice()) { return Err(BootstrapError::Conflict); }
        Ok(())
    }
}

pub(crate) fn leaf_matches(leaf: &LeafNode, expected: &Member) -> bool {
    leaf.credential().credential_type() == CredentialType::Basic &&
        leaf.credential().serialized_content() == expected.credential().as_slice() &&
        leaf.signature_key().as_slice() == expected.signature_key.as_slice()
}

fn validate_ids(conversation: [u8; 16], bootstrap: [u8; 16], revision: u32)
    -> Result<(), BootstrapError> {
    if conversation == [0; 16] || bootstrap == [0; 16] || revision == 0 ||
        revision > i32::MAX as u32
    {
        return Err(BootstrapError::InvalidInput);
    }
    Ok(())
}

fn validate_targets(expected: &[Member], sender: &Member, targets: &[PackageTarget])
    -> Result<(), BootstrapError> {
    if targets.len() != expected.len().saturating_sub(1) || targets.is_empty() {
        return Err(BootstrapError::IncompleteRoster);
    }
    let mut seen = BTreeSet::new();
    let mut references = BTreeSet::new();
    for target in targets {
        if &target.member == sender || !expected.contains(&target.member) ||
            target.package_ref == [0; 32] ||
            !seen.insert(target.member.credential()) || !references.insert(target.package_ref)
        {
            return Err(BootstrapError::IncompleteRoster);
        }
    }
    Ok(())
}

pub(crate) fn parse_welcome(wire: &[u8]) -> Result<Welcome, BootstrapError> {
    match MlsMessageIn::tls_deserialize_exact(wire)
        .map_err(|_| BootstrapError::WrongWelcome)?.extract() {
        MlsMessageBodyIn::Welcome(welcome) => Ok(welcome),
        _ => Err(BootstrapError::WrongWelcome),
    }
}

fn verify_welcome_refs(wire: &[u8], targets: &[PackageTarget]) -> Result<(), BootstrapError> {
    let welcome = parse_welcome(wire)?;
    if welcome.ciphersuite() != SUITE || welcome.secrets().len() != targets.len() {
        return Err(BootstrapError::WrongWelcome);
    }
    let actual: BTreeSet<_> = welcome.secrets().iter()
        .map(|secret| secret.new_member().as_slice().to_vec()).collect();
    let expected: BTreeSet<_> = targets.iter().map(|target| target.package_ref.to_vec()).collect();
    if actual.len() != targets.len() || actual != expected {
        return Err(BootstrapError::PackageRefMismatch);
    }
    Ok(())
}

fn encode_targets(targets: &[PackageTarget]) -> Result<Vec<u8>, BootstrapError> {
    let mut ordered = targets.to_vec();
    ordered.sort_by_key(|target| target.member.credential());
    let bytes = serde_json::to_vec(&ordered).map_err(|_| BootstrapError::Storage)?;
    if bytes.len() > MAX_WELCOME { return Err(BootstrapError::InvalidInput); }
    Ok(bytes)
}

fn decode_targets(bytes: &[u8]) -> Result<Vec<PackageTarget>, BootstrapError> {
    let targets: Vec<PackageTarget> = serde_json::from_slice(bytes)
        .map_err(|_| BootstrapError::Storage)?;
    if targets.len() > MAX_MEMBERS || encode_targets(&targets)? != bytes {
        return Err(BootstrapError::Storage);
    }
    Ok(targets)
}

#[cfg(test)]
#[path = "initial_tests.rs"]
mod tests;
