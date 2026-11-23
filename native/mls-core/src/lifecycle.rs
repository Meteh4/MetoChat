//! Owner/device-bound OpenMLS identity and group lifecycle.
//!
//! This module deliberately keeps the protocol state in the authenticated protected provider.
//! Public registration material and handshake messages cross the FFI boundary only as bounded,
//! length-framed bytes. Group membership mutations are staged until the Delivery Service returns
//! the exact accepted epoch and commit hash.

use crate::receive::{
    group_deletion_tombstone_key, group_is_deleted, NativeOpenMlsProvider, StagedMlsStorageBackend,
};
use crate::send::MlsNativeOutgoingError;
use crate::storage::{
    ForeignMlsStorageBackend, MlsStorageBackend, MlsStorageBackendBridge, MlsStorageProvider,
};
use openmls::prelude::{
    BasicCredential, Ciphersuite, ContentType, CredentialType, CredentialWithKey, GroupId,
    KeyPackage, KeyPackageIn, LeafNodeIndex, MlsGroup, MlsMessageBodyIn, MlsMessageIn,
    ProcessedMessageContent, ProtocolVersion, PublicMessageIn, RatchetTreeIn, Sender,
    StagedWelcome,
};
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer;
use openmls_traits::OpenMlsProvider as TraitsOpenMlsProvider;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeSet;
use std::sync::Arc;
use tls_codec::{Deserialize as _, Serialize as _};

const SUPPORTED_CIPHERSUITE: &str = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
pub(crate) const CIPHERSUITE: Ciphersuite =
    Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
const MAX_IDENTIFIER_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const MAX_WELCOME_BYTES: usize = 4 * 1024 * 1024;
const MAX_KEY_PACKAGE_BYTES: usize = 256 * 1024;
const MAX_MEMBER_PACKAGES: usize = 64;
const MAX_CHALLENGE_BYTES: usize = 512;
const MAX_OPERATION_ID_BYTES: usize = 256;

const DEVICE_IDENTITY_LABEL: &[u8] = b"MetoChatMlsDeviceIdentity";
pub(crate) const SELF_UPDATE_CADENCE_LABEL: &[u8] = b"MetoChatMlsSelfUpdateCadence";
const DEVICE_BINDING_LABEL: &[u8] = b"metochat.device-binding";
const DEVICE_IDENTITY_VERSION: [u8; 2] = [0, 1];
/// Wire kind of a staged `readd` fork-recovery Commit in `encode_group_result`.
pub(crate) const FORK_READD_KIND: u8 = 5;
/// Wire kind of a staged `reboot` fork-recovery Commit for the new GroupId.
pub(crate) const FORK_REBOOT_KIND: u8 = 6;

/// Protected non-secret identity metadata. The private signing key is stored by OpenMLS under
/// its public-key reference and never leaves the protected provider.
#[derive(Debug, Serialize, Deserialize)]
struct DeviceIdentityRecord {
    account_id: String,
    device_id: String,
    key_version: u32,
    ciphersuite: String,
    signing_key_public: Vec<u8>,
    signing_key_fingerprint: String,
    binding: Vec<u8>,
    binding_signature: Vec<u8>,
    key_package: Vec<u8>,
}

/// A group mutation that has been emitted to the DS but is not merged locally yet.
///
/// The `MlsGroup` contains OpenMLS's pending commit state while `storage` contains the staged
/// provider writes. Both are retained until the caller proves that this exact commit won the DS
/// ordering decision. Dropping this value discards the mutation without flushing provider state.
pub(crate) struct PendingGroupCommit {
    pub(crate) group: MlsGroup,
    pub(crate) storage: StagedMlsStorageBackend,
    pub(crate) group_id: Vec<u8>,
    pub(crate) epoch: u64,
    pub(crate) commit_hash: Vec<u8>,
}

impl Drop for PendingGroupCommit {
    fn drop(&mut self) {
        self.group_id.fill(0);
        self.commit_hash.fill(0);
    }
}

/// Result returned by the lifecycle helper before the processor assigns an operation id.
pub(crate) struct PreparedGroupLifecycle {
    pub(crate) kind: u8,
    pub(crate) epoch: u64,
    pub(crate) commit: Vec<u8>,
    pub(crate) commit_hash: Vec<u8>,
    pub(crate) welcomes: Vec<Vec<u8>>,
    /// Exact public KeyPackage encodings represented by this commit. The DS must claim only these
    /// packages; a mailbox row that was already present in the local tree is not consumed again.
    pub(crate) selected_key_packages: Vec<OwnedKeyPackageBytes>,
    /// Bounded public BasicCredential projection of the committed tree before any application
    /// message is encrypted. It contains no provider state or private key material.
    pub(crate) committed_leaf_set: Vec<u8>,
    pub(crate) pending: Option<PendingGroupCommit>,
}

/// Public KeyPackage bytes retained only until the framed lifecycle result is encoded.
///
/// The bytes are not private MLS state, but they still cross a sensitive native boundary and must
/// not remain in a dropped preparation result or panic path.
pub(crate) struct OwnedKeyPackageBytes(pub(crate) Vec<u8>);

impl Drop for OwnedKeyPackageBytes {
    fn drop(&mut self) {
        self.0.fill(0);
    }
}

/// Result format for `provision_device`: version followed by six u32-framed public fields:
/// signature public key, textual fingerprint, device binding, binding signature, possession proof,
/// and serialized public KeyPackage.
pub(crate) fn provision_device(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    key_version: u32,
    challenge: &str,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_identity_input(
            bound_device_id,
            account_id,
            device_id,
            key_version,
            challenge,
        )?;
        let host = ForeignMlsStorageBackend::new(backend);
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(host),
        };
        let record_key = identity_key(device_id);
        let existing = provider
            .storage()
            .backend()
            .read(DEVICE_IDENTITY_LABEL, &record_key)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .map(|bytes| {
                serde_json::from_slice::<DeviceIdentityRecord>(&bytes)
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)
            })
            .transpose()?;

        let (signing_key, mut record) = match existing {
            Some(record) => {
                validate_record(&record, account_id, device_id, key_version)?;
                let key = SignatureKeyPair::read(
                    provider.storage(),
                    &record.signing_key_public,
                    CIPHERSUITE.signature_algorithm(),
                )
                .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;
                (key, record)
            }
            None => {
                let key = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm())
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
                key.store(provider.storage())
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
                let public = key.to_public_vec();
                let fingerprint = fingerprint(&public);
                let binding = device_binding(account_id, device_id, key_version, &fingerprint);
                let binding_signature = key
                    .sign(&binding)
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
                (
                    key,
                    DeviceIdentityRecord {
                        account_id: account_id.to_owned(),
                        device_id: device_id.to_owned(),
                        key_version,
                        ciphersuite: SUPPORTED_CIPHERSUITE.to_owned(),
                        signing_key_public: public,
                        signing_key_fingerprint: fingerprint,
                        binding,
                        binding_signature,
                        key_package: Vec::new(),
                    },
                )
            }
        };

        let credential = CredentialWithKey {
            credential: BasicCredential::new(record.binding.clone()).into(),
            signature_key: signing_key.public().into(),
        };
        let key_package = KeyPackage::builder()
            .build(CIPHERSUITE, &provider, &signing_key, credential)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        record.key_package = key_package
            .key_package()
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;

        let proof_bytes = possession_proof_bytes(&record.binding, challenge)?;
        let proof_signature = signing_key
            .sign(&proof_bytes)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let encoded = encode_frames(&[
            record.signing_key_public.as_slice(),
            record.signing_key_fingerprint.as_bytes(),
            record.binding.as_slice(),
            record.binding_signature.as_slice(),
            proof_signature.as_slice(),
            record.key_package.as_slice(),
        ])?;
        let stored =
            serde_json::to_vec(&record).map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        provider
            .storage()
            .backend()
            .write(DEVICE_IDENTITY_LABEL, &record_key, stored)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        Ok(encoded)
    })
}

/// Prepares an owner-only group or a member-add commit. A member-add commit remains pending until
/// `commit_group_pending` receives the exact accepted DS epoch and SHA-256 commit hash.
pub(crate) fn prepare_group(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    member_key_packages: &[u8],
) -> Result<PreparedGroupLifecycle, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id)).map_err(
            |error| match error {
                crate::receive::MlsNativeReceiveError::ProviderUnavailable => {
                    MlsNativeOutgoingError::ProviderUnavailable
                }
                _ => MlsNativeOutgoingError::GroupDeleted,
            },
        )? {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }

        let direct_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend.clone())),
        };
        let identity = read_identity(&direct_provider, account_id, device_id)?;
        let signing_key = SignatureKeyPair::read(
            direct_provider.storage(),
            &identity.signing_key_public,
            CIPHERSUITE.signature_algorithm(),
        )
        .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;
        // Every group mutation, including the initial owner group that will emit an Add commit,
        // is evaluated against one staged provider view. Creating the group through the direct
        // provider first would leave an epoch-0 tree on the protected store even when DS acceptance
        // later rejected the pending membership commit.
        let staged = StagedMlsStorageBackend::new(host.clone());
        let staged_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let openmls_group_id = GroupId::from_slice(group_id);
        let (mut group, group_was_new) =
            match MlsGroup::load(staged_provider.storage(), &openmls_group_id) {
                Ok(Some(group)) => (group, false),
                Ok(None) => {
                    let credential = CredentialWithKey {
                        credential: BasicCredential::new(identity.binding.clone()).into(),
                        signature_key: signing_key.public().into(),
                    };
                    let group = MlsGroup::new_with_group_id(
                        &staged_provider,
                        &signing_key,
                        &crate::operational_policy::MlsOperationalConfig::approved()
                            .create_group_config(),
                        openmls_group_id,
                        credential,
                    )
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
                    (group, true)
                }
                Err(_) => return Err(MlsNativeOutgoingError::ProviderUnavailable),
            };

        let packages = decode_key_packages(member_key_packages)?;
        let mut new_packages = Vec::new();
        let mut selected_key_packages = Vec::new();
        let mut selected_identities = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        for decoded in packages {
            let signature_key = decoded.package.leaf_node().signature_key().as_slice();
            if group
                .members()
                .any(|member| member.signature_key.as_slice() == signature_key)
            {
                // A republished package for a leaf already in the committed tree is not a new
                // membership mutation and must not be consumed by the DS.
                continue;
            }
            let identity = (decoded.account_id.clone(), decoded.device_id.clone());
            if !selected_identities.insert(identity) {
                // Several unclaimed packages may exist for one device. Select at most one package
                // per device; silently adding two leaves for one credential would violate the
                // device-directory contract and make later revocation ambiguous.
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            selected_key_packages.push(OwnedKeyPackageBytes(decoded.encoded));
            new_packages.push(decoded.package);
        }
        if group.members().count() + new_packages.len()
            > crate::operational_policy::MlsOperationalConfig::max_group_leaves()
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        if new_packages.is_empty() {
            // A fresh owner-only group has no DS membership mutation to authorize. Persist that
            // epoch-0 bootstrap, but never flush a group that contains an unaccepted Add commit.
            let committed_leaf_set = encode_committed_leaf_set(&group)?;
            if group_was_new {
                staged
                    .flush()
                    .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
            }
            return Ok(PreparedGroupLifecycle {
                kind: if group.epoch().as_u64() == 0 { 1 } else { 2 },
                epoch: group.epoch().as_u64(),
                commit: Vec::new(),
                commit_hash: Vec::new(),
                welcomes: Vec::new(),
                selected_key_packages,
                committed_leaf_set,
                pending: None,
            });
        }

        // The staged provider is retained with the group object until the exact DS receipt is
        // checked. No membership mutation reaches the protected store from this function.
        let (commit, welcome, _group_info) = group
            .add_members(&staged_provider, &signing_key, &new_packages)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let commit_bytes = commit
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let welcome_bytes = welcome
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        if commit_bytes.len() > MAX_WELCOME_BYTES || welcome_bytes.len() > MAX_WELCOME_BYTES {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let commit_hash = Sha256::digest(&commit_bytes).to_vec();
        let epoch = group
            .pending_commit()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .epoch()
            .as_u64();
        let committed_leaf_set = encode_committed_leaf_set(&group)?;
        let pending = PendingGroupCommit {
            group,
            storage: staged,
            group_id: group_id.to_vec(),
            epoch,
            commit_hash: commit_hash.clone(),
        };
        Ok(PreparedGroupLifecycle {
            kind: 1,
            epoch,
            commit: commit_bytes,
            commit_hash,
            welcomes: vec![welcome_bytes],
            selected_key_packages,
            committed_leaf_set,
            pending: Some(pending),
        })
    })
}

/// Narrow native intent consumed by the production proposal dispatcher. Other membership intents
/// remain owned by their existing staged paths; this intent must not accidentally consume queued proposals.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum MlsProposalIntent {
    SelfUpdate,
}

/// Production native caller for the generic self-update intent. The resulting operation is a staged
/// Commit (OpenMLS's public forced-update builder), not a standalone proposal message.
pub(crate) fn propose_intent(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    intent: MlsProposalIntent,
) -> Result<PreparedGroupLifecycle, MlsNativeOutgoingError> {
    match intent {
        MlsProposalIntent::SelfUpdate => {
            prepare_self_update(backend, bound_device_id, account_id, device_id, group_id)
        }
    }
}

/// Prepares a leaf self-update as an ordinary staged MLS Commit. The protected cadence counter is
/// staged alongside OpenMLS state and advances only when `commit_group_pending` flushes this exact
/// DS-accepted commit.
pub(crate) fn prepare_self_update(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
) -> Result<PreparedGroupLifecycle, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id)).map_err(
            |error| match error {
                crate::receive::MlsNativeReceiveError::ProviderUnavailable => {
                    MlsNativeOutgoingError::ProviderUnavailable
                }
                _ => MlsNativeOutgoingError::GroupDeleted,
            },
        )? {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let direct_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend)),
        };
        let identity = read_identity(&direct_provider, account_id, device_id)?;
        let signing_key = SignatureKeyPair::read(
            direct_provider.storage(),
            &identity.signing_key_public,
            CIPHERSUITE.signature_algorithm(),
        )
        .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;

        let staged = StagedMlsStorageBackend::new(host);
        let staged_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let openmls_group_id = GroupId::from_slice(group_id);
        let mut group = MlsGroup::load(staged_provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
        let counter = staged
            .read(SELF_UPDATE_CADENCE_LABEL, group_id)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .map(|bytes| {
                if bytes.len() != 8 {
                    return Err(MlsNativeOutgoingError::ProviderUnavailable);
                }
                u64::from_be_bytes(bytes.try_into().expect("checked cadence counter length"))
                    .checked_add(1)
                    .ok_or(MlsNativeOutgoingError::InvalidInput)
            })
            .transpose()?
            .unwrap_or(1);

        let bundle = group
            .commit_builder()
            .consume_proposal_store(false)
            .force_self_update(true)
            .load_psks(staged_provider.storage())
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .build(
                staged_provider.rand(),
                staged_provider.crypto(),
                &signing_key,
                |_| true,
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .stage_commit(&staged_provider)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let commit_bytes = bundle
            .commit()
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        if commit_bytes.is_empty() || commit_bytes.len() > MAX_WELCOME_BYTES {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let commit_hash = Sha256::digest(&commit_bytes).to_vec();
        let epoch = group
            .pending_commit()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .epoch()
            .as_u64();
        let committed_leaf_set = encode_committed_leaf_set(&group)?;
        staged
            .write(
                SELF_UPDATE_CADENCE_LABEL,
                group_id,
                counter.to_be_bytes().to_vec(),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let pending = PendingGroupCommit {
            group,
            storage: staged,
            group_id: group_id.to_vec(),
            epoch,
            commit_hash: commit_hash.clone(),
        };
        Ok(PreparedGroupLifecycle {
            kind: 4,
            epoch,
            commit: commit_bytes,
            commit_hash,
            welcomes: Vec::new(),
            selected_key_packages: Vec::new(),
            committed_leaf_set,
            pending: Some(pending),
        })
    })
}

/// Prepares the ADR 0078 §2 `readd` recovery (P04-059) as an ordinary staged Commit.
///
/// The forked set is exactly the identities carried by `member_key_packages`: one fresh public
/// KeyPackage per forked device, each naming a device that is a current leaf. The Commit removes
/// those leaves and re-adds them from the fresh packages, so they rejoin from the Welcome; every
/// other leaf, including this device, is the own partition. Nothing reaches the protected store
/// until `commit_group_pending` receives the exact DS-accepted epoch and commit hash, and choosing
/// which partition is right stays the caller's authorized decision.
pub(crate) fn prepare_fork_readd(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    member_key_packages: &[u8],
) -> Result<PreparedGroupLifecycle, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id)).map_err(
            |error| match error {
                crate::receive::MlsNativeReceiveError::ProviderUnavailable => {
                    MlsNativeOutgoingError::ProviderUnavailable
                }
                _ => MlsNativeOutgoingError::GroupDeleted,
            },
        )? {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let direct_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend)),
        };
        let identity = read_identity(&direct_provider, account_id, device_id)?;
        let signing_key = SignatureKeyPair::read(
            direct_provider.storage(),
            &identity.signing_key_public,
            CIPHERSUITE.signature_algorithm(),
        )
        .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;

        let staged = StagedMlsStorageBackend::new(host);
        let staged_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let mut group = MlsGroup::load(staged_provider.storage(), &GroupId::from_slice(group_id))
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;

        let packages = decode_key_packages(member_key_packages)?;
        if packages.is_empty() {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let mut forked = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        let mut new_packages = Vec::with_capacity(packages.len());
        let mut selected_key_packages = Vec::with_capacity(packages.len());
        for decoded in packages {
            let forked_identity = (decoded.account_id.clone(), decoded.device_id.clone());
            if forked_identity.0 == account_id.as_bytes()
                && forked_identity.1 == device_id.as_bytes()
            {
                // The initiator is in its own partition by definition; re-adding itself would
                // leave nobody to issue the Commit.
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            if !forked.insert(forked_identity) {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            selected_key_packages.push(OwnedKeyPackageBytes(decoded.encoded));
            new_packages.push(decoded.package);
        }

        let mut own_partition = Vec::<LeafNodeIndex>::new();
        let mut matched = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        for member in group.members() {
            if member.credential.credential_type() != CredentialType::Basic {
                return Err(MlsNativeOutgoingError::MessageInvalid);
            }
            let basic = BasicCredential::try_from(member.credential.clone())
                .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
            let binding = parse_device_binding(basic.identity())
                .ok_or(MlsNativeOutgoingError::MessageInvalid)?;
            let member_identity = (binding.account_id, binding.device_id);
            if forked.contains(&member_identity) {
                if !matched.insert(member_identity) {
                    return Err(MlsNativeOutgoingError::WrongGroup);
                }
            } else {
                own_partition.push(member.index);
            }
        }
        if matched != forked {
            // Every package must name a current leaf: re-adding a device that was never in the
            // group is an Add, not a fork recovery, and must take the ordinary membership path.
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        if !own_partition.contains(&group.own_leaf_index()) {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }

        let bundle = group
            .recover_fork_by_readding(&own_partition)
            .map_err(|_| MlsNativeOutgoingError::WrongGroup)?
            .provide_key_packages(new_packages)
            .consume_proposal_store(false)
            .load_psks(staged_provider.storage())
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .build(
                staged_provider.rand(),
                staged_provider.crypto(),
                &signing_key,
                |_| true,
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .stage_commit(&staged_provider)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let commit_bytes = bundle
            .commit()
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let welcome_bytes = bundle
            .to_welcome_msg()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        if commit_bytes.is_empty()
            || commit_bytes.len() > MAX_WELCOME_BYTES
            || welcome_bytes.len() > MAX_WELCOME_BYTES
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let commit_hash = Sha256::digest(&commit_bytes).to_vec();
        let epoch = group
            .pending_commit()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .epoch()
            .as_u64();
        let committed_leaf_set = encode_committed_leaf_set(&group)?;
        let pending = PendingGroupCommit {
            group,
            storage: staged,
            group_id: group_id.to_vec(),
            epoch,
            commit_hash: commit_hash.clone(),
        };
        Ok(PreparedGroupLifecycle {
            kind: FORK_READD_KIND,
            epoch,
            commit: commit_bytes,
            commit_hash,
            welcomes: vec![welcome_bytes],
            selected_key_packages,
            committed_leaf_set,
            pending: Some(pending),
        })
    })
}

/// Prepares the ADR 0078 §2 `reboot` recovery (P04-059): a new group under `new_group_id` with the
/// old group's configuration and context extensions, re-inviting every other current device.
///
/// `member_key_packages` must hold exactly one fresh package for every current leaf except this
/// device: a reboot that silently left a device behind would split the group again, and a package
/// for a device that was never a member is an Add, not a recovery. The old group is only read, so
/// its history stays as it was. The new group exists only in the staged view until
/// `commit_group_pending` receives the exact DS epoch and hash for its first Commit.
pub(crate) fn prepare_fork_reboot(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    old_group_id: &[u8],
    new_group_id: &[u8],
    member_key_packages: &[u8],
) -> Result<PreparedGroupLifecycle, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, old_group_id)?;
        validate_group_input(bound_device_id, account_id, device_id, new_group_id)?;
        if old_group_id == new_group_id {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        for group_id in [old_group_id, new_group_id] {
            if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))
                .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            {
                return Err(MlsNativeOutgoingError::GroupDeleted);
            }
        }
        let direct_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend)),
        };
        let identity = read_identity(&direct_provider, account_id, device_id)?;
        let signing_key = SignatureKeyPair::read(
            direct_provider.storage(),
            &identity.signing_key_public,
            CIPHERSUITE.signature_algorithm(),
        )
        .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;

        let staged = StagedMlsStorageBackend::new(host);
        let staged_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        if MlsGroup::load(
            staged_provider.storage(),
            &GroupId::from_slice(new_group_id),
        )
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        .is_some()
        {
            return Err(MlsNativeOutgoingError::GroupAlreadyExists);
        }
        let old_group = MlsGroup::load(
            staged_provider.storage(),
            &GroupId::from_slice(old_group_id),
        )
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;

        let mut expected = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        for member in old_group.members() {
            if member.index == old_group.own_leaf_index() {
                continue;
            }
            if member.credential.credential_type() != CredentialType::Basic {
                return Err(MlsNativeOutgoingError::MessageInvalid);
            }
            let basic = BasicCredential::try_from(member.credential.clone())
                .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
            let binding = parse_device_binding(basic.identity())
                .ok_or(MlsNativeOutgoingError::MessageInvalid)?;
            if !expected.insert((binding.account_id, binding.device_id)) {
                return Err(MlsNativeOutgoingError::WrongGroup);
            }
        }

        let packages = decode_key_packages(member_key_packages)?;
        let mut provided = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        let mut new_packages = Vec::with_capacity(packages.len());
        let mut selected_key_packages = Vec::with_capacity(packages.len());
        for decoded in packages {
            if !provided.insert((decoded.account_id.clone(), decoded.device_id.clone())) {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            selected_key_packages.push(OwnedKeyPackageBytes(decoded.encoded));
            new_packages.push(decoded.package);
        }
        if expected.is_empty() || provided != expected {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }

        let credential = CredentialWithKey {
            credential: BasicCredential::new(identity.binding.clone()).into(),
            signature_key: signing_key.public().into(),
        };
        let reboot = old_group.reboot(GroupId::from_slice(new_group_id));
        let extensions = reboot.old_group_context_extensions().clone();
        let (group, bundle) = reboot
            .finish(
                extensions,
                new_packages,
                |builder| builder.consume_proposal_store(false),
                &staged_provider,
                &signing_key,
                credential,
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let commit_bytes = bundle
            .commit()
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let welcome_bytes = bundle
            .to_welcome_msg()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        if commit_bytes.is_empty()
            || commit_bytes.len() > MAX_WELCOME_BYTES
            || welcome_bytes.len() > MAX_WELCOME_BYTES
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let commit_hash = Sha256::digest(&commit_bytes).to_vec();
        let epoch = group
            .pending_commit()
            .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?
            .epoch()
            .as_u64();
        let committed_leaf_set = encode_committed_leaf_set(&group)?;
        let pending = PendingGroupCommit {
            group,
            storage: staged,
            group_id: new_group_id.to_vec(),
            epoch,
            commit_hash: commit_hash.clone(),
        };
        Ok(PreparedGroupLifecycle {
            kind: FORK_REBOOT_KIND,
            epoch,
            commit: commit_bytes,
            commit_hash,
            welcomes: vec![welcome_bytes],
            selected_key_packages,
            committed_leaf_set,
            pending: Some(pending),
        })
    })
}

/// Merges a previously staged membership commit only after the caller has verified the DS receipt.
pub(crate) fn commit_group_pending(
    pending: &mut PendingGroupCommit,
    accepted_epoch: u64,
    accepted_commit_hash: &[u8],
) -> Result<(), MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        if accepted_epoch != pending.epoch || accepted_commit_hash != pending.commit_hash.as_slice()
        {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(pending.storage.clone()),
        };
        pending
            .group
            .merge_pending_commit(&provider)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        pending
            .storage
            .flush()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)
    })
}

/// Joins one Welcome. The caller must check the exact accepted DS commit hash before calling this
/// method; joining a Welcome alone is not an acceptance of the sender's membership mutation.
pub(crate) fn join_group(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    welcome_bytes: &[u8],
    ratchet_tree_bytes: &[u8],
    accepted_epoch: u64,
    accepted_commit: &[u8],
    accepted_commit_hash: &[u8],
    expected_sender_account_id: &str,
    expected_sender_device_id: &str,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    join_group_with_mode(
        backend,
        bound_device_id,
        account_id,
        device_id,
        group_id,
        welcome_bytes,
        ratchet_tree_bytes,
        accepted_epoch,
        accepted_commit,
        accepted_commit_hash,
        expected_sender_account_id,
        expected_sender_device_id,
        JoinMode::Ordinary,
    )
}

/// How a Welcome may treat group state that already exists under the same GroupId.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum JoinMode {
    /// Never overwrite: an existing group either already holds this exact epoch or applies the
    /// Commit as a member.
    Ordinary,
    /// P04-059 `readd` recipient: the caller holds an authorized fork verdict, so stale local state
    /// is replaced by the Welcome in the same staged write. Every Welcome/Commit binding check of
    /// [JoinMode::Ordinary] still applies.
    ReplaceForkedState,
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn join_group_with_mode(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    welcome_bytes: &[u8],
    ratchet_tree_bytes: &[u8],
    accepted_epoch: u64,
    accepted_commit: &[u8],
    accepted_commit_hash: &[u8],
    expected_sender_account_id: &str,
    expected_sender_device_id: &str,
    mode: JoinMode,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        if !valid_identifier(expected_sender_account_id)
            || !valid_identifier(expected_sender_device_id)
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        if accepted_epoch == 0
            || welcome_bytes.is_empty()
            || welcome_bytes.len() > MAX_WELCOME_BYTES
            || accepted_commit.is_empty()
            || accepted_commit.len() > MAX_WELCOME_BYTES
            || accepted_commit_hash.len() != 32
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let computed_commit_hash = Sha256::digest(accepted_commit);
        if computed_commit_hash.as_slice() != accepted_commit_hash {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend.clone())),
        };
        let _identity = read_identity(&provider, account_id, device_id)?;
        let openmls_group_id = GroupId::from_slice(group_id);
        // Bind the DS-accepted commit to the Welcome before consuming any local KeyPackage. The
        // server hash proves which commit bytes it ordered, but it does not by itself prove that a
        // separately supplied Welcome was produced by that commit. OpenMLS exposes the commit's
        // group/content/sender and the Welcome's signer index; the commit is framed in the prior
        // epoch, so its epoch must advance exactly into the Welcome's accepted epoch. Require those
        // authenticated projections to agree before staging the join.
        let accepted_commit_message = MlsMessageIn::tls_deserialize_exact(accepted_commit)
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let (commit_sender, accepted_commit_message) = match accepted_commit_message.extract() {
            MlsMessageBodyIn::PublicMessage(message) => {
                if message.content_type() != ContentType::Commit
                    || message.group_id().as_slice() != group_id
                    || message.epoch().as_u64().checked_add(1) != Some(accepted_epoch)
                {
                    return Err(MlsNativeOutgoingError::WrongGroup);
                }
                let sender = match message.sender() {
                    Sender::Member(index) => *index,
                    _ => return Err(MlsNativeOutgoingError::WrongGroup),
                };
                (sender, message)
            }
            _ => return Err(MlsNativeOutgoingError::MessageInvalid),
        };

        // A process can die after the joined provider state is flushed but before the DS
        // acknowledgement is recorded. Treat the exact already-installed epoch as an idempotent
        // join only when its confirmation tag and authenticated sender leaf match this accepted
        // Commit. A different epoch is never guessed or overwritten.
        let existing_group = MlsGroup::load(provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let replace_existing = mode == JoinMode::ReplaceForkedState && existing_group.is_some();
        if let (true, Some(group)) = (replace_existing, existing_group.as_ref()) {
            // A replacement that already reached the protected store is idempotent: the installed
            // epoch carries exactly this Commit's confirmation tag and sender. Anything else is the
            // stale forked state, which the Welcome below replaces.
            if group.epoch().as_u64() == accepted_epoch {
                if let Ok(encoded) = already_applied_group_commit(
                    group,
                    &accepted_commit_message,
                    commit_sender,
                    expected_sender_account_id,
                    expected_sender_device_id,
                ) {
                    return Ok(encoded);
                }
            }
        } else if let Some(group) = existing_group {
            if group.epoch().as_u64() != accepted_epoch {
                if group.epoch().as_u64().checked_add(1) != Some(accepted_epoch) {
                    return Err(MlsNativeOutgoingError::WrongGroup);
                }
                return apply_existing_group_commit(
                    backend,
                    group_id,
                    accepted_epoch,
                    accepted_commit,
                    accepted_commit_hash,
                    expected_sender_account_id,
                    expected_sender_device_id,
                    commit_sender,
                );
            }
            return already_applied_group_commit(
                &group,
                &accepted_commit_message,
                commit_sender,
                expected_sender_account_id,
                expected_sender_device_id,
            );
        }

        let incoming = MlsMessageIn::tls_deserialize_exact(welcome_bytes)
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let welcome = match incoming.extract() {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => return Err(MlsNativeOutgoingError::MessageInvalid),
        };
        let ratchet_tree = if ratchet_tree_bytes.is_empty() {
            None
        } else {
            Some(
                RatchetTreeIn::tls_deserialize_exact(ratchet_tree_bytes)
                    .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?,
            )
        };
        let join_config =
            crate::operational_policy::MlsOperationalConfig::approved().join_group_config();
        let staged_storage = StagedMlsStorageBackend::new(host.clone());
        let staged_provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged_storage.clone()),
        };
        let staged = if replace_existing {
            StagedWelcome::build_from_welcome(&staged_provider, &join_config, welcome).and_then(
                |builder| {
                    let builder = match ratchet_tree {
                        Some(tree) => builder.with_ratchet_tree(tree),
                        None => builder,
                    };
                    builder.replace_old_group().build()
                },
            )
        } else {
            StagedWelcome::new_from_welcome(&staged_provider, &join_config, welcome, ratchet_tree)
        };
        let staged = match staged {
            Ok(staged) => staged,
            Err(_) => return Err(MlsNativeOutgoingError::MessageInvalid),
        };
        if staged.group_context().group_id().as_slice() != group_id
            || staged.group_context().epoch().as_u64() != accepted_epoch
            || staged.welcome_sender_index() != commit_sender
            || staged.members().count()
                > crate::operational_policy::MlsOperationalConfig::max_group_leaves()
        {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let mut commit_confirmation_tag = accepted_commit_message
            .confirmation_tag()
            .ok_or(MlsNativeOutgoingError::MessageInvalid)?
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let mut sender_binding = {
            let sender = match staged.welcome_sender() {
                Ok(sender) => sender,
                Err(_) => {
                    commit_confirmation_tag.fill(0);
                    return Err(MlsNativeOutgoingError::MessageInvalid);
                }
            };
            if sender.credential().credential_type() != CredentialType::Basic {
                commit_confirmation_tag.fill(0);
                return Err(MlsNativeOutgoingError::MessageInvalid);
            }
            sender.credential().serialized_content().to_vec()
        };
        if !binding_matches_sender(
            &sender_binding,
            expected_sender_account_id,
            expected_sender_device_id,
        ) {
            sender_binding.fill(0);
            commit_confirmation_tag.fill(0);
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        // P04-013: inspect the joined roster before `into_group`, so a Welcome naming a leaf whose
        // credential fingerprints another key, or the same device twice, never becomes a group.
        let mut welcome_identities = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
        for member in staged.members() {
            let binding = match leaf_binding(&member.credential) {
                Ok(binding) => binding,
                Err(refusal) => {
                    sender_binding.fill(0);
                    commit_confirmation_tag.fill(0);
                    return Err(refusal);
                }
            };
            if !binding_names_signature_key(&binding, member.signature_key.as_slice())
                || !welcome_identities.insert((binding.account_id, binding.device_id))
            {
                sender_binding.fill(0);
                commit_confirmation_tag.fill(0);
                return Err(MlsNativeOutgoingError::MessageInvalid);
            }
        }
        if replace_existing {
            // Delete the forked group in the same staged view, so the protected store holds either
            // the old state or the joined one, never a mixture. Application history already
            // released to the app is untouched; only this leaf's forked MLS secrets go.
            let removed = MlsGroup::load(staged_provider.storage(), &openmls_group_id)
                .map_err(|_| ())
                .and_then(|group| group.ok_or(()))
                .and_then(|mut group| group.delete(staged_provider.storage()).map_err(|_| ()));
            if removed.is_err() {
                sender_binding.fill(0);
                commit_confirmation_tag.fill(0);
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
        }
        let group = match staged.into_group(&staged_provider) {
            Ok(group) => group,
            Err(_) => {
                sender_binding.fill(0);
                commit_confirmation_tag.fill(0);
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
        };
        let mut group_confirmation_tag = match group.confirmation_tag().tls_serialize_detached() {
            Ok(tag) => tag,
            Err(_) => {
                sender_binding.fill(0);
                commit_confirmation_tag.fill(0);
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
        };
        if group_confirmation_tag != commit_confirmation_tag {
            sender_binding.fill(0);
            group_confirmation_tag.fill(0);
            commit_confirmation_tag.fill(0);
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let mut committed_leaf_set = encode_committed_leaf_set(&group)?;
        let encoded = encode_group_result(
            3,
            group.epoch().as_u64(),
            "",
            &[],
            &[],
            &[],
            &sender_binding,
            &[],
            &committed_leaf_set,
        );
        sender_binding.fill(0);
        group_confirmation_tag.fill(0);
        commit_confirmation_tag.fill(0);
        committed_leaf_set.fill(0);
        let encoded = encoded?;
        staged_storage
            .flush()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        Ok(encoded)
    })
}

/// Processes one accepted Commit against a group that already exists in the local protected
/// provider. This is the explicit recovery path used for existing members; it never consumes a
/// Welcome or a local KeyPackage. For the next epoch OpenMLS `process_message` verifies the
/// Commit signature and `merge_staged_commit` flushes only after the confirmation tag matches.
pub(crate) fn process_existing_group_commit(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    accepted_epoch: u64,
    accepted_commit: &[u8],
    accepted_commit_hash: &[u8],
    expected_sender_account_id: &str,
    expected_sender_device_id: &str,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        if !valid_identifier(expected_sender_account_id)
            || !valid_identifier(expected_sender_device_id)
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        if accepted_epoch == 0
            || accepted_commit.is_empty()
            || accepted_commit.len() > MAX_WELCOME_BYTES
            || accepted_commit_hash.len() != 32
        {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        if Sha256::digest(accepted_commit).as_slice() != accepted_commit_hash {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend.clone())),
        };
        let _identity = read_identity(&provider, account_id, device_id)?;
        let openmls_group_id = GroupId::from_slice(group_id);
        let group = MlsGroup::load(provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
        let accepted_message = MlsMessageIn::tls_deserialize_exact(accepted_commit)
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let accepted_message = match accepted_message.extract() {
            MlsMessageBodyIn::PublicMessage(message) => message,
            _ => return Err(MlsNativeOutgoingError::MessageInvalid),
        };
        let commit_sender = match accepted_message.sender() {
            Sender::Member(index) => *index,
            _ => return Err(MlsNativeOutgoingError::WrongGroup),
        };
        if accepted_message.content_type() != ContentType::Commit
            || accepted_message.group_id().as_slice() != group_id
            || accepted_message.epoch().as_u64().checked_add(1) != Some(accepted_epoch)
        {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        if group.epoch().as_u64() == accepted_epoch {
            return already_applied_group_commit(
                &group,
                &accepted_message,
                commit_sender,
                expected_sender_account_id,
                expected_sender_device_id,
            );
        }
        if group.epoch().as_u64().checked_add(1) != Some(accepted_epoch) {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        apply_existing_group_commit(
            backend,
            group_id,
            accepted_epoch,
            accepted_commit,
            accepted_commit_hash,
            expected_sender_account_id,
            expected_sender_device_id,
            commit_sender,
        )
    })
}

/// Confirms the idempotent case where the exact accepted Commit was already merged before the
/// process died. The current group's confirmation tag is the authenticated transcript fence for
/// the accepted epoch; the sender leaf is still checked against the DS's owner/device identity.
fn already_applied_group_commit(
    group: &MlsGroup,
    accepted_commit_message: &PublicMessageIn,
    commit_sender: LeafNodeIndex,
    expected_sender_account_id: &str,
    expected_sender_device_id: &str,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    if group.members().count() > crate::operational_policy::MlsOperationalConfig::max_group_leaves()
    {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let mut accepted_tag = accepted_commit_message
        .confirmation_tag()
        .ok_or(MlsNativeOutgoingError::MessageInvalid)?
        .tls_serialize_detached()
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
    let mut group_tag = match group.confirmation_tag().tls_serialize_detached() {
        Ok(tag) => tag,
        Err(_) => {
            accepted_tag.fill(0);
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
    };
    if accepted_tag != group_tag {
        accepted_tag.fill(0);
        group_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let member = match group.members().find(|member| member.index == commit_sender) {
        Some(member) => member,
        None => {
            accepted_tag.fill(0);
            group_tag.fill(0);
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
    };
    if member.credential.credential_type() != CredentialType::Basic {
        accepted_tag.fill(0);
        group_tag.fill(0);
        return Err(MlsNativeOutgoingError::MessageInvalid);
    }
    let mut sender_binding = member.credential.serialized_content().to_vec();
    if !binding_matches_sender(
        &sender_binding,
        expected_sender_account_id,
        expected_sender_device_id,
    ) {
        sender_binding.fill(0);
        accepted_tag.fill(0);
        group_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let mut committed_leaf_set = encode_committed_leaf_set(&group)?;
    let encoded = encode_group_result(
        3,
        group.epoch().as_u64(),
        "",
        &[],
        &[],
        &[],
        &sender_binding,
        &[],
        &committed_leaf_set,
    );
    sender_binding.fill(0);
    accepted_tag.fill(0);
    group_tag.fill(0);
    committed_leaf_set.fill(0);
    encoded
}

/// Applies one already-authenticated DS commit to an existing local group.
///
/// Welcome processing is only appropriate for a device that is not in the group yet. Once a device
/// has joined, every later lifecycle event must go through OpenMLS `process_message`; that call
/// verifies the Commit signature and stages the exact tree/epoch transition before this helper
/// compares the confirmation tag and flushes the provider.
fn apply_existing_group_commit(
    backend: Arc<dyn MlsStorageBackendBridge>,
    group_id: &[u8],
    accepted_epoch: u64,
    accepted_commit: &[u8],
    accepted_commit_hash: &[u8],
    expected_sender_account_id: &str,
    expected_sender_device_id: &str,
    expected_sender_index: openmls::prelude::LeafNodeIndex,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    if Sha256::digest(accepted_commit).as_slice() != accepted_commit_hash {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let host = Arc::new(ForeignMlsStorageBackend::new(backend));
    let staged_storage = StagedMlsStorageBackend::new(host.clone());
    let staged_provider = NativeOpenMlsProvider {
        crypto: openmls_rust_crypto::RustCrypto::default(),
        storage: MlsStorageProvider::new(staged_storage.clone()),
    };
    let openmls_group_id = GroupId::from_slice(group_id);
    let mut group = MlsGroup::load(staged_provider.storage(), &openmls_group_id)
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
    if group.epoch().as_u64().checked_add(1) != Some(accepted_epoch) {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }

    let incoming = MlsMessageIn::tls_deserialize_exact(accepted_commit)
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
    let protocol = incoming
        .clone()
        .try_into_protocol_message()
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
    if protocol.group_id().as_slice() != group_id
        || protocol.content_type() != ContentType::Commit
        || !matches!(
            &protocol,
            openmls::prelude::ProtocolMessage::PublicMessage(message)
                if matches!(message.sender(), Sender::Member(index) if *index == expected_sender_index)
        )
        || protocol.epoch().as_u64().checked_add(1) != Some(accepted_epoch)
    {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let public = match incoming.extract() {
        MlsMessageBodyIn::PublicMessage(message) => message,
        _ => return Err(MlsNativeOutgoingError::MessageInvalid),
    };
    let mut accepted_tag = public
        .confirmation_tag()
        .ok_or(MlsNativeOutgoingError::MessageInvalid)?
        .tls_serialize_detached()
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;

    // `process_message` is the public OpenMLS verification boundary. It checks the authenticated
    // Commit signature against the current tree before returning a StagedCommit.
    let processed = group
        .process_message(&staged_provider, protocol)
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
    if processed.group_id().as_slice() != group_id
        || processed.epoch().as_u64().checked_add(1) != Some(accepted_epoch)
        || !matches!(processed.sender(), Sender::Member(index) if *index == expected_sender_index)
    {
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    if processed.credential().credential_type() != CredentialType::Basic {
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::MessageInvalid);
    }
    let mut sender_binding = processed.credential().serialized_content().to_vec();
    if !binding_matches_sender(
        &sender_binding,
        expected_sender_account_id,
        expected_sender_device_id,
    ) {
        sender_binding.fill(0);
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let staged_commit = match processed.into_content() {
        ProcessedMessageContent::StagedCommitMessage(staged_commit) => staged_commit,
        _ => {
            sender_binding.fill(0);
            accepted_tag.fill(0);
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
    };
    if staged_commit.epoch().as_u64() != accepted_epoch
        || staged_commit.group_context().group_id().as_slice() != group_id
    {
        sender_binding.fill(0);
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    if let Err(refusal) = inspect_staged_commit(
        &staged_commit,
        expected_sender_account_id,
        expected_sender_device_id,
    ) {
        sender_binding.fill(0);
        accepted_tag.fill(0);
        return Err(refusal);
    }
    group
        .merge_staged_commit(&staged_provider, *staged_commit)
        .map_err(|_| {
            sender_binding.fill(0);
            accepted_tag.fill(0);
            MlsNativeOutgoingError::ProviderUnavailable
        })?;
    if group.members().count() > crate::operational_policy::MlsOperationalConfig::max_group_leaves()
    {
        sender_binding.fill(0);
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let mut group_tag = group
        .confirmation_tag()
        .tls_serialize_detached()
        .map_err(|_| {
            sender_binding.fill(0);
            accepted_tag.fill(0);
            MlsNativeOutgoingError::ProviderUnavailable
        })?;
    if group_tag != accepted_tag {
        sender_binding.fill(0);
        group_tag.fill(0);
        accepted_tag.fill(0);
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let mut committed_leaf_set = encode_committed_leaf_set(&group)?;
    let encoded = encode_group_result(
        3,
        group.epoch().as_u64(),
        "",
        &[],
        &[],
        &[],
        &sender_binding,
        &[],
        &committed_leaf_set,
    );
    sender_binding.fill(0);
    group_tag.fill(0);
    accepted_tag.fill(0);
    committed_leaf_set.fill(0);
    let encoded = encoded?;
    staged_storage
        .flush()
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
    Ok(encoded)
}

/// Signs a one-way post-commit state echo with this device's protected MLS credential.
///
/// Callers must pass the exact DS-accepted sequence and commit hash. The signature binds the
/// group, identity, epoch, sequence, commit bytes, and authenticator fingerprint; a remote caller
/// still has to compare this with independently authenticated echoes to detect split views.
pub(crate) fn sign_group_state_echo(
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
    expected_epoch: u64,
    commit_seq: u64,
    commit_hash: &[u8],
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    lifecycle_boundary(|| {
        validate_group_input(bound_device_id, account_id, device_id, group_id)?;
        if expected_epoch == 0 || commit_seq == 0 || commit_hash.len() != 32 {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend)),
        };
        let group = MlsGroup::load(provider.storage(), &GroupId::from_slice(group_id))
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
        if group.epoch().as_u64() != expected_epoch {
            return Err(MlsNativeOutgoingError::WrongGroup);
        }
        let identity = read_identity(&provider, account_id, device_id)?;
        let signing_key = SignatureKeyPair::read(
            provider.storage(),
            &identity.signing_key_public,
            CIPHERSUITE.signature_algorithm(),
        )
        .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;
        let authenticator_fingerprint =
            Sha256::digest(group.epoch_authenticator().as_slice()).to_vec();
        let payload = crate::group_state_echo::signed_payload(
            group_id,
            account_id,
            device_id,
            expected_epoch,
            commit_seq,
            commit_hash,
            &authenticator_fingerprint,
        )?;
        let signature = signing_key
            .sign(&payload)
            .map_err(|_| MlsNativeOutgoingError::SigningKeyMissing)?;
        crate::group_state_echo::encode(&crate::group_state_echo::GroupStateEcho {
            group_id: group_id.to_vec(),
            account_id: account_id.to_owned(),
            device_id: device_id.to_owned(),
            epoch: expected_epoch,
            commit_seq,
            commit_hash: commit_hash.to_vec(),
            epoch_authenticator_fingerprint: authenticator_fingerprint,
            signer_public_key: identity.signing_key_public,
            signature,
        })
    })
}

fn read_identity<B: crate::storage::MlsStorageBackend>(
    provider: &NativeOpenMlsProvider<B>,
    account_id: &str,
    device_id: &str,
) -> Result<DeviceIdentityRecord, MlsNativeOutgoingError> {
    let key = identity_key(device_id);
    let bytes = provider
        .storage()
        .backend()
        .read(DEVICE_IDENTITY_LABEL, &key)
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
        .ok_or(MlsNativeOutgoingError::CredentialUnavailable)?;
    let record: DeviceIdentityRecord =
        serde_json::from_slice(&bytes).map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
    validate_record(&record, account_id, device_id, 0)?;
    Ok(record)
}

fn validate_record(
    record: &DeviceIdentityRecord,
    account_id: &str,
    device_id: &str,
    expected_key_version: u32,
) -> Result<(), MlsNativeOutgoingError> {
    if record.account_id != account_id
        || record.device_id != device_id
        || record.ciphersuite != SUPPORTED_CIPHERSUITE
        || record.signing_key_public.is_empty()
        || record.signing_key_fingerprint.is_empty()
        || record.binding.is_empty()
        || record.binding_signature.is_empty()
        || (expected_key_version != 0 && record.key_package.is_empty())
        || (expected_key_version != 0 && record.key_version != expected_key_version)
    {
        return Err(MlsNativeOutgoingError::CredentialUnavailable);
    }
    Ok(())
}

fn validate_identity_input(
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    key_version: u32,
    challenge: &str,
) -> Result<(), MlsNativeOutgoingError> {
    if !valid_identifier(bound_device_id)
        || !valid_identifier(account_id)
        || !valid_identifier(device_id)
        || bound_device_id != device_id
        || key_version == 0
        || challenge.is_empty()
        || challenge.as_bytes().len() > MAX_CHALLENGE_BYTES
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(())
}

fn validate_group_input(
    bound_device_id: &str,
    account_id: &str,
    device_id: &str,
    group_id: &[u8],
) -> Result<(), MlsNativeOutgoingError> {
    if !valid_identifier(bound_device_id)
        || !valid_identifier(account_id)
        || !valid_identifier(device_id)
        || bound_device_id != device_id
        || group_id.is_empty()
        || group_id.len() > MAX_GROUP_ID_BYTES
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(())
}

pub(crate) fn parse_device_binding(binding: &[u8]) -> Option<ParsedDeviceBinding> {
    if binding.len() < DEVICE_BINDING_LABEL.len()
        || &binding[..DEVICE_BINDING_LABEL.len()] != DEVICE_BINDING_LABEL
    {
        return None;
    }
    let mut offset = DEVICE_BINDING_LABEL.len();
    let version = take_u32(binding, &mut offset).ok()?;
    let account = take_frame(binding, &mut offset).ok()?;
    let device = take_frame(binding, &mut offset).ok()?;
    let key_version = take_u32(binding, &mut offset).ok()?;
    let suite = take_frame(binding, &mut offset).ok()?;
    let fingerprint = take_frame(binding, &mut offset).ok()?;
    let account_text = std::str::from_utf8(account).ok()?;
    let device_text = std::str::from_utf8(device).ok()?;
    if version != 1
        || key_version == 0
        || !valid_identifier(account_text)
        || !valid_identifier(device_text)
        || suite != SUPPORTED_CIPHERSUITE.as_bytes()
        || fingerprint.len() != 71
        || !fingerprint.starts_with(b"SHA256:")
        || !fingerprint[7..].iter().all(|byte| byte.is_ascii_hexdigit())
        || offset != binding.len()
    {
        return None;
    }
    Some(ParsedDeviceBinding {
        account_id: account.to_vec(),
        device_id: device.to_vec(),
        key_version,
        fingerprint: fingerprint.to_vec(),
    })
}

fn binding_matches_sender(binding: &[u8], account_id: &str, device_id: &str) -> bool {
    let Some(parsed) = parse_device_binding(binding) else {
        return false;
    };
    parsed.account_id == account_id.as_bytes() && parsed.device_id == device_id.as_bytes()
}

fn valid_identifier(value: &str) -> bool {
    !value.is_empty() && value.as_bytes().len() <= MAX_IDENTIFIER_BYTES
}

/// P04-013: inspects a DS-ordered Commit before `merge_staged_commit`. Only the shapes this client
/// itself produces are accepted — Add and Remove proposals from members, plus the committer's own
/// update path — so server acceptance alone cannot rewrite the roster, change group-context
/// policy, inject a PSK, or re-key a leaf under another device's identity.
fn inspect_staged_commit(
    staged_commit: &openmls::prelude::StagedCommit,
    committer_account_id: &str,
    committer_device_id: &str,
) -> Result<(), MlsNativeOutgoingError> {
    if staged_commit.self_removed() {
        // A Commit that removes this device cannot be merged into a group it keeps using; it is a
        // refusal for the caller to surface, never a normal applied epoch.
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    let mut added = BTreeSet::<(Vec<u8>, Vec<u8>)>::new();
    for queued in staged_commit.queued_proposals() {
        if !matches!(queued.sender(), Sender::Member(_)) {
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        match queued.proposal() {
            openmls::prelude::Proposal::Add(add) => {
                let leaf = add.key_package().leaf_node();
                let binding = leaf_binding(leaf.credential())?;
                if !binding_names_signature_key(&binding, leaf.signature_key().as_slice())
                    || !added.insert((binding.account_id, binding.device_id))
                {
                    return Err(MlsNativeOutgoingError::MessageInvalid);
                }
            }
            openmls::prelude::Proposal::Remove(_) => {}
            _ => return Err(MlsNativeOutgoingError::MessageInvalid),
        }
    }
    if let Some(leaf) = staged_commit.update_path_leaf_node() {
        let binding = leaf_binding(leaf.credential())?;
        if binding.account_id != committer_account_id.as_bytes()
            || binding.device_id != committer_device_id.as_bytes()
            || !binding_names_signature_key(&binding, leaf.signature_key().as_slice())
        {
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
    }
    Ok(())
}

fn leaf_binding(
    credential: &openmls::prelude::Credential,
) -> Result<ParsedDeviceBinding, MlsNativeOutgoingError> {
    if credential.credential_type() != CredentialType::Basic {
        return Err(MlsNativeOutgoingError::MessageInvalid);
    }
    let basic = BasicCredential::try_from(credential.clone())
        .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
    parse_device_binding(basic.identity()).ok_or(MlsNativeOutgoingError::MessageInvalid)
}

/// P04-013: a device binding names its signing key by fingerprint; the leaf or KeyPackage carrying
/// it must actually be signed by that key, or the binding is a claim about some other device.
fn binding_names_signature_key(binding: &ParsedDeviceBinding, signature_key: &[u8]) -> bool {
    fingerprint(signature_key).as_bytes() == binding.fingerprint.as_slice()
}

fn fingerprint(public_key: &[u8]) -> String {
    let digest = Sha256::digest(public_key);
    let mut output = String::from("SHA256:");
    for byte in digest {
        output.push_str(&format!("{:02X}", byte));
    }
    output
}

fn device_binding(
    account_id: &str,
    device_id: &str,
    key_version: u32,
    fingerprint: &str,
) -> Vec<u8> {
    let mut output = DEVICE_BINDING_LABEL.to_vec();
    output.extend_from_slice(&1_u32.to_be_bytes());
    frame_into(&mut output, account_id.as_bytes());
    frame_into(&mut output, device_id.as_bytes());
    output.extend_from_slice(&key_version.to_be_bytes());
    frame_into(&mut output, SUPPORTED_CIPHERSUITE.as_bytes());
    frame_into(&mut output, fingerprint.as_bytes());
    output
}

fn possession_proof_bytes(
    binding: &[u8],
    challenge: &str,
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    let challenge = challenge.as_bytes();
    let length =
        u32::try_from(challenge.len()).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    let mut output = binding.to_vec();
    output.extend_from_slice(&length.to_be_bytes());
    output.extend_from_slice(challenge);
    Ok(output)
}

fn identity_key(device_id: &str) -> Vec<u8> {
    let mut key = b"device/".to_vec();
    key.extend_from_slice(&DEVICE_IDENTITY_VERSION);
    frame_into(&mut key, device_id.as_bytes());
    key
}

struct DecodedKeyPackage {
    package: KeyPackage,
    encoded: Vec<u8>,
    account_id: Vec<u8>,
    device_id: Vec<u8>,
}

/// The identity projection carried by a BasicCredential. It is parsed once at the native boundary
/// so the DS-selected mailbox cannot cause duplicate leaves for one approved account/device pair or
/// smuggle a different credential type into an Add commit.
pub(crate) struct ParsedDeviceBinding {
    pub(crate) account_id: Vec<u8>,
    pub(crate) device_id: Vec<u8>,
    pub(crate) key_version: u32,
    pub(crate) fingerprint: Vec<u8>,
}

fn decode_key_packages(bytes: &[u8]) -> Result<Vec<DecodedKeyPackage>, MlsNativeOutgoingError> {
    if bytes.is_empty() {
        return Ok(Vec::new());
    }
    if bytes.len() > 4 + MAX_MEMBER_PACKAGES * (4 + MAX_KEY_PACKAGE_BYTES) {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let mut offset = 0usize;
    let count = take_u32(bytes, &mut offset)? as usize;
    if count > MAX_MEMBER_PACKAGES {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let mut packages = Vec::with_capacity(count);
    for _ in 0..count {
        let encoded = take_frame(bytes, &mut offset)?;
        if encoded.is_empty() || encoded.len() > MAX_KEY_PACKAGE_BYTES {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let input = KeyPackageIn::tls_deserialize_exact(encoded)
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let package = input
            .validate(
                &openmls_rust_crypto::RustCrypto::default(),
                ProtocolVersion::Mls10,
            )
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        if package.ciphersuite() != CIPHERSUITE {
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        let credential = package.leaf_node().credential();
        if credential.credential_type() != CredentialType::Basic {
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        let basic = BasicCredential::try_from(credential.clone())
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let binding =
            parse_device_binding(basic.identity()).ok_or(MlsNativeOutgoingError::MessageInvalid)?;
        if !binding_names_signature_key(&binding, package.leaf_node().signature_key().as_slice()) {
            // A KeyPackage signed by one key while its credential claims another device key's
            // fingerprint is how a DS-substituted package would impersonate an approved device.
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        packages.push(DecodedKeyPackage {
            package,
            encoded: encoded.to_vec(),
            account_id: binding.account_id,
            device_id: binding.device_id,
        });
    }
    if offset != bytes.len() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(packages)
}

/// Encodes only the public BasicCredential identity projection of a committed OpenMLS tree.
/// This is deliberately separate from provider serialization: the host uses it for directory
/// equality and never persists or logs it as group state.
fn encode_committed_leaf_set(group: &MlsGroup) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    const VERSION: u8 = 1;
    // P04-013 item 4: the projection must cover every roster the group may legally hold. A
    // narrower cap here refused every Commit and Welcome once a group grew past it.
    const MAX_LEAVES: usize = crate::operational_policy::MlsOperationalConfig::max_group_leaves();
    const MAX_FINGERPRINT_BYTES: usize = 128;

    let mut leaves: Vec<(Vec<u8>, Vec<u8>, u32, Vec<u8>)> = Vec::new();
    for member in group.members() {
        if member.credential.credential_type() != CredentialType::Basic {
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        let basic = BasicCredential::try_from(member.credential.clone())
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let binding =
            parse_device_binding(basic.identity()).ok_or(MlsNativeOutgoingError::MessageInvalid)?;
        if !binding_names_signature_key(&binding, member.signature_key.as_slice()) {
            // P04-013: every leaf of a committed or joined roster must be signed by the very key
            // its credential fingerprints; this runs before any staged flush on every path.
            return Err(MlsNativeOutgoingError::MessageInvalid);
        }
        if binding.fingerprint.len() > MAX_FINGERPRINT_BYTES {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        leaves.push((
            binding.account_id,
            binding.device_id,
            binding.key_version,
            binding.fingerprint,
        ));
    }
    if leaves.is_empty() || leaves.len() > MAX_LEAVES {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }
    leaves.sort_by(|left, right| left.0.cmp(&right.0).then_with(|| left.1.cmp(&right.1)));
    if leaves
        .windows(2)
        .any(|window| window[0].0 == window[1].0 && window[0].1 == window[1].1)
    {
        return Err(MlsNativeOutgoingError::WrongGroup);
    }

    let epoch =
        i64::try_from(group.epoch().as_u64()).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    let mut output = vec![VERSION];
    output.extend_from_slice(&epoch.to_be_bytes());
    output.extend_from_slice(&(leaves.len() as u32).to_be_bytes());
    for (account_id, device_id, key_version, fingerprint) in leaves {
        frame_into_checked(&mut output, &account_id)?;
        frame_into_checked(&mut output, &device_id)?;
        output.extend_from_slice(&key_version.to_be_bytes());
        frame_into_checked(&mut output, &fingerprint)?;
    }
    Ok(output)
}

pub(crate) fn encode_group_result(
    kind: u8,
    epoch: u64,
    operation_id: &str,
    commit: &[u8],
    commit_hash: &[u8],
    welcomes: &[Vec<u8>],
    sender_binding: &[u8],
    selected_key_packages: &[OwnedKeyPackageBytes],
    committed_leaf_set: &[u8],
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    if operation_id.as_bytes().len() > MAX_OPERATION_ID_BYTES {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let epoch = i64::try_from(epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    let mut output = vec![2, kind];
    output.extend_from_slice(&epoch.to_be_bytes());
    frame_into_checked(&mut output, operation_id.as_bytes())?;
    frame_into_checked(&mut output, commit)?;
    frame_into_checked(&mut output, commit_hash)?;
    let count = u32::try_from(welcomes.len()).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    output.extend_from_slice(&count.to_be_bytes());
    for welcome in welcomes {
        frame_into_checked(&mut output, welcome)?;
    }
    if sender_binding.len() > MAX_KEY_PACKAGE_BYTES {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    frame_into_checked(&mut output, sender_binding)?;
    let package_count = u32::try_from(selected_key_packages.len())
        .map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    if selected_key_packages.len() > MAX_MEMBER_PACKAGES {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    output.extend_from_slice(&package_count.to_be_bytes());
    for package in selected_key_packages {
        if package.0.is_empty() || package.0.len() > MAX_KEY_PACKAGE_BYTES {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        frame_into_checked(&mut output, &package.0)?;
    }
    if committed_leaf_set.is_empty() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    frame_into_checked(&mut output, committed_leaf_set)?;
    Ok(output)
}

fn encode_frames(fields: &[&[u8]]) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    let mut output = vec![1];
    for field in fields {
        frame_into_checked(&mut output, field)?;
    }
    Ok(output)
}

fn frame_into(output: &mut Vec<u8>, value: &[u8]) {
    output.extend_from_slice(&(value.len() as u32).to_be_bytes());
    output.extend_from_slice(value);
}

fn frame_into_checked(output: &mut Vec<u8>, value: &[u8]) -> Result<(), MlsNativeOutgoingError> {
    let length = u32::try_from(value.len()).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    output.extend_from_slice(&length.to_be_bytes());
    output.extend_from_slice(value);
    Ok(())
}

fn take_u32(bytes: &[u8], offset: &mut usize) -> Result<u32, MlsNativeOutgoingError> {
    let end = offset
        .checked_add(4)
        .ok_or(MlsNativeOutgoingError::InvalidInput)?;
    if end > bytes.len() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let value = u32::from_be_bytes(bytes[*offset..end].try_into().unwrap());
    *offset = end;
    Ok(value)
}

fn take_frame<'a>(bytes: &'a [u8], offset: &mut usize) -> Result<&'a [u8], MlsNativeOutgoingError> {
    let length = take_u32(bytes, offset)? as usize;
    let end = offset
        .checked_add(length)
        .ok_or(MlsNativeOutgoingError::InvalidInput)?;
    if end > bytes.len() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let value = &bytes[*offset..end];
    *offset = end;
    Ok(value)
}

fn lifecycle_boundary<T>(
    operation: impl FnOnce() -> Result<T, MlsNativeOutgoingError>,
) -> Result<T, MlsNativeOutgoingError> {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(operation))
        .unwrap_or(Err(MlsNativeOutgoingError::InternalFailure))
}

#[cfg(test)]
pub(crate) fn device_binding_for_test(
    account_id: &str,
    device_id: &str,
    claimed_signature_public: &[u8],
) -> Vec<u8> {
    device_binding(
        account_id,
        device_id,
        1,
        &fingerprint(claimed_signature_public),
    )
}

#[cfg(test)]
pub(crate) fn device_signer_for_test(
    backend: Arc<dyn MlsStorageBackendBridge>,
    account_id: &str,
    device_id: &str,
) -> SignatureKeyPair {
    let provider = NativeOpenMlsProvider {
        crypto: openmls_rust_crypto::RustCrypto::default(),
        storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(backend)),
    };
    let identity = read_identity(&provider, account_id, device_id).expect("provisioned identity");
    SignatureKeyPair::read(
        provider.storage(),
        &identity.signing_key_public,
        CIPHERSUITE.signature_algorithm(),
    )
    .expect("device signing key")
}

#[cfg(test)]
pub(crate) fn lifecycle_boundary_for_test<T>(
    operation: impl FnOnce() -> Result<T, MlsNativeOutgoingError>,
) -> Result<T, MlsNativeOutgoingError> {
    lifecycle_boundary(operation)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A KeyPackage signed by `signer` whose BasicCredential binding names `claimed` instead.
    fn key_package_claiming(
        signer: &SignatureKeyPair,
        claimed: &SignatureKeyPair,
    ) -> (openmls_rust_crypto::OpenMlsRustCrypto, Vec<u8>) {
        let provider = openmls_rust_crypto::OpenMlsRustCrypto::default();
        let binding = device_binding(
            "account-b",
            "device-b",
            1,
            &fingerprint(&claimed.to_public_vec()),
        );
        let credential = CredentialWithKey {
            credential: BasicCredential::new(binding).into(),
            signature_key: signer.public().into(),
        };
        let package = KeyPackage::builder()
            .build(CIPHERSUITE, &provider, signer, credential)
            .expect("build KeyPackage");
        let encoded = package
            .key_package()
            .tls_serialize_detached()
            .expect("serialize KeyPackage");
        (provider, encoded)
    }

    fn batch(package: &[u8]) -> Vec<u8> {
        let mut out = 1_u32.to_be_bytes().to_vec();
        out.extend_from_slice(&(package.len() as u32).to_be_bytes());
        out.extend_from_slice(package);
        out
    }

    #[test]
    fn a_key_package_must_be_signed_by_the_key_its_binding_fingerprints() {
        let honest = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).expect("key");
        let attacker = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).expect("key");

        let (_provider, genuine) = key_package_claiming(&honest, &honest);
        assert_eq!(
            1,
            decode_key_packages(&batch(&genuine))
                .expect("genuine")
                .len()
        );

        // The DS-substitution attack: a package signed by a server-held key that copies an
        // approved device's fingerprint into its binding.
        let (_provider, substituted) = key_package_claiming(&attacker, &honest);
        assert!(matches!(
            decode_key_packages(&batch(&substituted)),
            Err(MlsNativeOutgoingError::MessageInvalid)
        ));
    }

    #[test]
    fn a_roster_leaf_signed_by_another_key_than_its_binding_names_is_refused() {
        let provider = openmls_rust_crypto::OpenMlsRustCrypto::default();
        let honest = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).expect("key");
        let attacker = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).expect("key");
        let group_with_leaf = |signer: &SignatureKeyPair, claimed: &SignatureKeyPair| {
            let credential = CredentialWithKey {
                credential: BasicCredential::new(device_binding(
                    "account-a",
                    "device-a",
                    1,
                    &fingerprint(&claimed.to_public_vec()),
                ))
                .into(),
                signature_key: signer.public().into(),
            };
            MlsGroup::new(
                &provider,
                signer,
                &crate::operational_policy::MlsOperationalConfig::approved().create_group_config(),
                credential,
            )
            .expect("create group")
        };

        assert!(encode_committed_leaf_set(&group_with_leaf(&honest, &honest)).is_ok());
        assert!(matches!(
            encode_committed_leaf_set(&group_with_leaf(&attacker, &honest)),
            Err(MlsNativeOutgoingError::MessageInvalid)
        ));
    }

    #[test]
    fn device_binding_round_trips_only_the_bound_account_and_device() {
        let fingerprint = fingerprint(b"test-signing-key");
        let binding = device_binding("account-a", "device-a", 3, &fingerprint);

        assert!(binding_matches_sender(&binding, "account-a", "device-a"));
        assert!(!binding_matches_sender(&binding, "account-b", "device-a"));
        assert!(!binding_matches_sender(&binding, "account-a", "device-b"));
    }

    #[test]
    fn device_binding_rejects_truncated_or_wrong_suite_identity() {
        let fingerprint = fingerprint(b"test-signing-key");
        let mut binding = device_binding("account-a", "device-a", 1, &fingerprint);
        binding.pop();
        assert!(!binding_matches_sender(&binding, "account-a", "device-a"));

        let mut wrong_suite = device_binding("account-a", "device-a", 1, &fingerprint);
        let suite_start =
            DEVICE_BINDING_LABEL.len() + 4 + 4 + "account-a".len() + 4 + "device-a".len() + 4;
        let suite_length = u32::from_be_bytes(
            wrong_suite[suite_start..suite_start + 4]
                .try_into()
                .expect("suite length"),
        ) as usize;
        assert_eq!(suite_length, SUPPORTED_CIPHERSUITE.len());
        wrong_suite[suite_start + 4] ^= 1;
        assert!(!binding_matches_sender(
            &wrong_suite,
            "account-a",
            "device-a"
        ));
    }

    #[test]
    fn group_result_rejects_more_than_the_bounded_package_batch() {
        let packages = (0..=MAX_MEMBER_PACKAGES)
            .map(|_| OwnedKeyPackageBytes(vec![1]))
            .collect::<Vec<_>>();
        assert!(matches!(
            encode_group_result(1, 1, "operation", &[], &[0; 32], &[], &[], &packages, &[1]),
            Err(MlsNativeOutgoingError::InvalidInput),
        ));
    }
}
