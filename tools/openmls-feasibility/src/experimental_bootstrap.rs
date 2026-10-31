//! Real OpenMLS initial-group operations, still isolated from the shipping application.
//!
//! This code uses the existing experimental SQLite provider. Only the opt-in SQLCipher build
//! encrypts its MLS secrets; no application target links it, no OS key lifecycle is provided, and
//! no server directory is treated as an authenticated pin. It does NOT activate MLS on the server.
//! A host must already have authenticated every installation key independently and must supply a
//! complete roster. Changes after epoch 1 require a separate Commit transport, not a new Welcome.

use std::collections::BTreeSet;

use openmls::prelude::{tls_codec::Deserialize, *};
use openmls_basic_credential::SignatureKeyPair;
use rusqlite::{params, OptionalExtension};

use crate::experimental_sender::{ExperimentalDevice, SendTransaction};

const SUITE: Ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
const MAX_MEMBERS: usize = 256;
const MAX_WIRE: usize = 262_144;

/// Independently pinned MLS Basic credential and Ed25519 public key, not a trust-on-first-use
/// record copied from an untrusted server roster. The experiment's pins table is fixture-only.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct TrustedMember {
    pub credential: Vec<u8>,
    pub signature_key: Vec<u8>,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct PackageTarget {
    pub member: TrustedMember,
    pub package_ref: [u8; 32],
}

/// Bytes consumed by the SQL claim RPC, validated again with OpenMLS before a group is created.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct ClaimedPackage {
    pub target: PackageTarget,
    pub key_package_wire: Vec<u8>,
}

/// Exact durable, ciphertext-only native Welcome outbox record. The server publication is not
/// an application-message authorization, even after recipients have acknowledged receipt.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct PreparedWelcome {
    pub conversation_id: [u8; 16],
    pub bootstrap_id: [u8; 16],
    pub group_id: [u8; 32],
    pub membership_revision: u32,
    pub recipients: Vec<PackageTarget>,
    pub wire: Vec<u8>,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum JoinOutcome {
    Applied,
    AlreadyStored,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum BootstrapError {
    InvalidInput,
    MissingPin,
    InvalidKeyPackage,
    PackageRefMismatch,
    IncompleteRoster,
    WrongSigner,
    WrongWelcome,
    Conflict,
    Storage,
    Protocol,
}

impl From<rusqlite::Error> for BootstrapError {
    fn from(_: rusqlite::Error) -> Self {
        Self::Storage
    }
}

impl ExperimentalDevice {
    /// Validate every claimed KeyPackage, create a single group, add ALL other installations
    /// in one Commit, and persist the merged epoch-1 ratchet, conversation binding and EXACT
    /// Welcome in the same SQLite transaction. On failure, no wire escapes and MLS rolls back.
    /// This method does not publish or enable the group and is not a shipping app implementation.
    #[allow(clippy::too_many_arguments)]
    pub fn prepare_initial_welcome(
        &self,
        signer: &SignatureKeyPair,
        own: &TrustedMember,
        conversation_id: [u8; 16],
        bootstrap_id: [u8; 16],
        group_id: [u8; 32],
        membership_revision: u32,
        expected: &[TrustedMember],
        claimed: &[ClaimedPackage],
    ) -> Result<PreparedWelcome, BootstrapError> {
        validate_ids(conversation_id, bootstrap_id, group_id, membership_revision)?;
        let transaction = SendTransaction::begin(&self.connection).map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_pins(expected)?;
        if !expected.contains(own) || own.signature_key != signer.to_public_vec() {
            return Err(BootstrapError::WrongSigner);
        }
        if SignatureKeyPair::read(self.storage(), &own.signature_key, SUITE.signature_algorithm())
            .is_none()
        {
            return Err(BootstrapError::WrongSigner);
        }
        let targets: Vec<PackageTarget> = claimed.iter().map(|entry| entry.target.clone()).collect();
        validate_targets(expected, own, &targets)?;
        let id = GroupId::from_slice(&group_id);
        if MlsGroup::load(self.storage(), &id).map_err(|_| BootstrapError::Storage)?.is_some() {
            return Err(BootstrapError::Conflict);
        }

        let mut packages = Vec::with_capacity(claimed.len());
        for entry in claimed {
            if entry.key_package_wire.is_empty() || entry.key_package_wire.len() > MAX_WIRE {
                return Err(BootstrapError::InvalidKeyPackage);
            }
            let input = KeyPackageIn::tls_deserialize_exact(&entry.key_package_wire)
                .map_err(|_| BootstrapError::InvalidKeyPackage)?;
            let verified = input.validate(self.crypto(), ProtocolVersion::Mls10)
                .map_err(|_| BootstrapError::InvalidKeyPackage)?;
            if verified.ciphersuite() != SUITE ||
                verified.leaf_node().credential().credential_type() != CredentialType::Basic ||
                verified.leaf_node().credential().serialized_content() != entry.target.member.credential.as_slice() ||
                verified.leaf_node().signature_key().as_slice() != entry.target.member.signature_key.as_slice() ||
                verified.hash_ref(self.crypto()).map_err(|_| BootstrapError::Protocol)?
                    .as_slice() != entry.target.package_ref.as_slice()
            {
                return Err(BootstrapError::PackageRefMismatch);
            }
            packages.push(verified);
        }

        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(SUITE).use_ratchet_tree_extension(true).build();
        let credential = CredentialWithKey {
            credential: BasicCredential::new(own.credential.clone()).into(),
            signature_key: signer.to_public_vec().into(),
        };
        let mut group = MlsGroup::new_with_group_id(self, signer, &config, id, credential)
            .map_err(|_| BootstrapError::Protocol)?;
        let (_commit, welcome, _) = group.add_members(self, signer, &packages)
            .map_err(|_| BootstrapError::Protocol)?;
        let wire = welcome.to_bytes().map_err(|_| BootstrapError::Protocol)?;
        if wire.len() > MAX_WIRE {
            return Err(BootstrapError::InvalidInput);
        }
        verify_welcome_refs(&wire, &targets)?;
        group.merge_pending_commit(self).map_err(|_| BootstrapError::Protocol)?;
        if !group.is_active() || group.epoch().as_u64() != 1 {
            return Err(BootstrapError::Protocol);
        }
        self.check_members(group.members(), expected)?;
        if !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own)) {
            return Err(BootstrapError::WrongSigner);
        }
        let recipients = encode_targets(&targets)?;
        for target in &targets {
            self.connection.execute(
                "insert into experimental_claimed_refs(package_ref,conversation_id) values (?1,?2)",
                params![target.package_ref.as_slice(), conversation_id.as_slice()],
            ).map_err(|_| BootstrapError::Conflict)?;
        }
        self.connection.execute(
            "insert into experimental_group_bindings(conversation_id,group_id) values (?1,?2)",
            params![conversation_id.as_slice(), group_id.as_slice()],
        )?;
        self.connection.execute(
            "insert into experimental_welcome_outbox(
                 conversation_id,bootstrap_id,group_id,membership_revision,
                 sender_credential,roster,recipients,wire
             ) values (?1,?2,?3,?4,?5,?6,?7,?8)",
            params![conversation_id.as_slice(), bootstrap_id.as_slice(), group_id.as_slice(),
                i64::from(membership_revision), &own.credential, &roster, &recipients, &wire],
        )?;
        transaction.commit().map_err(|_| BootstrapError::Storage)?;
        Ok(PreparedWelcome { conversation_id, bootstrap_id, group_id, membership_revision,
            recipients: targets, wire })
    }

    /// Re-open ONLY a previously committed Welcome, rechecking its binding, epoch and pins.
    /// A missing/corrupt record or a changed roster never causes a new KeyPackage claim.
    pub fn load_prepared_initial_welcome(
        &self, conversation_id: [u8; 16], expected: &[TrustedMember],
    ) -> Result<Option<PreparedWelcome>, BootstrapError> {
        let transaction = SendTransaction::begin(&self.connection).map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_pins(expected)?;
        let saved = self.connection.query_row(
            "select bootstrap_id,group_id,membership_revision,sender_credential,roster,recipients,wire
             from experimental_welcome_outbox where conversation_id=?1",
            params![conversation_id.as_slice()],
            |row| Ok((row.get::<_, Vec<u8>>(0)?, row.get::<_, Vec<u8>>(1)?,
                row.get::<_, i64>(2)?, row.get::<_, Vec<u8>>(3)?,
                row.get::<_, Vec<u8>>(4)?, row.get::<_, Vec<u8>>(5)?,
                row.get::<_, Vec<u8>>(6)?)),
        ).optional()?;
        let Some((bootstrap, group, revision, sender, saved_roster, encoded, wire)) = saved else {
            transaction.commit().map_err(|_| BootstrapError::Storage)?;
            return Ok(None);
        };
        let bootstrap_id: [u8; 16] = bootstrap.try_into().map_err(|_| BootstrapError::Storage)?;
        let group_id: [u8; 32] = group.try_into().map_err(|_| BootstrapError::Storage)?;
        let membership_revision: u32 = revision.try_into().map_err(|_| BootstrapError::Storage)?;
        validate_ids(conversation_id, bootstrap_id, group_id, membership_revision)?;
        if saved_roster != roster {
            return Err(BootstrapError::IncompleteRoster);
        }
        let targets = decode_targets(&encoded, expected)?;
        let sender = expected.iter().find(|member| member.credential == sender)
            .ok_or(BootstrapError::WrongSigner)?;
        if SignatureKeyPair::read(self.storage(), &sender.signature_key, SUITE.signature_algorithm())
            .is_none()
        {
            return Err(BootstrapError::WrongSigner);
        }
        validate_targets(expected, sender, &targets)?;
        verify_welcome_refs(&wire, &targets)?;
        self.check_binding(&conversation_id, &group_id)
            .map_err(|_| BootstrapError::Conflict)?;
        let group = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Conflict)?;
        if !group.is_active() || group.epoch().as_u64() != 1 {
            return Err(BootstrapError::Conflict);
        }
        self.check_members(group.members(), expected)?;
        if !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, sender)) {
            return Err(BootstrapError::WrongSigner);
        }
        transaction.commit().map_err(|_| BootstrapError::Storage)?;
        Ok(Some(PreparedWelcome { conversation_id, bootstrap_id, group_id,
            membership_revision, recipients: targets, wire }))
    }

    /// Validate a real, signed MLS Welcome before an installation acknowledges it. It MUST
    /// decrypt with a locally retained, single-use KeyPackage, match exactly the intended MLS
    /// group/epoch/sender/ALL devices and commit the group+binding+receipt atomically. An exact
    /// replay after a crash reopens the saved group; a divergent wire is never accepted.
    #[allow(clippy::too_many_arguments)]
    pub fn accept_initial_welcome(
        &self,
        conversation_id: [u8; 16],
        bootstrap_id: [u8; 16],
        group_id: [u8; 32],
        membership_revision: u32,
        own: &TrustedMember,
        own_package_ref: [u8; 32],
        sender: &TrustedMember,
        expected: &[TrustedMember],
        recipients: &[PackageTarget],
        wire: &[u8],
    ) -> Result<JoinOutcome, BootstrapError> {
        validate_ids(conversation_id, bootstrap_id, group_id, membership_revision)?;
        if own == sender || wire.len() < 32 || wire.len() > MAX_WIRE ||
            own_package_ref == [0; 32] || !expected.contains(own) || !expected.contains(sender)
        {
            return Err(BootstrapError::InvalidInput);
        }
        let transaction = SendTransaction::begin(&self.connection).map_err(|_| BootstrapError::Storage)?;
        let roster = self.check_pins(expected)?;
        if SignatureKeyPair::read(self.storage(), &own.signature_key, SUITE.signature_algorithm())
            .is_none()
        {
            return Err(BootstrapError::WrongSigner);
        }
        validate_targets(expected, sender, recipients)?;
        if !recipients.iter().any(|target| target.member == *own && target.package_ref == own_package_ref) {
            return Err(BootstrapError::PackageRefMismatch);
        }
        verify_welcome_refs(wire, recipients)?;
        let encoded = encode_targets(recipients)?;
        let saved = self.connection.query_row(
            "select bootstrap_id,group_id,membership_revision,own_package_ref,
                    sender_credential,roster,recipients,wire
             from experimental_welcome_inbox where conversation_id=?1",
            params![conversation_id.as_slice()],
            |row| Ok((row.get::<_, Vec<u8>>(0)?, row.get::<_, Vec<u8>>(1)?,
                row.get::<_, i64>(2)?, row.get::<_, Vec<u8>>(3)?,
                row.get::<_, Vec<u8>>(4)?, row.get::<_, Vec<u8>>(5)?,
                row.get::<_, Vec<u8>>(6)?, row.get::<_, Vec<u8>>(7)?)),
        ).optional()?;
        if let Some((prior_bootstrap, prior_group, revision, prior_ref,
            prior_sender, prior_roster, prior_recipients, prior_wire)) = saved
        {
            if prior_bootstrap.as_slice() != bootstrap_id.as_slice() ||
                prior_group.as_slice() != group_id.as_slice() ||
                revision != i64::from(membership_revision) ||
                prior_ref.as_slice() != own_package_ref.as_slice() ||
                prior_sender != sender.credential || prior_roster != roster ||
                prior_recipients != encoded || prior_wire != wire
            {
                return Err(BootstrapError::Conflict);
            }
            self.check_binding(&conversation_id, &group_id)
                .map_err(|_| BootstrapError::Conflict)?;
            let group = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
                .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Conflict)?;
            if !group.is_active() || group.epoch().as_u64() != 1 {
                return Err(BootstrapError::Conflict);
            }
            self.check_members(group.members(), expected)?;
            if !group.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own)) {
                return Err(BootstrapError::WrongWelcome);
            }
            transaction.commit().map_err(|_| BootstrapError::Storage)?;
            return Ok(JoinOutcome::AlreadyStored);
        }
        if MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.is_some()
        {
            return Err(BootstrapError::Conflict);
        }
        let welcome = parse_welcome(wire)?;
        if welcome.ciphersuite() != SUITE {
            return Err(BootstrapError::WrongWelcome);
        }
        let join_config = MlsGroupJoinConfig::builder()
            .use_ratchet_tree_extension(true).build();
        // OpenMLS consumes the matching local KeyPackage when staging. A failure, including an
        // invalid pinned sender or membership, rolls back that consumption in this transaction.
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
        self.connection.execute(
            "insert into experimental_group_bindings(conversation_id,group_id) values (?1,?2)",
            params![conversation_id.as_slice(), group_id.as_slice()],
        )?;
        self.connection.execute(
            "insert into experimental_welcome_inbox(
                 conversation_id,bootstrap_id,group_id,membership_revision,own_package_ref,
                 sender_credential,roster,recipients,wire
             ) values (?1,?2,?3,?4,?5,?6,?7,?8,?9)",
            params![conversation_id.as_slice(), bootstrap_id.as_slice(), group_id.as_slice(),
                i64::from(membership_revision), own_package_ref.as_slice(), &sender.credential,
                &roster, &encoded, wire],
        )?;
        transaction.commit().map_err(|_| BootstrapError::Storage)?;
        let reloaded = MlsGroup::load(self.storage(), &GroupId::from_slice(&group_id))
            .map_err(|_| BootstrapError::Storage)?.ok_or(BootstrapError::Storage)?;
        self.check_members(reloaded.members(), expected)?;
        if !reloaded.own_leaf_node().is_some_and(|leaf| leaf_matches(leaf, own)) {
            return Err(BootstrapError::WrongWelcome);
        }
        Ok(JoinOutcome::Applied)
    }

    fn check_pins(&self, expected: &[TrustedMember]) -> Result<Vec<u8>, BootstrapError> {
        if !(2..=MAX_MEMBERS).contains(&expected.len()) {
            return Err(BootstrapError::IncompleteRoster);
        }
        let mut members: Vec<_> = expected.iter().collect();
        members.sort_by(|a, b| a.credential.cmp(&b.credential));
        let mut keys = BTreeSet::new();
        let mut roster = Vec::new();
        roster.extend_from_slice(&(members.len() as u16).to_be_bytes());
        for (index, member) in members.iter().enumerate() {
            if member.credential.is_empty() || member.credential.len() > 256 ||
                member.signature_key.len() != 32 ||
                index > 0 && members[index - 1].credential == member.credential ||
                !keys.insert(&member.signature_key)
            {
                return Err(BootstrapError::IncompleteRoster);
            }
            let pinned: Option<Vec<u8>> = self.connection.query_row(
                "select signature_key from experimental_device_pins where credential=?1",
                params![&member.credential], |row| row.get(0),
            ).optional()?;
            if pinned.as_deref() != Some(member.signature_key.as_slice()) {
                return Err(BootstrapError::MissingPin);
            }
            roster.extend_from_slice(&(member.credential.len() as u16).to_be_bytes());
            roster.extend_from_slice(&member.credential);
            roster.extend_from_slice(&(member.signature_key.len() as u16).to_be_bytes());
            roster.extend_from_slice(&member.signature_key);
        }
        Ok(roster)
    }

    fn check_members(
        &self, actual: impl Iterator<Item = Member>, expected: &[TrustedMember],
    ) -> Result<(), BootstrapError> {
        let mut observed: Vec<_> = actual.map(|member| {
            if member.credential.credential_type() != CredentialType::Basic {
                return Err(BootstrapError::IncompleteRoster);
            }
            Ok(TrustedMember {
                credential: member.credential.serialized_content().to_vec(),
                signature_key: member.signature_key,
            })
        }).collect::<Result<_, _>>()?;
        let mut expected_sorted = expected.to_vec();
        observed.sort_by(|a, b| a.credential.cmp(&b.credential));
        expected_sorted.sort_by(|a, b| a.credential.cmp(&b.credential));
        if observed != expected_sorted {
            return Err(BootstrapError::IncompleteRoster);
        }
        // Re-evaluate external pins in the same transaction as MLS state.
        self.check_pins(expected)?;
        Ok(())
    }
}

fn leaf_matches(leaf: &LeafNode, member: &TrustedMember) -> bool {
    leaf.credential().credential_type() == CredentialType::Basic &&
        leaf.credential().serialized_content() == member.credential.as_slice() &&
        leaf.signature_key().as_slice() == member.signature_key.as_slice()
}

fn validate_ids(
    conversation_id: [u8; 16], bootstrap_id: [u8; 16], group_id: [u8; 32],
    revision: u32,
) -> Result<(), BootstrapError> {
    if conversation_id == [0; 16] || bootstrap_id == [0; 16] || group_id == [0; 32] || revision == 0 {
        return Err(BootstrapError::InvalidInput);
    }
    Ok(())
}

fn validate_targets(
    expected: &[TrustedMember], sender: &TrustedMember, targets: &[PackageTarget],
) -> Result<(), BootstrapError> {
    if targets.len() != expected.len().saturating_sub(1) || targets.is_empty() {
        return Err(BootstrapError::IncompleteRoster);
    }
    let mut seen = BTreeSet::new();
    let mut refs = BTreeSet::new();
    for target in targets {
        if target.member == *sender || !expected.contains(&target.member) ||
            target.package_ref == [0; 32] ||
            !seen.insert(&target.member.credential) || !refs.insert(target.package_ref)
        {
            return Err(BootstrapError::IncompleteRoster);
        }
    }
    Ok(())
}

fn parse_welcome(wire: &[u8]) -> Result<Welcome, BootstrapError> {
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
    let mut sorted: Vec<_> = targets.iter().collect();
    sorted.sort_by(|a, b| a.member.credential.cmp(&b.member.credential));
    let mut bytes = Vec::new();
    for target in sorted {
        let len: u16 = target.member.credential.len().try_into()
            .map_err(|_| BootstrapError::InvalidInput)?;
        bytes.extend_from_slice(&len.to_be_bytes());
        bytes.extend_from_slice(&target.member.credential);
        bytes.extend_from_slice(&target.package_ref);
    }
    Ok(bytes)
}

fn decode_targets(
    bytes: &[u8], expected: &[TrustedMember],
) -> Result<Vec<PackageTarget>, BootstrapError> {
    let mut offset = 0;
    let mut targets = Vec::new();
    while offset < bytes.len() {
        if bytes.len() - offset < 34 {
            return Err(BootstrapError::Storage);
        }
        let len = u16::from_be_bytes([bytes[offset], bytes[offset + 1]]) as usize;
        offset += 2;
        if len == 0 || len > 256 || bytes.len() - offset < len + 32 {
            return Err(BootstrapError::Storage);
        }
        let member = expected.iter().find(|member| member.credential == bytes[offset..offset + len])
            .ok_or(BootstrapError::IncompleteRoster)?.clone();
        offset += len;
        let package_ref = bytes[offset..offset + 32].try_into()
            .map_err(|_| BootstrapError::Storage)?;
        offset += 32;
        targets.push(PackageTarget { member, package_ref });
    }
    Ok(targets)
}

#[cfg(test)]
#[path = "experimental_bootstrap_tests.rs"]
mod tests;
