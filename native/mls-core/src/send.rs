//! Native OpenMLS outbound application-message preparation.
//!
//! This module is deliberately staged. OpenMLS encrypts against an in-memory provider view and
//! returns the exact TLS-serialized MLS message, authenticated data, epoch, and provider fence
//! digests. No OpenMLS provider-state mutation is flushed during preparation; only the protected
//! pre-state fence is recorded. The host must first persist the candidate in the Kotlin atomic
//! state-plus-outbox boundary and may then call
//! `commit_application_message` to flush the staged provider writes.
//!
//! The Kotlin caller is not wired by this module alone. In particular, this processor must not be
//! treated as proof that P03-039 is integrated until an owner-bound platform adapter invokes it,
//! calls `MlsAtomicCommitCoordinator.commitOutgoing`, and supplies the post-`Applied` confirmation
//! and recovery chain.

use crate::lifecycle::PendingGroupCommit;
use crate::receive::{
    fence_marker, group_deletion_tombstone_key, group_is_deleted, receive_fence_key,
    validate_discard_pre_fence, validate_existing_fence, NativeOpenMlsProvider,
    StagedMlsStorageBackend,
};
use crate::storage::{
    ForeignMlsStorageBackend, MlsStorageBackend, MlsStorageBackendBridge, MlsStorageProvider,
};
use crate::transport_aad::TransportAadContext;
use openmls::prelude::MlsGroup;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::OpenMlsProvider as TraitsOpenMlsProvider;
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use tls_codec::Serialize as _;

const MAX_IDENTIFIER_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const MAX_PLAINTEXT_BYTES: usize = 4 * 1024 * 1024;

/// Ensures application plaintext is cleared on every native error and panic path.
struct ZeroizingBytes(Vec<u8>);

impl Drop for ZeroizingBytes {
    fn drop(&mut self) {
        self.0.fill(0);
    }
}

// A started merge may have changed the candidate and partially flushed host storage even when the
// callback reports an error. The guard is per processor only: it is lost on process recreation.
struct PendingGroupEntry {
    candidate: PendingGroupCommit,
    commit_started: bool,
}

impl From<PendingGroupCommit> for PendingGroupEntry {
    fn from(candidate: PendingGroupCommit) -> Self {
        Self {
            candidate,
            commit_started: false,
        }
    }
}

/// Payload-free errors returned by the native outbound operation.
#[derive(Debug, uniffi::Error)]
pub enum MlsNativeOutgoingError {
    InvalidInput,
    ProviderUnavailable,
    /// Retained for provider operations whose group-level failure is not safely classifiable.
    GroupUnavailable,
    /// The protected deletion tombstone is authoritative; a stale directory cannot reopen it.
    GroupDeleted,
    /// The group has no complete OpenMLS provider record set for this GroupId.
    GroupStateMissing,
    /// The owner/device credential record was not provisioned in protected storage.
    CredentialUnavailable,
    /// The loaded group has no own leaf, so it cannot create an application message.
    OwnLeafMissing,
    /// The own leaf's signature public key has no matching protected private key.
    SigningKeyMissing,
    /// A join attempted to create a group that already exists locally.
    GroupAlreadyExists,
    /// A Welcome or package belongs to another opaque GroupId.
    WrongGroup,
    MessageInvalid,
    OperationUnavailable,
    InternalFailure,
}

impl std::fmt::Display for MlsNativeOutgoingError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let code = match self {
            Self::InvalidInput => "invalid_input",
            Self::ProviderUnavailable => "provider_unavailable",
            Self::GroupUnavailable => "group_unavailable",
            Self::GroupDeleted => "group_deleted",
            Self::GroupStateMissing => "group_state_missing",
            Self::CredentialUnavailable => "credential_unavailable",
            Self::OwnLeafMissing => "own_leaf_missing",
            Self::SigningKeyMissing => "signing_key_missing",
            Self::GroupAlreadyExists => "group_already_exists",
            Self::WrongGroup => "wrong_group",
            Self::MessageInvalid => "message_invalid",
            Self::OperationUnavailable => "operation_unavailable",
            Self::InternalFailure => "internal_failure",
        };
        formatter.write_str(code)
    }
}

impl std::error::Error for MlsNativeOutgoingError {}

/// Exact candidate returned by the staged outbound OpenMLS operation.
///
/// One result is one conversation message for the whole MLS group. The serialized application
/// message contains no recipient list and this API deliberately accepts no per-recipient key or
/// destination. The Delivery Service may fan out these same bytes to every current leaf; each
/// leaf decrypts with its own MLS provider state and private leaf material. In particular, the
/// sender's account identity is not a shared private key.
#[derive(uniffi::Record)]
pub struct MlsNativeOutgoingResult {
    pub operation_id: String,
    pub serialized_message: Vec<u8>,
    pub authenticated_data: Vec<u8>,
    /// OpenMLS exposes an unsigned epoch; the FFI uses a Kotlin-compatible signed 64-bit value.
    pub epoch: i64,
    /// Authenticated post-operation provider fence checkpoint, not an application plaintext blob.
    pub serialized_group_state: Vec<u8>,
    pub pre_state_digest: Vec<u8>,
    pub post_state_digest: Vec<u8>,
    pub content_digest: Vec<u8>,
}

struct StagedOutgoing {
    storage: StagedMlsStorageBackend,
    group_id: Vec<u8>,
    pre_marker: Vec<u8>,
    post_marker: Vec<u8>,
    // A callback may change provider state before reporting failure. This reservation is volatile.
    commit_started: bool,
}

impl Drop for StagedOutgoing {
    fn drop(&mut self) {
        self.group_id.fill(0);
        self.pre_marker.fill(0);
        self.post_marker.fill(0);
    }
}

/// Owner/device-bound staged OpenMLS outbound processor.
///
/// The processor owns one in-memory candidate per operation and serializes operations per opaque
/// GroupId. Its `commit` method is intentionally separate from preparation so a caller can place
/// the candidate message and state inside the application transaction before provider writes are
/// flushed. The application layer still needs a durable outgoing journal before claiming crash
/// recovery for a provider flush failure.
#[derive(uniffi::Object)]
pub struct MlsNativeOutgoingProcessor {
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: String,
    pending: Mutex<HashMap<String, StagedOutgoing>>,
    pending_group_commits: Mutex<HashMap<String, PendingGroupEntry>>,
    active_groups: Mutex<Vec<Vec<u8>>>,
    next_operation: AtomicU64,
    operational_policy: crate::operational_policy::MlsOperationalConfig,
}

#[uniffi::export]
impl MlsNativeOutgoingProcessor {
    /// Creates an outbound processor over the caller's authenticated protected-store bridge.
    #[uniffi::constructor]
    pub fn new(
        backend: Arc<dyn MlsStorageBackendBridge>,
        bound_device_id: String,
    ) -> Result<Arc<Self>, MlsNativeOutgoingError> {
        outgoing_boundary(|| {
            if !valid_identifier(&bound_device_id) {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            Ok(Arc::new(Self {
                backend,
                bound_device_id,
                pending: Mutex::new(HashMap::new()),
                pending_group_commits: Mutex::new(HashMap::new()),
                active_groups: Mutex::new(Vec::new()),
                next_operation: AtomicU64::new(1),
                operational_policy: crate::operational_policy::MlsOperationalConfig::approved(),
            }))
        })
    }

    /// Provisions the owner/device-bound credential, signing-key record, and one public
    /// KeyPackage. The returned framed bytes contain public registration material and a
    /// challenge-bound possession proof; private material remains in the protected provider.
    pub fn provision_device(
        &self,
        account_id: String,
        device_id: String,
        key_version: i64,
        challenge: String,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let key_version =
            u32::try_from(key_version).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::lifecycle::provision_device(
            self.backend.clone(),
            &self.bound_device_id,
            &account_id,
            &device_id,
            key_version,
            &challenge,
        )
    }

    /// Creates or loads the exact GroupId-bound OpenMLS group and, when supplied, prepares a
    /// membership commit. Provider state for a membership mutation is not flushed until
    /// [Self::commit_group] receives the exact DS epoch and commit hash.
    pub fn ensure_group(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        member_key_packages: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let member_key_packages = ZeroizingBytes(member_key_packages);
        let mut claimed_group = false;
        let result = outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            {
                let mut active = self
                    .active_groups
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
                if active.iter().any(|active_group| active_group == &group_id) {
                    return Err(MlsNativeOutgoingError::OperationUnavailable);
                }
                active.push(group_id.clone());
                claimed_group = true;
            }
            let mut prepared = crate::lifecycle::prepare_group(
                self.backend.clone(),
                &self.bound_device_id,
                &account_id,
                &device_id,
                &group_id,
                &member_key_packages.0,
            )?;
            let operation_id = if prepared.pending.is_some() {
                format!(
                    "{}-{}",
                    self.bound_device_id,
                    self.next_operation.fetch_add(1, Ordering::Relaxed)
                )
            } else {
                String::new()
            };
            let encoded = crate::lifecycle::encode_group_result(
                prepared.kind,
                prepared.epoch,
                &operation_id,
                &prepared.commit,
                &prepared.commit_hash,
                &prepared.welcomes,
                &[],
                &prepared.selected_key_packages,
                &prepared.committed_leaf_set,
            )?;
            if let Some(pending) = prepared.pending.take() {
                self.pending_group_commits
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                    .insert(operation_id.clone(), pending.into());
            } else {
                self.release_group(&group_id);
                claimed_group = false;
            }
            Ok(encoded)
        });
        if result.is_err() && claimed_group {
            self.release_group(&group_id);
        }
        result
    }

    /// Prepares a forced leaf self-update without flushing provider state. The exact commit remains
    /// pending until `commit_group` receives the matching DS-accepted epoch and SHA-256 hash.
    pub fn self_update_group(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let mut claimed_group = false;
        let result = outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            {
                let mut active = self
                    .active_groups
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
                if active.iter().any(|active_group| active_group == &group_id) {
                    return Err(MlsNativeOutgoingError::OperationUnavailable);
                }
                active.push(group_id.clone());
                claimed_group = true;
            }
            let mut prepared = crate::lifecycle::propose_intent(
                self.backend.clone(),
                &self.bound_device_id,
                &account_id,
                &device_id,
                &group_id,
                crate::lifecycle::MlsProposalIntent::SelfUpdate,
            )?;
            let operation_id = format!(
                "{}-{}",
                self.bound_device_id,
                self.next_operation.fetch_add(1, Ordering::Relaxed)
            );
            let encoded = crate::lifecycle::encode_group_result(
                prepared.kind,
                prepared.epoch,
                &operation_id,
                &prepared.commit,
                &prepared.commit_hash,
                &prepared.welcomes,
                &[],
                &prepared.selected_key_packages,
                &prepared.committed_leaf_set,
            )?;
            let pending = prepared
                .pending
                .take()
                .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?;
            self.pending_group_commits
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .insert(operation_id, pending.into());
            Ok(encoded)
        });
        if result.is_err() && claimed_group {
            self.release_group(&group_id);
        }
        result
    }

    /// Stages the ADR 0078 §2 `readd` fork recovery (P04-059): removes the leaves named by the fresh
    /// KeyPackages and re-adds them, so they rejoin from the returned Welcome. Like every membership
    /// mutation it stays pending until `commit_group` receives the exact DS epoch and commit hash.
    pub fn readd_fork_group(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        member_key_packages: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let member_key_packages = ZeroizingBytes(member_key_packages);
        let mut claimed_group = false;
        let result = outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            {
                let mut active = self
                    .active_groups
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
                if active.iter().any(|active_group| active_group == &group_id) {
                    return Err(MlsNativeOutgoingError::OperationUnavailable);
                }
                active.push(group_id.clone());
                claimed_group = true;
            }
            let mut prepared = crate::lifecycle::prepare_fork_readd(
                self.backend.clone(),
                &self.bound_device_id,
                &account_id,
                &device_id,
                &group_id,
                &member_key_packages.0,
            )?;
            let operation_id = format!(
                "{}-{}",
                self.bound_device_id,
                self.next_operation.fetch_add(1, Ordering::Relaxed)
            );
            let encoded = crate::lifecycle::encode_group_result(
                prepared.kind,
                prepared.epoch,
                &operation_id,
                &prepared.commit,
                &prepared.commit_hash,
                &prepared.welcomes,
                &[],
                &prepared.selected_key_packages,
                &prepared.committed_leaf_set,
            )?;
            let pending = prepared
                .pending
                .take()
                .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?;
            self.pending_group_commits
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .insert(operation_id, pending.into());
            Ok(encoded)
        });
        if result.is_err() && claimed_group {
            self.release_group(&group_id);
        }
        result
    }

    /// Stages the ADR 0078 §2 `reboot` fork recovery (P04-059): a new group under `new_group_id`
    /// re-inviting every other current device from fresh KeyPackages. The old group is left as
    /// read-only history; the new one is flushed only by `commit_group` with the exact DS receipt.
    pub fn reboot_fork_group(
        &self,
        account_id: String,
        device_id: String,
        old_group_id: Vec<u8>,
        new_group_id: Vec<u8>,
        member_key_packages: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let member_key_packages = ZeroizingBytes(member_key_packages);
        let mut claimed_group = false;
        let result = outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || old_group_id.is_empty()
                || old_group_id.len() > MAX_GROUP_ID_BYTES
                || new_group_id.is_empty()
                || new_group_id.len() > MAX_GROUP_ID_BYTES
                || old_group_id == new_group_id
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            {
                let mut active = self
                    .active_groups
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
                if active.iter().any(|active_group| {
                    active_group == &new_group_id || active_group == &old_group_id
                }) {
                    return Err(MlsNativeOutgoingError::OperationUnavailable);
                }
                active.push(new_group_id.clone());
                claimed_group = true;
            }
            let mut prepared = crate::lifecycle::prepare_fork_reboot(
                self.backend.clone(),
                &self.bound_device_id,
                &account_id,
                &device_id,
                &old_group_id,
                &new_group_id,
                &member_key_packages.0,
            )?;
            let operation_id = format!(
                "{}-{}",
                self.bound_device_id,
                self.next_operation.fetch_add(1, Ordering::Relaxed)
            );
            let encoded = crate::lifecycle::encode_group_result(
                prepared.kind,
                prepared.epoch,
                &operation_id,
                &prepared.commit,
                &prepared.commit_hash,
                &prepared.welcomes,
                &[],
                &prepared.selected_key_packages,
                &prepared.committed_leaf_set,
            )?;
            let pending = prepared
                .pending
                .take()
                .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?;
            self.pending_group_commits
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .insert(operation_id, pending.into());
            Ok(encoded)
        });
        if result.is_err() && claimed_group {
            self.release_group(&new_group_id);
        }
        result
    }

    /// Returns how many self-update commits this protected group has accepted. A rejected,
    /// discarded, or merely prepared commit never advances this counter.
    pub fn self_update_count(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
    ) -> Result<i64, MlsNativeOutgoingError> {
        outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            if self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .iter()
                .any(|active_group| active_group == &group_id)
            {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            let backend = ForeignMlsStorageBackend::new(self.backend.clone());
            if group_is_deleted(&backend, &group_deletion_tombstone_key(&group_id))
                .map_err(map_receive_error)?
            {
                return Err(MlsNativeOutgoingError::GroupDeleted);
            }
            let provider = NativeOpenMlsProvider {
                crypto: openmls_rust_crypto::RustCrypto::default(),
                storage: MlsStorageProvider::new(backend),
            };
            MlsGroup::load(
                provider.storage(),
                &openmls::prelude::GroupId::from_slice(&group_id),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
            let value = provider
                .storage()
                .backend()
                .read(crate::lifecycle::SELF_UPDATE_CADENCE_LABEL, &group_id)
                .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
            match value {
                None => Ok(0),
                Some(bytes) if bytes.len() == 8 => {
                    let count =
                        u64::from_be_bytes(bytes.try_into().expect("checked counter length"));
                    i64::try_from(count).map_err(|_| MlsNativeOutgoingError::InvalidInput)
                }
                Some(_) => Err(MlsNativeOutgoingError::ProviderUnavailable),
            }
        })
    }

    /// Commits one membership mutation only after the caller has checked the DS's exact receipt.
    pub fn commit_group(
        &self,
        operation_id: String,
        accepted_epoch: i64,
        accepted_commit_hash: Vec<u8>,
    ) -> Result<(), MlsNativeOutgoingError> {
        if operation_id.as_bytes().is_empty() || operation_id.as_bytes().len() > 256 {
            return Err(MlsNativeOutgoingError::InvalidInput);
        }
        let accepted_epoch =
            u64::try_from(accepted_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        let pending = self
            .pending_group_commits
            .lock()
            .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
            .remove(&operation_id)
            .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
        let group_id = pending.candidate.group_id.clone();
        let mut pending = Some(pending);
        let result = outgoing_boundary(|| {
            let pending_ref = pending
                .as_mut()
                .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
            if accepted_epoch != pending_ref.candidate.epoch
                || accepted_commit_hash != pending_ref.candidate.commit_hash
            {
                return Err(MlsNativeOutgoingError::WrongGroup);
            }
            if pending_ref.commit_started {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            // Set before entering native merge. Even a panic leaves the operation quarantined.
            pending_ref.commit_started = true;
            crate::lifecycle::commit_group_pending(
                &mut pending_ref.candidate,
                accepted_epoch,
                &accepted_commit_hash,
            )
        });
        if result.is_ok() {
            // The merged provider state is now durable; dropping the staged group releases the
            // pending operation and the group reservation.
            drop(pending.take());
            self.release_group(&group_id);
        } else if let Some(pending) = pending.take() {
            // Retain the candidate and reservation on error. Once merge starts, the native
            // candidate refuses both retry and discard: replaying a partial flush is unsafe.
            // This in-memory guard does not survive process or processor recreation.
            if let Ok(mut pending_groups) = self.pending_group_commits.lock() {
                pending_groups.insert(operation_id, pending);
            }
        }
        result
    }

    /// Drops a membership mutation that was not accepted by the Delivery Service.
    pub fn discard_group(&self, operation_id: String) -> Result<(), MlsNativeOutgoingError> {
        // Dropping a staged group runs OpenMLS and storage destructors; keep that inside the
        // panic boundary like every other export (P03-087).
        outgoing_boundary(|| {
            if operation_id.as_bytes().is_empty() || operation_id.as_bytes().len() > 256 {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            let pending = {
                let mut pending_groups = self
                    .pending_group_commits
                    .lock()
                    .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
                let pending = pending_groups
                    .get(&operation_id)
                    .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
                if pending.commit_started {
                    return Err(MlsNativeOutgoingError::OperationUnavailable);
                }
                pending_groups
                    .remove(&operation_id)
                    .ok_or(MlsNativeOutgoingError::OperationUnavailable)?
            };
            self.release_group(&pending.candidate.group_id);
            drop(pending);
            Ok(())
        })
    }

    /// Returns a one-way SHA-256 fingerprint of the current epoch authenticator for two-device
    /// verification. The raw shared authenticator is never exposed over UniFFI.
    pub fn group_epoch_authenticator_fingerprint(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            if self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .iter()
                .any(|active_group| active_group == &group_id)
            {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            let backend = ForeignMlsStorageBackend::new(self.backend.clone());
            if group_is_deleted(&backend, &group_deletion_tombstone_key(&group_id))
                .map_err(map_receive_error)?
            {
                return Err(MlsNativeOutgoingError::GroupDeleted);
            }
            let provider = NativeOpenMlsProvider {
                crypto: openmls_rust_crypto::RustCrypto::default(),
                storage: MlsStorageProvider::new(backend),
            };
            let group = MlsGroup::load(
                provider.storage(),
                &openmls::prelude::GroupId::from_slice(&group_id),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
            Ok(Sha256::digest(group.epoch_authenticator().as_slice()).to_vec())
        })
    }

    /// Signs the local post-commit authenticator fingerprint for a DS-accepted event.
    ///
    /// The returned versioned frame contains public data and a device signature; it contains no
    /// raw authenticator or private key. The caller must publish it with the exact accepted event,
    /// and peers must compare signed echoes before treating the history as consistent.
    pub fn sign_group_state_echo(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        accepted_epoch: i64,
        commit_seq: i64,
        accepted_commit_hash: Vec<u8>,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let accepted_epoch =
            u64::try_from(accepted_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        let commit_seq =
            u64::try_from(commit_seq).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
                || accepted_commit_hash.len() != 32
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            if self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
                .iter()
                .any(|active_group| active_group == &group_id)
            {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            crate::lifecycle::sign_group_state_echo(
                self.backend.clone(),
                &self.bound_device_id,
                &account_id,
                &device_id,
                &group_id,
                accepted_epoch,
                commit_seq,
                &accepted_commit_hash,
            )
        })
    }

    /// Verifies a peer echo against the event identity and the trusted signing-key fingerprint
    /// supplied by the caller. This method does not fetch or validate that pin itself. A valid echo
    /// is evidence for one state, not proof that the Delivery Service showed every device the same
    /// history; callers must compare all available peers and fail closed on conflict.
    pub fn verify_group_state_echo(
        &self,
        group_id: Vec<u8>,
        expected_account_id: String,
        expected_device_id: String,
        expected_epoch: i64,
        expected_commit_seq: i64,
        expected_commit_hash: Vec<u8>,
        expected_epoch_authenticator_fingerprint: Vec<u8>,
        trusted_signing_key_fingerprint: String,
        serialized_echo: Vec<u8>,
    ) -> Result<bool, MlsNativeOutgoingError> {
        let expected_epoch =
            u64::try_from(expected_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        let expected_commit_seq =
            u64::try_from(expected_commit_seq).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        outgoing_boundary(|| {
            if group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
                || !valid_identifier(&expected_account_id)
                || !valid_identifier(&expected_device_id)
                || expected_commit_hash.len() != 32
                || expected_epoch_authenticator_fingerprint.len() != 32
                || trusted_signing_key_fingerprint.len() > 80
                || serialized_echo.is_empty()
                || serialized_echo.len() > 4096
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            let echo = crate::group_state_echo::decode(&serialized_echo)?;
            crate::group_state_echo::verify(
                &openmls_rust_crypto::RustCrypto::default(),
                &echo,
                &group_id,
                &expected_account_id,
                &expected_device_id,
                expected_epoch,
                expected_commit_seq,
                &expected_commit_hash,
                &expected_epoch_authenticator_fingerprint,
                &trusted_signing_key_fingerprint,
                crate::lifecycle::CIPHERSUITE.signature_algorithm(),
            )
        })
    }

    /// Reads the current durable OpenMLS epoch for lifecycle catch-up. A missing group is returned
    /// as a typed refusal so the caller can try only Welcome events that target this device.
    pub fn group_epoch(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
    ) -> Result<i64, MlsNativeOutgoingError> {
        outgoing_boundary(|| {
            if !valid_identifier(&self.bound_device_id)
                || !valid_identifier(&account_id)
                || !valid_identifier(&device_id)
                || self.bound_device_id != device_id
                || group_id.is_empty()
                || group_id.len() > MAX_GROUP_ID_BYTES
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            let host = Arc::new(ForeignMlsStorageBackend::new(self.backend.clone()));
            if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(&group_id))
                .map_err(map_receive_error)?
            {
                return Err(MlsNativeOutgoingError::GroupDeleted);
            }
            let provider = NativeOpenMlsProvider {
                crypto: openmls_rust_crypto::RustCrypto::default(),
                storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(
                    self.backend.clone(),
                )),
            };
            let group = MlsGroup::load(
                provider.storage(),
                &openmls::prelude::GroupId::from_slice(&group_id),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupStateMissing)?;
            i64::try_from(group.epoch().as_u64()).map_err(|_| MlsNativeOutgoingError::InvalidInput)
        })
    }

    /// Processes an accepted Commit against an already-initialized local group. This is distinct
    /// from Welcome processing: existing members must use OpenMLS `process_message`/staged-commit
    /// recovery and must never consume a KeyPackage or treat a Welcome as their state transition.
    pub fn process_existing_group_commit(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        accepted_epoch: i64,
        accepted_commit: Vec<u8>,
        accepted_commit_hash: Vec<u8>,
        expected_sender_account_id: String,
        expected_sender_device_id: String,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let accepted_epoch =
            u64::try_from(accepted_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::lifecycle::process_existing_group_commit(
            self.backend.clone(),
            &self.bound_device_id,
            &account_id,
            &device_id,
            &group_id,
            accepted_epoch,
            &accepted_commit,
            &accepted_commit_hash,
            &expected_sender_account_id,
            &expected_sender_device_id,
        )
    }

    /// Processes an approved Welcome only after the caller has matched its exact DS commit
    /// receipt. The commit bytes are passed as well so native code can bind the receipt hash to the
    /// Welcome's resulting epoch instead of trusting a caller-provided boolean.
    pub fn join_group(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        welcome: Vec<u8>,
        ratchet_tree: Vec<u8>,
        accepted_epoch: i64,
        accepted_commit: Vec<u8>,
        accepted_commit_hash: Vec<u8>,
        expected_sender_account_id: String,
        expected_sender_device_id: String,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let accepted_epoch =
            u64::try_from(accepted_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::lifecycle::join_group(
            self.backend.clone(),
            &self.bound_device_id,
            &account_id,
            &device_id,
            &group_id,
            &welcome,
            &ratchet_tree,
            accepted_epoch,
            &accepted_commit,
            &accepted_commit_hash,
            &expected_sender_account_id,
            &expected_sender_device_id,
        )
    }

    /// P04-059 `readd` recipient: joins the recovery Welcome and replaces this device's stale
    /// forked state for the same GroupId in one staged write. Call only with an authorized fork
    /// verdict for this conversation; the Welcome, Commit hash, sender and confirmation-tag checks
    /// are exactly those of [Self::join_group].
    #[allow(clippy::too_many_arguments)]
    pub fn rejoin_forked_group(
        &self,
        account_id: String,
        device_id: String,
        group_id: Vec<u8>,
        welcome: Vec<u8>,
        ratchet_tree: Vec<u8>,
        accepted_epoch: i64,
        accepted_commit: Vec<u8>,
        accepted_commit_hash: Vec<u8>,
        expected_sender_account_id: String,
        expected_sender_device_id: String,
    ) -> Result<Vec<u8>, MlsNativeOutgoingError> {
        let accepted_epoch =
            u64::try_from(accepted_epoch).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::lifecycle::join_group_with_mode(
            self.backend.clone(),
            &self.bound_device_id,
            &account_id,
            &device_id,
            &group_id,
            &welcome,
            &ratchet_tree,
            accepted_epoch,
            &accepted_commit,
            &accepted_commit_hash,
            &expected_sender_account_id,
            &expected_sender_device_id,
            crate::lifecycle::JoinMode::ReplaceForkedState,
        )
    }

    /// Stages exactly one group-wide application message without flushing provider state.
    ///
    /// OpenMLS derives the recipient protection from the committed tree. There is intentionally no
    /// loop over account/device recipients here: a single serialized result is the fan-out unit,
    /// and every current leaf (including another device on the sender's account) receives the same
    /// wire bytes. Per-device signing/encryption material remains in each leaf's protected provider.
    pub fn prepare_application_message(
        &self,
        account_id: String,
        conversation_id: String,
        local_device_id: String,
        client_message_id: String,
        group_id: Vec<u8>,
        plaintext: Vec<u8>,
    ) -> Result<MlsNativeOutgoingResult, MlsNativeOutgoingError> {
        // Wrap before even input validation: rejected/duplicate-group calls must zero plaintext
        // too, not only the OpenMLS path that reaches prepare_inner.
        let plaintext = ZeroizingBytes(plaintext);
        outgoing_boundary(|| {
            validate_prepare_input(
                &self.bound_device_id,
                &account_id,
                &conversation_id,
                &local_device_id,
                &client_message_id,
                &group_id,
                &plaintext.0,
            )?;
            self.with_prepare_reservation(&group_id, |pre_fence_write_started| {
                self.prepare_inner(
                    account_id,
                    conversation_id,
                    local_device_id,
                    client_message_id,
                    group_id.clone(),
                    plaintext,
                    pre_fence_write_started,
                )
            })
        })
    }

    /// Flushes one staged provider operation after the application boundary has returned Applied.
    pub fn commit_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeOutgoingError> {
        // Set the uncertainty guard before the first host callback. A failed callback may have
        // applied its mutation, so neither replay nor writing the old fence is safe to assume.
        let staged = {
            let mut pending = self
                .pending
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
            let candidate = pending
                .get_mut(&operation_id)
                .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
            if candidate.commit_started {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            candidate.commit_started = true;
            pending
                .remove(&operation_id)
                .ok_or(MlsNativeOutgoingError::OperationUnavailable)?
        };
        let group_id = staged.group_id.clone();
        let result = outgoing_boundary(|| self.commit_staged(&staged));
        if result.is_ok() {
            self.release_group(&group_id);
        } else {
            self.restore_pending(operation_id, staged);
        }
        result
    }

    /// Confirms the exact post-state fence after a process restart.
    ///
    /// The outbox carries the native post-fence marker returned by preparation. A matching status-2
    /// marker is written only after the staged provider flush completes, so this check can authorize
    /// the exact already-serialized transport without preparing a second ratchet message. A missing,
    /// in-progress, or mismatched marker is a pending provider operation, not permission to send.
    pub fn confirm_application_message(
        &self,
        group_id: Vec<u8>,
        serialized_group_state: Vec<u8>,
    ) -> Result<bool, MlsNativeOutgoingError> {
        // The marker is not an application payload, but it is still a temporary authenticated
        // provider value. Clear both FFI-owned buffers on invalid input, callback failure, and the
        // normal status-2 comparison path.
        let group_id = ZeroizingBytes(group_id);
        let serialized_group_state = ZeroizingBytes(serialized_group_state);
        outgoing_boundary(|| {
            if group_id.0.is_empty()
                || group_id.0.len() > MAX_GROUP_ID_BYTES
                || serialized_group_state.0.len() != 2 + 32
                || serialized_group_state.0[0] != 1
                || serialized_group_state.0[1] != 2
            {
                return Err(MlsNativeOutgoingError::InvalidInput);
            }
            let host = ForeignMlsStorageBackend::new(self.backend.clone());
            if group_is_deleted(&host, &group_deletion_tombstone_key(&group_id.0))
                .map_err(map_receive_error)?
            {
                return Err(MlsNativeOutgoingError::GroupUnavailable);
            }
            let mut current = host
                .read(
                    crate::receive::RECEIVE_FENCE_LABEL,
                    &receive_fence_key(&group_id.0),
                )
                .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
            let matches = current.as_deref() == Some(serialized_group_state.0.as_slice());
            if let Some(marker) = current.as_mut() {
                marker.fill(0);
            }
            Ok(matches)
        })
    }

    /// Discards a candidate whose application transaction was refused before provider flush.
    pub fn discard_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeOutgoingError> {
        let staged = {
            let mut pending = self
                .pending
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
            let candidate = pending
                .get(&operation_id)
                .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
            if candidate.commit_started {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            pending
                .remove(&operation_id)
                .ok_or(MlsNativeOutgoingError::OperationUnavailable)?
        };
        let group_id = staged.group_id.clone();
        let result = outgoing_boundary(|| {
            validate_discard_pre_fence(staged.storage.host(), &staged.group_id, &staged.pre_marker)
                .map_err(map_receive_error)
        });
        if result.is_ok() {
            self.release_group(&group_id);
        } else {
            self.restore_pending(operation_id, staged);
        }
        result
    }
}

impl MlsNativeOutgoingProcessor {
    // Preserve the existing processor-wide prepare lock. Once the pre-fence write starts, a lost
    // host response cannot establish that the marker was not persisted.
    fn with_prepare_reservation<T>(
        &self,
        group_id: &[u8],
        prepare: impl FnOnce(&mut bool) -> Result<T, MlsNativeOutgoingError>,
    ) -> Result<T, MlsNativeOutgoingError> {
        let mut claimed_group = false;
        let mut pre_fence_write_started = false;
        let result = outgoing_boundary(|| {
            let mut active_groups = self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
            if active_groups.iter().any(|active| active == group_id) {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            active_groups.push(group_id.to_vec());
            claimed_group = true;
            prepare(&mut pre_fence_write_started)
        });
        if result.is_err() && claimed_group && !pre_fence_write_started {
            if let Ok(mut active) = self.active_groups.lock() {
                active.retain(|group| group != group_id);
            }
        }
        result
    }

    fn prepare_inner(
        &self,
        account_id: String,
        conversation_id: String,
        local_device_id: String,
        client_message_id: String,
        group_id: Vec<u8>,
        plaintext: ZeroizingBytes,
        pre_fence_write_started: &mut bool,
    ) -> Result<MlsNativeOutgoingResult, MlsNativeOutgoingError> {
        crate::native_mls_diag("outgoing.prepare.begin");
        let host = Arc::new(ForeignMlsStorageBackend::new(self.backend.clone()));
        crate::native_mls_diag("outgoing.group-deletion.read.begin");
        if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(&group_id))
            .map_err(map_receive_error)?
        {
            crate::native_mls_diag("outgoing.group-deletion.present");
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        crate::native_mls_diag("outgoing.group-deletion.absent");
        let fence_key = receive_fence_key(&group_id);
        crate::native_mls_diag("outgoing.fence.validate.begin");
        let existing_fence =
            validate_existing_fence(host.as_ref(), &fence_key).map_err(map_receive_error)?;
        crate::native_mls_diag("outgoing.fence.validate.ok");
        let staged = StagedMlsStorageBackend::new(host.clone());
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let openmls_group_id = openmls::prelude::GroupId::from_slice(&group_id);
        crate::native_mls_diag("outgoing.group-load.begin");
        let mut group = match MlsGroup::load(provider.storage(), &openmls_group_id) {
            Ok(Some(group)) => {
                crate::native_mls_diag("outgoing.group-load.ok");
                group
            }
            Ok(None) => {
                crate::native_mls_diag("outgoing.group-load.missing");
                return Err(MlsNativeOutgoingError::GroupStateMissing);
            }
            Err(_) => {
                crate::native_mls_diag("outgoing.group-load.failed");
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
        };
        crate::native_mls_diag("outgoing.policy.validate.begin");
        if group.past_epoch_deletion_policy()
            != self.operational_policy.past_epoch_deletion_policy()
        {
            crate::native_mls_diag("outgoing.policy.validate.mismatch");
            return Err(MlsNativeOutgoingError::ProviderUnavailable);
        }
        crate::native_mls_diag("outgoing.policy.validate.ok");

        // Warm the deterministic signing-key read before taking the pre-state digest. The key is
        // already durable, but the staged provider caches it on first access. Hashing the cache
        // before this read made the first message commit a fence that included the signature-key
        // row while the next prepare's pre-digest did not, so every second send failed closed with
        // ProviderUnavailable even though the OpenMLS group itself was healthy.
        let (signature_key, signature_algorithm) = {
            let own_leaf = group
                .own_leaf_node()
                .ok_or(MlsNativeOutgoingError::OwnLeafMissing)?;
            (
                own_leaf.signature_key().as_slice().to_vec(),
                group.ciphersuite().signature_algorithm(),
            )
        };
        crate::native_mls_diag("outgoing.signing-key.read.begin");
        let signer =
            match SignatureKeyPair::read(provider.storage(), &signature_key, signature_algorithm) {
                Some(signer) => {
                    crate::native_mls_diag("outgoing.signing-key.read.ok");
                    signer
                }
                None => {
                    crate::native_mls_diag("outgoing.signing-key.read.missing");
                    return Err(MlsNativeOutgoingError::SigningKeyMissing);
                }
            };
        crate::native_mls_diag("outgoing.pre-digest.compute.begin");
        let loaded_state_digest = staged.state_digest();
        crate::native_mls_diag("outgoing.pre-digest.compute.ok");
        if let Some((_, expected_digest)) = existing_fence.as_ref() {
            crate::native_mls_diag("outgoing.fence.compare.begin");
            if expected_digest != &loaded_state_digest {
                crate::native_mls_diag("outgoing.fence.compare.mismatch");
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
            crate::native_mls_diag("outgoing.fence.compare.ok");
        }

        let epoch = i64::try_from(group.epoch().as_u64())
            .map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::native_mls_diag("outgoing.aad.build.begin");
        let authenticated_data = TransportAadContext {
            account_id: &account_id,
            conversation_id: &conversation_id,
            group_id: &group_id,
            sender_device_id: &local_device_id,
            client_message_id: &client_message_id,
            epoch,
        }
        .authenticated_data()
        .map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        crate::native_mls_diag("outgoing.aad.build.ok");
        group.set_aad(authenticated_data.clone());
        crate::native_mls_diag("outgoing.encrypt.begin");
        let created = match group.create_message(&provider, &signer, plaintext.0.as_slice()) {
            Ok(message) => {
                crate::native_mls_diag("outgoing.encrypt.ok");
                message
            }
            Err(_) => {
                crate::native_mls_diag("outgoing.encrypt.failed");
                return Err(MlsNativeOutgoingError::MessageInvalid);
            }
        };
        // The serialized MLS message is the durable candidate; the application plaintext is not.
        let message = created
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        crate::native_mls_diag("outgoing.post-digest.compute.begin");
        let pre_digest = loaded_state_digest;
        let post_digest = staged.state_digest();
        if pre_digest == post_digest {
            crate::native_mls_diag("outgoing.post-digest.unchanged");
            return Err(MlsNativeOutgoingError::ProviderUnavailable);
        }
        crate::native_mls_diag("outgoing.post-digest.changed");
        let pre_marker = fence_marker(0, &pre_digest);
        let post_marker = fence_marker(2, &post_digest);
        crate::native_mls_diag("outgoing.pre-fence.write.begin");
        write_outgoing_pre_fence(
            host.as_ref(),
            &fence_key,
            pre_marker.clone(),
            pre_fence_write_started,
        )?;
        crate::native_mls_diag("outgoing.pre-fence.write.ok");

        let operation_id = format!(
            "{}-{}",
            self.bound_device_id,
            self.next_operation.fetch_add(1, Ordering::Relaxed)
        );
        self.pending
            .lock()
            .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
            .insert(
                operation_id.clone(),
                StagedOutgoing {
                    storage: staged,
                    group_id,
                    pre_marker: pre_marker.clone(),
                    post_marker: post_marker.clone(),
                    commit_started: false,
                },
            );

        let content_digest = Sha256::digest(&message).to_vec();
        Ok(MlsNativeOutgoingResult {
            operation_id,
            serialized_message: message,
            authenticated_data,
            epoch,
            serialized_group_state: post_marker,
            pre_state_digest: pre_digest,
            post_state_digest: post_digest,
            content_digest,
        })
    }

    fn commit_staged(&self, staged: &StagedOutgoing) -> Result<(), MlsNativeOutgoingError> {
        if group_is_deleted(
            staged.storage.host(),
            &group_deletion_tombstone_key(&staged.group_id),
        )
        .map_err(map_receive_error)?
        {
            return Err(MlsNativeOutgoingError::GroupDeleted);
        }
        let fence_key = receive_fence_key(&staged.group_id);
        staged
            .storage
            .host()
            .write(
                crate::receive::RECEIVE_FENCE_LABEL,
                &fence_key,
                fence_marker(1, &staged.storage.post_digest()),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        staged
            .storage
            .flush()
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        staged
            .storage
            .host()
            .write(
                crate::receive::RECEIVE_FENCE_LABEL,
                &fence_key,
                staged.post_marker.clone(),
            )
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let mut confirmed = staged
            .storage
            .host()
            .read(crate::receive::RECEIVE_FENCE_LABEL, &fence_key)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;
        let matches = confirmed.as_deref() == Some(staged.post_marker.as_slice());
        if let Some(marker) = confirmed.as_mut() {
            marker.fill(0);
        }
        if !matches {
            return Err(MlsNativeOutgoingError::ProviderUnavailable);
        }
        Ok(())
    }

    fn restore_pending(&self, operation_id: String, staged: StagedOutgoing) {
        if let Ok(mut pending) = self.pending.lock() {
            pending.insert(operation_id, staged);
        }
    }

    fn release_group(&self, group_id: &[u8]) {
        if let Ok(mut active) = self.active_groups.lock() {
            active.retain(|active_group| active_group != group_id);
        }
    }
}

// A callback can persist the marker and still report an error or panic.
fn write_outgoing_pre_fence(
    host: &ForeignMlsStorageBackend,
    fence_key: &[u8],
    pre_marker: Vec<u8>,
    write_started: &mut bool,
) -> Result<(), MlsNativeOutgoingError> {
    *write_started = true;
    host.write(crate::receive::RECEIVE_FENCE_LABEL, fence_key, pre_marker)
        .map_err(|_| {
            crate::native_mls_diag("outgoing.pre-fence.write.failed");
            MlsNativeOutgoingError::ProviderUnavailable
        })
}

fn validate_prepare_input(
    bound_device_id: &str,
    account_id: &str,
    conversation_id: &str,
    local_device_id: &str,
    client_message_id: &str,
    group_id: &[u8],
    plaintext: &[u8],
) -> Result<(), MlsNativeOutgoingError> {
    if !valid_identifier(bound_device_id)
        || !valid_identifier(account_id)
        || !valid_identifier(conversation_id)
        || !valid_identifier(local_device_id)
        || !valid_identifier(client_message_id)
        || bound_device_id != local_device_id
        || group_id.is_empty()
        || group_id.len() > MAX_GROUP_ID_BYTES
        || plaintext.is_empty()
        || plaintext.len() > MAX_PLAINTEXT_BYTES
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(())
}

fn valid_identifier(value: &str) -> bool {
    !value.is_empty() && value.as_bytes().len() <= MAX_IDENTIFIER_BYTES
}

fn map_receive_error(error: crate::receive::MlsNativeReceiveError) -> MlsNativeOutgoingError {
    match error {
        crate::receive::MlsNativeReceiveError::InvalidInput => MlsNativeOutgoingError::InvalidInput,
        crate::receive::MlsNativeReceiveError::ProviderUnavailable => {
            MlsNativeOutgoingError::ProviderUnavailable
        }
        crate::receive::MlsNativeReceiveError::GroupUnavailable => {
            MlsNativeOutgoingError::GroupUnavailable
        }
        crate::receive::MlsNativeReceiveError::MessageInvalid
        | crate::receive::MlsNativeReceiveError::UnsupportedContent => {
            MlsNativeOutgoingError::MessageInvalid
        }
        crate::receive::MlsNativeReceiveError::OperationUnavailable => {
            MlsNativeOutgoingError::OperationUnavailable
        }
        crate::receive::MlsNativeReceiveError::InternalFailure => {
            MlsNativeOutgoingError::InternalFailure
        }
    }
}

fn outgoing_boundary<T>(
    operation: impl FnOnce() -> Result<T, MlsNativeOutgoingError>,
) -> Result<T, MlsNativeOutgoingError> {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(result) => result,
        Err(_) => Err(MlsNativeOutgoingError::InternalFailure),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::operational_policy::MlsOperationalConfig;
    use crate::receive::RECEIVE_FENCE_LABEL;
    use crate::storage::MlsStorageBridgeError;
    use openmls::prelude::*;
    use openmls_rust_crypto::{OpenMlsRustCrypto, RustCrypto};
    use std::collections::{BTreeMap, BTreeSet};
    use tls_codec::Deserialize as _;

    #[derive(Debug, Default)]
    struct MemoryBridge {
        singletons: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<u8>>>,
        lists: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<Vec<u8>>>>,
        // Inject a callback error after the delete actually lands, like a lost host reply.
        fail_after_next_delete: std::sync::atomic::AtomicBool,
        delete_calls: std::sync::atomic::AtomicUsize,
        write_calls: std::sync::atomic::AtomicUsize,
    }

    impl MlsStorageBackendBridge for MemoryBridge {
        fn read(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, MlsStorageBridgeError> {
            Ok(self
                .singletons
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .get(&(label, key))
                .cloned())
        }

        fn read_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, MlsStorageBridgeError> {
            Ok(self
                .lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .get(&(label, key))
                .cloned()
                .unwrap_or_default())
        }

        fn write(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            self.write_calls.fetch_add(1, Ordering::SeqCst);
            self.lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label.clone(), key.clone()));
            self.singletons
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .insert((label, key), value);
            Ok(())
        }

        fn append(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            self.singletons
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label.clone(), key.clone()));
            self.lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .entry((label, key))
                .or_default()
                .push(value);
            Ok(())
        }

        fn delete(&self, label: Vec<u8>, key: Vec<u8>) -> Result<(), MlsStorageBridgeError> {
            self.delete_calls.fetch_add(1, Ordering::SeqCst);
            self.singletons
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label.clone(), key.clone()));
            self.lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label, key));
            if self.fail_after_next_delete.swap(false, Ordering::SeqCst) {
                return Err(MlsStorageBridgeError::Unavailable);
            }
            Ok(())
        }

        fn delete_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            let mut lists = self
                .lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?;
            if let Some(items) = lists.get_mut(&(label, key)) {
                if let Some(index) = items.iter().position(|item| item == &value) {
                    items.remove(index);
                }
            }
            Ok(())
        }
    }

    fn seeded_group(bridge: &Arc<MemoryBridge>) -> Vec<u8> {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(bridge.clone())),
        };
        let signing_key = SignatureKeyPair::new(suite.signature_algorithm()).expect("signing key");
        signing_key
            .store(provider.storage())
            .expect("store signing key");
        let credential = CredentialWithKey {
            credential: BasicCredential::new(b"account-a-device-a".to_vec()).into(),
            signature_key: signing_key.public().into(),
        };
        let group = MlsGroup::new(
            &provider,
            &signing_key,
            &MlsOperationalConfig::approved().create_group_config(),
            credential,
        )
        .expect("create group");
        group.group_id().as_slice().to_vec()
    }

    fn recipient_key_package(
        device_name: &[u8],
        provider: &OpenMlsRustCrypto,
    ) -> (KeyPackageBundle, Vec<u8>) {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let signing_key = SignatureKeyPair::new(suite.signature_algorithm()).expect("signing key");
        signing_key
            .store(provider.storage())
            .expect("store recipient signing key");
        let public_key = signing_key.to_public_vec();
        let credential = CredentialWithKey {
            credential: BasicCredential::new(device_name.to_vec()).into(),
            signature_key: signing_key.public().into(),
        };
        let package = KeyPackage::builder()
            .build(suite, provider, &signing_key, credential)
            .expect("create recipient KeyPackage");
        (package, public_key)
    }

    fn provisioned_key_package(
        backend: &Arc<MemoryBridge>,
        account_id: &str,
        device_id: &str,
    ) -> Vec<u8> {
        let encoded = crate::lifecycle::provision_device(
            backend.clone(),
            device_id,
            account_id,
            device_id,
            1,
            "welcome-binding-test",
        )
        .expect("provision device");
        assert_eq!(encoded.first(), Some(&1), "provisioning result version");
        let mut offset = 1;
        let mut key_package = None;
        for _ in 0..6 {
            let length = u32::from_be_bytes(
                encoded[offset..offset + 4]
                    .try_into()
                    .expect("provisioning frame length"),
            ) as usize;
            offset += 4;
            let end = offset + length;
            assert!(end <= encoded.len(), "provisioning frame is in bounds");
            key_package = Some(encoded[offset..end].to_vec());
            offset = end;
        }
        assert_eq!(offset, encoded.len(), "no trailing provisioning bytes");
        key_package.expect("provisioned KeyPackage")
    }

    fn key_package_batch(package: &[u8]) -> Vec<u8> {
        let mut encoded = 1_u32.to_be_bytes().to_vec();
        encoded.extend_from_slice(&(package.len() as u32).to_be_bytes());
        encoded.extend_from_slice(package);
        encoded
    }

    #[test]
    fn join_group_rejects_a_welcome_from_a_different_commit_without_flushing() {
        let sender_backend = Arc::new(MemoryBridge::default());
        crate::lifecycle::provision_device(
            sender_backend.clone(),
            "sender-device",
            "sender-account",
            "sender-device",
            1,
            "welcome-binding-test",
        )
        .expect("provision sender device");

        let recipient_a_backend = Arc::new(MemoryBridge::default());
        let recipient_b_backend = Arc::new(MemoryBridge::default());
        let package_a = provisioned_key_package(
            &recipient_a_backend,
            "recipient-account-a",
            "recipient-device-a",
        );
        let package_b = provisioned_key_package(
            &recipient_b_backend,
            "recipient-account-b",
            "recipient-device-b",
        );
        let group_id = b"welcome-binding-group".to_vec();
        let commit_a = crate::lifecycle::prepare_group(
            sender_backend.clone(),
            "sender-device",
            "sender-account",
            "sender-device",
            &group_id,
            &key_package_batch(&package_a),
        )
        .expect("prepare first independent Add commit");
        let commit_b = crate::lifecycle::prepare_group(
            sender_backend,
            "sender-device",
            "sender-account",
            "sender-device",
            &group_id,
            &key_package_batch(&package_b),
        )
        .expect("prepare second independent Add commit");

        assert_eq!(commit_a.epoch, 1);
        assert_eq!(commit_b.epoch, 1);
        assert_ne!(commit_a.commit, commit_b.commit);
        assert_ne!(commit_a.welcomes[0], commit_b.welcomes[0]);
        let commit_a_hash = Sha256::digest(&commit_a.commit).to_vec();
        let result = crate::lifecycle::join_group(
            recipient_b_backend.clone(),
            "recipient-device-b",
            "recipient-account-b",
            "recipient-device-b",
            &group_id,
            &commit_b.welcomes[0],
            &[],
            commit_a.epoch,
            &commit_a.commit,
            &commit_a_hash,
            "sender-account",
            "sender-device",
        );

        assert!(matches!(result, Err(MlsNativeOutgoingError::WrongGroup)));
        let recipient_provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(recipient_b_backend)),
        };
        assert!(MlsGroup::load(
            recipient_provider.storage(),
            &GroupId::from_slice(&group_id),
        )
        .expect("read recipient group state")
        .is_none());
    }

    #[test]
    fn outbound_input_requires_the_bound_device_and_bounded_identifiers() {
        assert!(validate_prepare_input(
            "device-a",
            "account-a",
            "conversation-a",
            "device-a",
            "client-a",
            &[1, 2, 3],
            b"hello",
        )
        .is_ok());
        assert!(matches!(
            validate_prepare_input(
                "device-a",
                "account-a",
                "conversation-a",
                "device-b",
                "client-a",
                &[1, 2, 3],
                b"hello",
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            validate_prepare_input(
                "device-a",
                "account-a",
                "conversation-a",
                "device-a",
                "client-a",
                &[],
                b"hello",
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            validate_prepare_input(
                "device-a",
                "account-a",
                "conversation-a",
                "device-a",
                "client-a",
                &[1, 2, 3],
                &[],
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
    }

    #[test]
    fn one_application_message_reaches_every_current_leaf_without_a_shared_account_key() {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let bridge = Arc::new(MemoryBridge::default());
        let sender_provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(bridge.clone())),
        };
        let sender_key = SignatureKeyPair::new(suite.signature_algorithm()).expect("sender key");
        sender_key
            .store(sender_provider.storage())
            .expect("store sender signing key");
        let sender_public = sender_key.to_public_vec();
        let sender_credential = CredentialWithKey {
            credential: BasicCredential::new(b"account-a-device-a".to_vec()).into(),
            signature_key: sender_key.public().into(),
        };
        let mut sender_group = MlsGroup::new(
            &sender_provider,
            &sender_key,
            &MlsOperationalConfig::approved().create_group_config(),
            sender_credential,
        )
        .expect("create sender group");

        // The two accounts each have two independent device credentials. Only the public
        // KeyPackages are placed in the sender's Add commit; each recipient provider retains its
        // own private init/signing material.
        let account_a_device_b_provider = OpenMlsRustCrypto::default();
        let account_b_device_a_provider = OpenMlsRustCrypto::default();
        let account_b_device_b_provider = OpenMlsRustCrypto::default();
        let (account_a_device_b_package, account_a_device_b_public) =
            recipient_key_package(b"account-a-device-b", &account_a_device_b_provider);
        let (account_b_device_a_package, account_b_device_a_public) =
            recipient_key_package(b"account-b-device-a", &account_b_device_a_provider);
        let (account_b_device_b_package, account_b_device_b_public) =
            recipient_key_package(b"account-b-device-b", &account_b_device_b_provider);
        let packages = vec![
            account_a_device_b_package.key_package().clone(),
            account_b_device_a_package.key_package().clone(),
            account_b_device_b_package.key_package().clone(),
        ];
        let (_commit, welcome, _) = sender_group
            .add_members(&sender_provider, &sender_key, packages.as_slice())
            .expect("add every current recipient device");
        sender_group
            .merge_pending_commit(&sender_provider)
            .expect("commit the multi-device membership change");

        assert_eq!(4, sender_group.members().count());
        let distinct_leaf_keys = sender_group
            .members()
            .map(|member| member.signature_key.as_slice().to_vec())
            .collect::<BTreeSet<_>>();
        assert_eq!(4, distinct_leaf_keys.len());
        assert_eq!(
            4,
            [
                sender_public,
                account_a_device_b_public,
                account_b_device_a_public,
                account_b_device_b_public,
            ]
            .into_iter()
            .collect::<BTreeSet<_>>()
            .len(),
            "each device leaf must have its own signing key"
        );

        let welcome_bytes = welcome
            .tls_serialize_detached()
            .expect("serialize multi-device Welcome");
        let join = |provider: &OpenMlsRustCrypto| {
            let incoming = MlsMessageIn::tls_deserialize_exact(&welcome_bytes)
                .expect("deserialize multi-device Welcome");
            let welcome = match incoming.extract() {
                MlsMessageBodyIn::Welcome(welcome) => welcome,
                _ => panic!("expected multi-device Welcome"),
            };
            StagedWelcome::new_from_welcome(
                provider,
                &MlsOperationalConfig::approved().join_group_config(),
                welcome,
                Some(sender_group.export_ratchet_tree().into()),
            )
            .expect("stage recipient Welcome")
            .into_group(provider)
            .expect("join recipient group")
        };
        let mut account_a_device_b_group = join(&account_a_device_b_provider);
        let mut account_b_device_a_group = join(&account_b_device_a_provider);
        let mut account_b_device_b_group = join(&account_b_device_b_provider);
        assert_eq!(4, account_a_device_b_group.members().count());
        assert_eq!(4, account_b_device_a_group.members().count());
        assert_eq!(4, account_b_device_b_group.members().count());

        let group_id = sender_group.group_id().as_slice().to_vec();
        let expected_epoch =
            i64::try_from(sender_group.epoch().as_u64()).expect("bounded group epoch");
        let processor = MlsNativeOutgoingProcessor::new(bridge, "account-a-device-a".to_owned())
            .expect("create owner-bound sender processor");
        let prepared = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-multi-device".to_owned(),
                "account-a-device-a".to_owned(),
                "client-multi-device".to_owned(),
                group_id.clone(),
                b"one group ciphertext".to_vec(),
            )
            .expect("stage one group application message");
        let wire = prepared.serialized_message.clone();
        let expected_aad = TransportAadContext {
            account_id: "account-a",
            conversation_id: "conversation-multi-device",
            group_id: &group_id,
            sender_device_id: "account-a-device-a",
            client_message_id: "client-multi-device",
            epoch: expected_epoch,
        }
        .authenticated_data()
        .expect("valid multi-device transport context");
        assert_eq!(prepared.authenticated_data, expected_aad);

        let decrypt = |provider: &OpenMlsRustCrypto, group: &mut MlsGroup| {
            let incoming = MlsMessageIn::tls_deserialize_exact(&wire)
                .expect("deserialize the same MLS application message");
            let protocol = incoming
                .try_into_protocol_message()
                .expect("application message must be a protocol message");
            let processed = group
                .process_message(provider, protocol)
                .expect("every current leaf must decrypt the same ciphertext");
            assert_eq!(processed.aad(), expected_aad.as_slice());
            crate::transport_aad::release_application_plaintext(processed, &expected_aad)
                .expect("authenticated application plaintext")
        };
        let plaintexts = [
            decrypt(&account_a_device_b_provider, &mut account_a_device_b_group),
            decrypt(&account_b_device_a_provider, &mut account_b_device_a_group),
            decrypt(&account_b_device_b_provider, &mut account_b_device_b_group),
        ];
        assert!(plaintexts
            .iter()
            .all(|plaintext| plaintext.as_slice() == b"one group ciphertext"));

        processor
            .commit_application_message(prepared.operation_id)
            .expect("commit the one staged group message");
    }

    #[test]
    fn staged_openmls_prepare_returns_exact_wire_aad_epoch_and_candidate_digests() {
        let bridge = Arc::new(MemoryBridge::default());
        let group_id = seeded_group(&bridge);
        let processor = MlsNativeOutgoingProcessor::new(bridge, "device-a".to_owned())
            .expect("valid processor");
        let result = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-a".to_owned(),
                "device-a".to_owned(),
                "client-a".to_owned(),
                group_id.clone(),
                b"authenticated plaintext".to_vec(),
            )
            .expect("stage outbound message");
        let expected_aad = TransportAadContext {
            account_id: "account-a",
            conversation_id: "conversation-a",
            group_id: &group_id,
            sender_device_id: "device-a",
            client_message_id: "client-a",
            epoch: 0,
        }
        .authenticated_data()
        .expect("valid context");

        assert!(!result.operation_id.is_empty());
        assert!(!result.serialized_message.is_empty());
        assert_eq!(result.authenticated_data, expected_aad);
        assert_eq!(result.epoch, 0);
        assert_eq!(result.pre_state_digest.len(), 32);
        assert_eq!(result.post_state_digest.len(), 32);
        assert_ne!(result.pre_state_digest, result.post_state_digest);
        assert_eq!(
            result.content_digest,
            Sha256::digest(&result.serialized_message).to_vec()
        );
        MlsMessageIn::tls_deserialize_exact(&result.serialized_message)
            .expect("candidate must be a complete serialized MLS message");

        processor
            .discard_application_message(result.operation_id)
            .expect("discard must leave the unchanged pre-operation fence intact");
    }

    #[test]
    fn committed_candidate_writes_the_post_fence_before_restart_confirmation() {
        let bridge = Arc::new(MemoryBridge::default());
        let group_id = seeded_group(&bridge);
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let result = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-a".to_owned(),
                "device-a".to_owned(),
                "client-b".to_owned(),
                group_id.clone(),
                b"commit me".to_vec(),
            )
            .expect("stage outbound message");
        let post_marker = result.serialized_group_state.clone();
        processor
            .commit_application_message(result.operation_id)
            .expect("flush staged candidate");

        assert_eq!(
            bridge
                .read(RECEIVE_FENCE_LABEL.to_vec(), receive_fence_key(&group_id))
                .expect("read post fence")
                .as_deref(),
            Some(post_marker.as_slice()),
        );
        assert!(processor
            .confirm_application_message(group_id, post_marker)
            .expect("confirm committed candidate"));
    }

    /// P03-088: the record returned to managed memory carries a 34-byte fence marker and
    /// digests, never an OpenMLS provider record such as a private key or epoch secret.
    #[test]
    fn the_outgoing_ffi_record_returns_no_provider_state_bytes() {
        let bridge = Arc::new(MemoryBridge::default());
        let group_id = seeded_group(&bridge);
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let result = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-a".to_owned(),
                "device-a".to_owned(),
                "client-ffi".to_owned(),
                group_id.clone(),
                b"crossing audit".to_vec(),
            )
            .expect("stage outbound message");
        processor
            .commit_application_message(result.operation_id.clone())
            .expect("flush staged candidate");

        assert_eq!(
            34,
            result.serialized_group_state.len(),
            "fence marker, not group state"
        );
        assert_eq!(1, result.serialized_group_state[0], "fence marker version");
        for digest in [
            &result.pre_state_digest,
            &result.post_state_digest,
            &result.content_digest,
        ] {
            assert_eq!(32, digest.len());
        }

        let fence = bridge
            .read(RECEIVE_FENCE_LABEL.to_vec(), receive_fence_key(&group_id))
            .expect("read fence")
            .expect("fence written");
        let mut provider_records: Vec<Vec<u8>> = bridge
            .singletons
            .lock()
            .expect("singletons")
            .values()
            .cloned()
            .collect();
        provider_records.extend(
            bridge
                .lists
                .lock()
                .expect("lists")
                .values()
                .flat_map(|items| items.iter().cloned()),
        );
        provider_records.retain(|record| record.len() >= 32 && record != &fence);
        assert!(
            !provider_records.is_empty(),
            "the group did persist provider state"
        );
        let returned = [
            &result.serialized_message,
            &result.authenticated_data,
            &result.serialized_group_state,
            &result.pre_state_digest,
            &result.post_state_digest,
            &result.content_digest,
        ];
        for record in &provider_records {
            for buffer in returned {
                assert!(
                    !buffer
                        .windows(record.len())
                        .any(|window| window == record.as_slice()),
                    "a provider record crossed the FFI inside a returned buffer"
                );
            }
        }
    }

    struct ParsedGroupResult {
        kind: u8,
        epoch: u64,
        operation_id: String,
        commit: Vec<u8>,
        commit_hash: Vec<u8>,
        welcomes: Vec<Vec<u8>>,
    }

    fn parse_group_result(encoded: &[u8]) -> ParsedGroupResult {
        assert_eq!(2, encoded[0], "group result version");
        let kind = encoded[1];
        let epoch = u64::from_be_bytes(encoded[2..10].try_into().expect("epoch bytes"));
        fn take_u32(encoded: &[u8], offset: &mut usize) -> usize {
            let value = u32::from_be_bytes(encoded[*offset..*offset + 4].try_into().expect("u32"));
            *offset += 4;
            value as usize
        }
        fn frame(encoded: &[u8], offset: &mut usize) -> Vec<u8> {
            let length = take_u32(encoded, offset);
            let value = encoded[*offset..*offset + length].to_vec();
            *offset += length;
            value
        }
        let mut offset = 10;
        let operation_id = String::from_utf8(frame(encoded, &mut offset)).expect("operation id");
        let commit = frame(encoded, &mut offset);
        let commit_hash = frame(encoded, &mut offset);
        let welcome_count = take_u32(encoded, &mut offset);
        let welcomes = (0..welcome_count)
            .map(|_| frame(encoded, &mut offset))
            .collect();
        ParsedGroupResult {
            kind,
            epoch,
            operation_id,
            commit,
            commit_hash,
            welcomes,
        }
    }

    fn key_package_batch_of(packages: &[Vec<u8>]) -> Vec<u8> {
        let mut encoded = (packages.len() as u32).to_be_bytes().to_vec();
        for package in packages {
            encoded.extend_from_slice(&(package.len() as u32).to_be_bytes());
            encoded.extend_from_slice(package);
        }
        encoded
    }

    fn load_members(bridge: &Arc<MemoryBridge>, group_id: &[u8]) -> (u64, Vec<Vec<u8>>, Vec<u8>) {
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(bridge.clone())),
        };
        let group = MlsGroup::load(provider.storage(), &GroupId::from_slice(group_id))
            .expect("load group")
            .expect("group exists");
        let keys = group
            .members()
            .map(|member| member.signature_key.as_slice().to_vec())
            .collect();
        let tree = group
            .export_ratchet_tree()
            .tls_serialize_detached()
            .expect("serialize ratchet tree");
        (group.epoch().as_u64(), keys, tree)
    }

    /// A three-device group (owner plus two devices of another account) with the Add merged.
    fn three_device_group() -> (
        Arc<MlsNativeOutgoingProcessor>,
        Arc<MemoryBridge>,
        Arc<MemoryBridge>,
        Arc<MemoryBridge>,
        Vec<u8>,
    ) {
        let owner_bridge = Arc::new(MemoryBridge::default());
        let device_b_bridge = Arc::new(MemoryBridge::default());
        let device_c_bridge = Arc::new(MemoryBridge::default());
        let processor =
            MlsNativeOutgoingProcessor::new(owner_bridge.clone(), "device-a".to_owned())
                .expect("owner processor");
        processor
            .provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "fork-readd-test".to_owned(),
            )
            .expect("provision owner");
        let group_id = vec![9; 16];
        let package_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let package_c = provisioned_key_package(&device_c_bridge, "account-b", "device-c");
        let added = parse_group_result(
            &processor
                .ensure_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[package_b, package_c]),
                )
                .expect("stage the two-device Add"),
        );
        processor
            .commit_group(
                added.operation_id,
                i64::try_from(added.epoch).expect("epoch"),
                added.commit_hash,
            )
            .expect("merge the Add after its receipt");
        (
            processor,
            owner_bridge,
            device_b_bridge,
            device_c_bridge,
            group_id,
        )
    }

    #[test]
    fn fork_readd_replaces_only_the_forked_leaf_after_the_exact_ds_receipt() {
        let (processor, owner_bridge, device_b_bridge, _device_c_bridge, group_id) =
            three_device_group();
        let (epoch_before, members_before, _) = load_members(&owner_bridge, &group_id);
        assert_eq!(3, members_before.len());
        let fresh_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");

        let staged = parse_group_result(
            &processor
                .readd_fork_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[fresh_b]),
                )
                .expect("stage the readd recovery"),
        );
        assert_eq!(crate::lifecycle::FORK_READD_KIND, staged.kind);
        assert_eq!(epoch_before + 1, staged.epoch);
        assert_eq!(
            1,
            staged.welcomes.len(),
            "the re-added leaf rejoins from one Welcome"
        );
        assert_eq!(32, staged.commit_hash.len());
        assert_eq!(
            epoch_before,
            load_members(&owner_bridge, &group_id).0,
            "nothing is merged before the DS receipt"
        );

        processor
            .commit_group(
                staged.operation_id,
                i64::try_from(staged.epoch).expect("epoch"),
                staged.commit_hash.clone(),
            )
            .expect("merge the readd after its exact receipt");
        let (epoch_after, members_after, tree) = load_members(&owner_bridge, &group_id);
        assert_eq!(epoch_before + 1, epoch_after);
        assert_eq!(
            members_before.iter().collect::<BTreeSet<_>>(),
            members_after.iter().collect::<BTreeSet<_>>(),
            "the same three device credentials remain; only device-b's leaf was replaced"
        );

        let device_b = MlsNativeOutgoingProcessor::new(device_b_bridge, "device-b".to_owned())
            .expect("device-b processor");
        device_b
            .join_group(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                staged.welcomes[0].clone(),
                tree,
                i64::try_from(staged.epoch).expect("epoch"),
                staged.commit,
                staged.commit_hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
            .expect("the re-added device joins the recovered epoch from the Welcome");
        assert_eq!(
            i64::try_from(epoch_after).expect("epoch"),
            device_b
                .group_epoch("account-b".to_owned(), "device-b".to_owned(), group_id)
                .expect("joined epoch")
        );
    }

    #[test]
    fn a_forked_recipient_replaces_its_stale_state_from_the_readd_welcome() {
        let owner_bridge = Arc::new(MemoryBridge::default());
        let device_b_bridge = Arc::new(MemoryBridge::default());
        let device_c_bridge = Arc::new(MemoryBridge::default());
        let owner = MlsNativeOutgoingProcessor::new(owner_bridge.clone(), "device-a".to_owned())
            .expect("owner processor");
        owner
            .provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "fork-rejoin-test".to_owned(),
            )
            .expect("provision owner");
        let device_b =
            MlsNativeOutgoingProcessor::new(device_b_bridge.clone(), "device-b".to_owned())
                .expect("device-b processor");
        let group_id = vec![11; 16];
        let package_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let package_c = provisioned_key_package(&device_c_bridge, "account-b", "device-c");
        let added = parse_group_result(
            &owner
                .ensure_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[package_b, package_c]),
                )
                .expect("stage the Add"),
        );
        owner
            .commit_group(
                added.operation_id.clone(),
                i64::try_from(added.epoch).expect("epoch"),
                added.commit_hash.clone(),
            )
            .expect("merge the Add");
        let (_, _, initial_tree) = load_members(&owner_bridge, &group_id);
        device_b
            .join_group(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                added.welcomes[0].clone(),
                initial_tree,
                i64::try_from(added.epoch).expect("epoch"),
                added.commit.clone(),
                added.commit_hash.clone(),
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
            .expect("device-b joins the original group");

        // device-b merges a Commit the owner never sees: the two now hold different state at the
        // same epoch number, which is exactly what the echo comparison reports as a fork.
        let forked = parse_group_result(
            &device_b
                .self_update_group(
                    "account-b".to_owned(),
                    "device-b".to_owned(),
                    group_id.clone(),
                )
                .expect("stage device-b's forked self-update"),
        );
        device_b
            .commit_group(
                forked.operation_id,
                i64::try_from(forked.epoch).expect("epoch"),
                forked.commit_hash,
            )
            .expect("device-b merges its forked Commit");

        let fresh_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let readd = parse_group_result(
            &owner
                .readd_fork_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[fresh_b]),
                )
                .expect("owner stages the readd"),
        );
        assert_eq!(
            forked.epoch, readd.epoch,
            "both partitions claim the same epoch number"
        );
        owner
            .commit_group(
                readd.operation_id.clone(),
                i64::try_from(readd.epoch).expect("epoch"),
                readd.commit_hash.clone(),
            )
            .expect("owner merges the readd after its receipt");
        let (_, _, recovered_tree) = load_members(&owner_bridge, &group_id);
        let fingerprint = |processor: &MlsNativeOutgoingProcessor, account: &str, device: &str| {
            processor
                .group_epoch_authenticator_fingerprint(
                    account.to_owned(),
                    device.to_owned(),
                    group_id.clone(),
                )
                .expect("epoch authenticator fingerprint")
        };
        let owner_fingerprint = fingerprint(&owner, "account-a", "device-a");
        assert_ne!(
            owner_fingerprint,
            fingerprint(&device_b, "account-b", "device-b"),
            "the fork is real before recovery"
        );

        let rejoin = |hash: Vec<u8>| {
            device_b.rejoin_forked_group(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                readd.welcomes[0].clone(),
                recovered_tree.clone(),
                i64::try_from(readd.epoch).expect("epoch"),
                readd.commit.clone(),
                hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
        };
        assert!(
            device_b
                .join_group(
                    "account-b".to_owned(),
                    "device-b".to_owned(),
                    group_id.clone(),
                    readd.welcomes[0].clone(),
                    recovered_tree.clone(),
                    i64::try_from(readd.epoch).expect("epoch"),
                    readd.commit.clone(),
                    readd.commit_hash.clone(),
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                )
                .is_err(),
            "an ordinary join never overwrites existing state"
        );
        let mut tampered = readd.commit_hash.clone();
        tampered[0] ^= 1;
        assert!(matches!(
            rejoin(tampered),
            Err(MlsNativeOutgoingError::WrongGroup)
        ));
        assert_ne!(
            owner_fingerprint,
            fingerprint(&device_b, "account-b", "device-b"),
            "a refused rejoin leaves the stale state untouched"
        );

        rejoin(readd.commit_hash.clone()).expect("device-b replaces its forked state");
        assert_eq!(
            owner_fingerprint,
            fingerprint(&device_b, "account-b", "device-b"),
            "both devices now hold the same group state"
        );
        rejoin(readd.commit_hash.clone()).expect("a repeated rejoin is idempotent");
        assert_eq!(
            owner_fingerprint,
            fingerprint(&device_b, "account-b", "device-b")
        );
    }

    fn group_exists(bridge: &Arc<MemoryBridge>, group_id: &[u8]) -> bool {
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(bridge.clone())),
        };
        MlsGroup::load(provider.storage(), &GroupId::from_slice(group_id))
            .expect("load group")
            .is_some()
    }

    #[test]
    fn fork_reboot_creates_the_new_group_only_after_the_exact_ds_receipt() {
        let (owner, owner_bridge, device_b_bridge, device_c_bridge, old_group_id) =
            three_device_group();
        let new_group_id = vec![10; 16];
        let (old_epoch, _, _) = load_members(&owner_bridge, &old_group_id);
        let fresh_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let fresh_c = provisioned_key_package(&device_c_bridge, "account-b", "device-c");

        let staged = parse_group_result(
            &owner
                .reboot_fork_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    old_group_id.clone(),
                    new_group_id.clone(),
                    key_package_batch_of(&[fresh_b, fresh_c]),
                )
                .expect("stage the reboot"),
        );
        assert_eq!(crate::lifecycle::FORK_REBOOT_KIND, staged.kind);
        assert_eq!(
            1, staged.epoch,
            "the new group's first Commit enters epoch 1"
        );
        assert_eq!(1, staged.welcomes.len());
        assert!(
            !group_exists(&owner_bridge, &new_group_id),
            "the new group is not persisted before the DS receipt"
        );

        owner
            .commit_group(
                staged.operation_id,
                i64::try_from(staged.epoch).expect("epoch"),
                staged.commit_hash.clone(),
            )
            .expect("merge the reboot after its receipt");
        let (new_epoch, new_members, new_tree) = load_members(&owner_bridge, &new_group_id);
        assert_eq!(1, new_epoch);
        assert_eq!(3, new_members.len(), "every device is re-invited");
        assert_eq!(
            old_epoch,
            load_members(&owner_bridge, &old_group_id).0,
            "the old group stays as read-only history"
        );

        let device_b = MlsNativeOutgoingProcessor::new(device_b_bridge, "device-b".to_owned())
            .expect("device-b processor");
        device_b
            .join_group(
                "account-b".to_owned(),
                "device-b".to_owned(),
                new_group_id.clone(),
                staged.welcomes[0].clone(),
                new_tree,
                1,
                staged.commit,
                staged.commit_hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
            .expect("an invited device joins the rebooted group with an ordinary join");
        assert_eq!(
            owner
                .group_epoch_authenticator_fingerprint(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    new_group_id.clone(),
                )
                .expect("owner fingerprint"),
            device_b
                .group_epoch_authenticator_fingerprint(
                    "account-b".to_owned(),
                    "device-b".to_owned(),
                    new_group_id,
                )
                .expect("device-b fingerprint"),
            "the rebooted group is one shared state"
        );
    }

    #[test]
    fn fork_reboot_refuses_partial_foreign_self_and_same_group_rosters() {
        let (owner, owner_bridge, device_b_bridge, device_c_bridge, old_group_id) =
            three_device_group();
        let new_group_id = vec![10; 16];
        let stranger_bridge = Arc::new(MemoryBridge::default());
        let fresh = |bridge: &Arc<MemoryBridge>, account: &str, device: &str| {
            provisioned_key_package(bridge, account, device)
        };
        let reboot = |new_id: Vec<u8>, packages: Vec<Vec<u8>>| {
            owner.reboot_fork_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                old_group_id.clone(),
                new_id,
                key_package_batch_of(&packages),
            )
        };

        assert!(matches!(
            reboot(
                new_group_id.clone(),
                vec![fresh(&device_b_bridge, "account-b", "device-b")]
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            reboot(
                new_group_id.clone(),
                vec![
                    fresh(&device_b_bridge, "account-b", "device-b"),
                    fresh(&device_c_bridge, "account-b", "device-c"),
                    fresh(&stranger_bridge, "account-c", "device-z"),
                ]
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            reboot(
                new_group_id.clone(),
                vec![
                    fresh(&device_b_bridge, "account-b", "device-b"),
                    fresh(&device_c_bridge, "account-b", "device-c"),
                    fresh(&owner_bridge, "account-a", "device-a"),
                ]
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            reboot(
                old_group_id.clone(),
                vec![
                    fresh(&device_b_bridge, "account-b", "device-b"),
                    fresh(&device_c_bridge, "account-b", "device-c"),
                ]
            ),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(!group_exists(&owner_bridge, &new_group_id));
        assert!(
            reboot(
                new_group_id,
                vec![
                    fresh(&device_b_bridge, "account-b", "device-b"),
                    fresh(&device_c_bridge, "account-b", "device-c"),
                ]
            )
            .is_ok(),
            "refusals release the reservation and stage nothing"
        );
    }

    /// Owner plus device-b (joined) and device-c (added, never joined), at epoch 1.
    #[allow(clippy::type_complexity)]
    fn owner_with_joined_device_b() -> (
        Arc<MlsNativeOutgoingProcessor>,
        Arc<MemoryBridge>,
        Arc<MlsNativeOutgoingProcessor>,
        Arc<MemoryBridge>,
        Vec<u8>,
    ) {
        let (owner, owner_bridge, device_b_bridge, device_c_bridge, group_id) =
            three_device_group_with_welcome(|added, tree, group_id, device_b| {
                device_b
                    .join_group(
                        "account-b".to_owned(),
                        "device-b".to_owned(),
                        group_id.to_vec(),
                        added.welcomes[0].clone(),
                        tree,
                        i64::try_from(added.epoch).expect("epoch"),
                        added.commit.clone(),
                        added.commit_hash.clone(),
                        "account-a".to_owned(),
                        "device-a".to_owned(),
                    )
                    .expect("device-b joins");
            });
        let device_b = MlsNativeOutgoingProcessor::new(device_b_bridge, "device-b".to_owned())
            .expect("device-b processor");
        (owner, owner_bridge, device_b, device_c_bridge, group_id)
    }

    fn three_device_group_with_welcome(
        join_b: impl FnOnce(&ParsedGroupResult, Vec<u8>, &[u8], &MlsNativeOutgoingProcessor),
    ) -> (
        Arc<MlsNativeOutgoingProcessor>,
        Arc<MemoryBridge>,
        Arc<MemoryBridge>,
        Arc<MemoryBridge>,
        Vec<u8>,
    ) {
        let owner_bridge = Arc::new(MemoryBridge::default());
        let device_b_bridge = Arc::new(MemoryBridge::default());
        let device_c_bridge = Arc::new(MemoryBridge::default());
        let owner = MlsNativeOutgoingProcessor::new(owner_bridge.clone(), "device-a".to_owned())
            .expect("owner processor");
        owner
            .provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "staged-commit-inspection".to_owned(),
            )
            .expect("provision owner");
        let group_id = vec![12; 16];
        let package_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let package_c = provisioned_key_package(&device_c_bridge, "account-b", "device-c");
        let added = parse_group_result(
            &owner
                .ensure_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[package_b, package_c]),
                )
                .expect("stage the Add"),
        );
        owner
            .commit_group(
                added.operation_id.clone(),
                i64::try_from(added.epoch).expect("epoch"),
                added.commit_hash.clone(),
            )
            .expect("merge the Add");
        let (_, _, tree) = load_members(&owner_bridge, &group_id);
        let device_b =
            MlsNativeOutgoingProcessor::new(device_b_bridge.clone(), "device-b".to_owned())
                .expect("device-b processor");
        join_b(&added, tree, &group_id, &device_b);
        (
            owner,
            owner_bridge,
            device_b_bridge,
            device_c_bridge,
            group_id,
        )
    }

    /// Runs `build` with the owner's real signing key on a copy of the owner's provider state,
    /// outside the native policy, the way a compromised or buggy member client could.
    fn with_owner_copy<T>(
        owner_bridge: &Arc<MemoryBridge>,
        group_id: &[u8],
        build: impl FnOnce(
            &mut MlsGroup,
            &NativeOpenMlsProvider<ForeignMlsStorageBackend>,
            &SignatureKeyPair,
        ) -> T,
    ) -> T {
        let signer =
            crate::lifecycle::device_signer_for_test(owner_bridge.clone(), "account-a", "device-a");
        let copy = Arc::new(MemoryBridge::default());
        for ((label, key), value) in owner_bridge.singletons.lock().expect("singletons").iter() {
            copy.singletons
                .lock()
                .expect("copy")
                .insert((label.clone(), key.clone()), value.clone());
        }
        for ((label, key), values) in owner_bridge.lists.lock().expect("lists").iter() {
            copy.lists
                .lock()
                .expect("copy")
                .insert((label.clone(), key.clone()), values.clone());
        }
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(copy)),
        };
        let mut group = MlsGroup::load(provider.storage(), &GroupId::from_slice(group_id))
            .expect("load")
            .expect("owner group");
        build(&mut group, &provider, &signer)
    }

    fn owner_commit(
        owner_bridge: &Arc<MemoryBridge>,
        group_id: &[u8],
        build: impl FnOnce(
            &mut MlsGroup,
            &NativeOpenMlsProvider<ForeignMlsStorageBackend>,
            &SignatureKeyPair,
        ) -> MlsMessageOut,
    ) -> Vec<u8> {
        with_owner_copy(owner_bridge, group_id, |group, provider, signer| {
            build(group, provider, signer)
                .tls_serialize_detached()
                .expect("serialize Commit")
        })
    }

    /// A KeyPackage for `account/device` signed by a fresh key while its binding fingerprints a
    /// different key: the DS-substitution shape a forged roster entry would take.
    fn forged_key_package(account: &str, device: &str) -> KeyPackage {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let provider = OpenMlsRustCrypto::default();
        let signer = SignatureKeyPair::new(suite.signature_algorithm()).expect("signer");
        let claimed = SignatureKeyPair::new(suite.signature_algorithm()).expect("claimed key");
        let credential = CredentialWithKey {
            credential: BasicCredential::new(crate::lifecycle::device_binding_for_test(
                account,
                device,
                &claimed.to_public_vec(),
            ))
            .into(),
            signature_key: signer.public().into(),
        };
        KeyPackage::builder()
            .build(suite, &provider, &signer, credential)
            .expect("forged KeyPackage")
            .key_package()
            .clone()
    }

    fn fingerprint_of(
        processor: &MlsNativeOutgoingProcessor,
        account: &str,
        device: &str,
        group_id: &[u8],
    ) -> Vec<u8> {
        processor
            .group_epoch_authenticator_fingerprint(
                account.to_owned(),
                device.to_owned(),
                group_id.to_vec(),
            )
            .expect("fingerprint")
    }

    #[test]
    fn a_commit_shape_this_client_never_produces_is_refused_before_merge() {
        let (_owner, owner_bridge, device_b, _device_b_bridge, group_id) =
            owner_with_joined_device_b();
        let before = fingerprint_of(&device_b, "account-b", "device-b", &group_id);
        let epoch = device_b
            .group_epoch(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
            )
            .expect("epoch");

        let policy_change = owner_commit(&owner_bridge, &group_id, |group, provider, signer| {
            group
                .update_group_context_extensions(provider, Extensions::empty(), signer)
                .expect("GroupContextExtensions Commit")
                .0
        });
        let process = |commit: Vec<u8>| {
            let hash = sha2::Sha256::digest(&commit).to_vec();
            device_b.process_existing_group_commit(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                epoch + 1,
                commit,
                hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
        };
        assert!(matches!(
            process(policy_change),
            Err(MlsNativeOutgoingError::MessageInvalid)
        ));

        let device_b_leaf = {
            let provider = NativeOpenMlsProvider {
                crypto: RustCrypto::default(),
                storage: MlsStorageProvider::new(ForeignMlsStorageBackend::new(
                    owner_bridge.clone(),
                )),
            };
            MlsGroup::load(provider.storage(), &GroupId::from_slice(&group_id))
                .expect("load")
                .expect("group")
                .members()
                .find(|member| {
                    BasicCredential::try_from(member.credential.clone())
                        .ok()
                        .and_then(|basic| crate::lifecycle::parse_device_binding(basic.identity()))
                        .is_some_and(|binding| binding.device_id == b"device-b")
                })
                .expect("device-b leaf")
                .index
        };
        let removal = owner_commit(&owner_bridge, &group_id, |group, provider, signer| {
            group
                .remove_members(provider, signer, &[device_b_leaf])
                .expect("Remove Commit")
                .0
        });
        assert!(matches!(
            process(removal),
            Err(MlsNativeOutgoingError::WrongGroup)
        ));

        assert_eq!(
            epoch,
            device_b
                .group_epoch(
                    "account-b".to_owned(),
                    "device-b".to_owned(),
                    group_id.clone()
                )
                .expect("epoch"),
            "a refused Commit leaves the durable epoch unchanged"
        );
        assert_eq!(
            before,
            fingerprint_of(&device_b, "account-b", "device-b", &group_id)
        );
    }

    #[test]
    fn update_path_and_add_remove_commits_this_client_produces_are_applied_by_a_member() {
        let (owner, _owner_bridge, device_b, device_c_bridge, group_id) =
            owner_with_joined_device_b();
        let apply_on_b = |staged: ParsedGroupResult| {
            owner
                .commit_group(
                    staged.operation_id,
                    i64::try_from(staged.epoch).expect("epoch"),
                    staged.commit_hash.clone(),
                )
                .expect("owner merges its own Commit");
            device_b.process_existing_group_commit(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                i64::try_from(staged.epoch).expect("epoch"),
                staged.commit,
                staged.commit_hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
        };

        apply_on_b(parse_group_result(
            &owner
                .self_update_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                )
                .expect("owner self-update"),
        ))
        .expect("an update-path Commit passes inspection");
        let fresh_c = provisioned_key_package(&device_c_bridge, "account-b", "device-c");
        apply_on_b(parse_group_result(
            &owner
                .readd_fork_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[fresh_c]),
                )
                .expect("owner stages an Add+Remove readd"),
        ))
        .expect("an Add+Remove Commit passes inspection");
        assert_eq!(
            fingerprint_of(&owner, "account-a", "device-a", &group_id),
            fingerprint_of(&device_b, "account-b", "device-b", &group_id),
            "the member applied both Commits into the owner's state"
        );
    }

    #[test]
    fn a_group_grown_past_64_leaves_still_commits_within_the_150_leaf_ceiling() {
        let owner_bridge = Arc::new(MemoryBridge::default());
        let owner = MlsNativeOutgoingProcessor::new(owner_bridge.clone(), "device-a".to_owned())
            .expect("owner processor");
        owner
            .provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "leaf-cap-test".to_owned(),
            )
            .expect("provision owner");
        let group_id = vec![13; 16];
        let packages = |range: std::ops::Range<usize>| {
            range
                .map(|index| {
                    provisioned_key_package(
                        &Arc::new(MemoryBridge::default()),
                        "account-b",
                        &format!("device-{index}"),
                    )
                })
                .collect::<Vec<_>>()
        };
        // Two Commits stay inside the DS's 64-package batch; together they pass 64 leaves.
        for batch in [packages(0..40), packages(40..70)] {
            let added = parse_group_result(
                &owner
                    .ensure_group(
                        "account-a".to_owned(),
                        "device-a".to_owned(),
                        group_id.clone(),
                        key_package_batch_of(&batch),
                    )
                    .expect("stage an Add batch"),
            );
            owner
                .commit_group(
                    added.operation_id,
                    i64::try_from(added.epoch).expect("epoch"),
                    added.commit_hash,
                )
                .expect("merge the Add batch");
        }
        let (epoch, members, _) = load_members(&owner_bridge, &group_id);
        assert_eq!(71, members.len(), "owner plus 70 added devices");
        assert_eq!(2, epoch);
        let updated = owner
            .self_update_group("account-a".to_owned(), "device-a".to_owned(), group_id)
            .expect("a 71-leaf group still produces a committed-leaf projection");
        assert_eq!(4, updated[1]);
    }

    #[test]
    fn a_welcome_carrying_a_forged_leaf_is_refused_before_any_group_state_exists() {
        let owner_bridge = Arc::new(MemoryBridge::default());
        let device_b_bridge = Arc::new(MemoryBridge::default());
        let owner = MlsNativeOutgoingProcessor::new(owner_bridge.clone(), "device-a".to_owned())
            .expect("owner processor");
        owner
            .provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "welcome-inspection".to_owned(),
            )
            .expect("provision owner");
        let group_id = vec![14; 16];
        owner
            .ensure_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id.clone(),
                vec![0, 0, 0, 0],
            )
            .expect("owner-only bootstrap");
        let genuine_b = KeyPackageIn::tls_deserialize_exact(&provisioned_key_package(
            &device_b_bridge,
            "account-b",
            "device-b",
        ))
        .expect("decode")
        .validate(&RustCrypto::default(), ProtocolVersion::Mls10)
        .expect("valid package");
        let invite = |packages: Vec<KeyPackage>| {
            with_owner_copy(&owner_bridge, &group_id, |group, provider, signer| {
                let (commit, welcome, _) = group
                    .add_members(provider, signer, &packages)
                    .expect("rogue Add bypassing native policy");
                group
                    .merge_pending_commit(provider)
                    .expect("merge on the copy");
                (
                    commit.tls_serialize_detached().expect("commit"),
                    welcome.tls_serialize_detached().expect("welcome"),
                    group
                        .export_ratchet_tree()
                        .tls_serialize_detached()
                        .expect("tree"),
                )
            })
        };
        let device_b = MlsNativeOutgoingProcessor::new(device_b_bridge, "device-b".to_owned())
            .expect("device-b processor");
        let join = |(commit, welcome, tree): (Vec<u8>, Vec<u8>, Vec<u8>)| {
            let hash = sha2::Sha256::digest(&commit).to_vec();
            device_b.join_group(
                "account-b".to_owned(),
                "device-b".to_owned(),
                group_id.clone(),
                welcome,
                tree,
                1,
                commit,
                hash,
                "account-a".to_owned(),
                "device-a".to_owned(),
            )
        };

        assert!(matches!(
            join(invite(vec![
                genuine_b.clone(),
                forged_key_package("account-b", "device-c")
            ])),
            Err(MlsNativeOutgoingError::MessageInvalid)
        ));
        assert!(
            matches!(
                device_b.group_epoch(
                    "account-b".to_owned(),
                    "device-b".to_owned(),
                    group_id.clone()
                ),
                Err(MlsNativeOutgoingError::GroupStateMissing)
            ),
            "a refused Welcome leaves no group behind"
        );

        join(invite(vec![genuine_b])).expect("the same invitation without the forged leaf joins");
        assert_eq!(
            1,
            device_b
                .group_epoch("account-b".to_owned(), "device-b".to_owned(), group_id)
                .expect("joined epoch")
        );
    }

    #[test]
    fn fork_readd_refuses_self_unknown_duplicate_and_empty_partitions() {
        let (processor, owner_bridge, device_b_bridge, _device_c_bridge, group_id) =
            three_device_group();
        let stranger_bridge = Arc::new(MemoryBridge::default());
        let stranger = provisioned_key_package(&stranger_bridge, "account-c", "device-z");
        let fresh_b = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let fresh_b_again = provisioned_key_package(&device_b_bridge, "account-b", "device-b");
        let readd = |batch: Vec<u8>| {
            processor.readd_fork_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id.clone(),
                batch,
            )
        };

        assert!(matches!(
            readd(key_package_batch_of(&[stranger])),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            readd(key_package_batch_of(&[fresh_b, fresh_b_again])),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(matches!(
            readd(vec![0, 0, 0, 0]),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        let own_package = provisioned_key_package(&owner_bridge, "account-a", "device-a");
        assert!(matches!(
            readd(key_package_batch_of(&[own_package])),
            Err(MlsNativeOutgoingError::InvalidInput)
        ));
        assert!(
            processor
                .readd_fork_group(
                    "account-a".to_owned(),
                    "device-a".to_owned(),
                    group_id.clone(),
                    key_package_batch_of(&[provisioned_key_package(
                        &device_b_bridge,
                        "account-b",
                        "device-b"
                    )]),
                )
                .is_ok(),
            "refusals release the group reservation and stage nothing"
        );
    }

    #[test]
    fn outgoing_and_lifecycle_boundaries_map_a_panic_to_a_payload_free_error() {
        let outgoing: Result<(), MlsNativeOutgoingError> =
            outgoing_boundary(|| panic!("synthetic outgoing panic with secret-ish text"));
        assert!(matches!(
            outgoing,
            Err(MlsNativeOutgoingError::InternalFailure)
        ));
        let lifecycle: Result<(), MlsNativeOutgoingError> =
            crate::lifecycle::lifecycle_boundary_for_test(|| panic!("synthetic lifecycle panic"));
        assert!(matches!(
            lifecycle,
            Err(MlsNativeOutgoingError::InternalFailure)
        ));
    }

    /// A storage callback that panics, standing in for any native fault behind an export.
    #[derive(Debug, Default)]
    struct PanickingBridge;

    impl MlsStorageBackendBridge for PanickingBridge {
        fn read(&self, _: Vec<u8>, _: Vec<u8>) -> Result<Option<Vec<u8>>, MlsStorageBridgeError> {
            panic!("storage fault")
        }
        fn read_list(&self, _: Vec<u8>, _: Vec<u8>) -> Result<Vec<Vec<u8>>, MlsStorageBridgeError> {
            panic!("storage fault")
        }
        fn write(&self, _: Vec<u8>, _: Vec<u8>, _: Vec<u8>) -> Result<(), MlsStorageBridgeError> {
            panic!("storage fault")
        }
        fn append(&self, _: Vec<u8>, _: Vec<u8>, _: Vec<u8>) -> Result<(), MlsStorageBridgeError> {
            panic!("storage fault")
        }
        fn delete(&self, _: Vec<u8>, _: Vec<u8>) -> Result<(), MlsStorageBridgeError> {
            panic!("storage fault")
        }
        fn delete_list(
            &self,
            _: Vec<u8>,
            _: Vec<u8>,
            _: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            panic!("storage fault")
        }
    }

    #[test]
    fn a_panic_behind_real_exports_surfaces_as_a_typed_error() {
        let processor =
            MlsNativeOutgoingProcessor::new(Arc::new(PanickingBridge), "device-a".to_owned())
                .expect("constructing does not touch storage");
        let group_id = vec![3; 16];
        let calls: Vec<Result<Vec<u8>, MlsNativeOutgoingError>> = vec![
            processor.provision_device(
                "account-a".to_owned(),
                "device-a".to_owned(),
                1,
                "panic-test".to_owned(),
            ),
            processor.ensure_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id.clone(),
                vec![0, 0, 0, 0],
            ),
            processor.readd_fork_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id.clone(),
                vec![0, 0, 0, 0],
            ),
            processor.reboot_fork_group(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id.clone(),
                vec![4; 16],
                vec![0, 0, 0, 0],
            ),
            processor.group_epoch_authenticator_fingerprint(
                "account-a".to_owned(),
                "device-a".to_owned(),
                group_id,
            ),
        ];
        for result in calls {
            assert!(
                matches!(result, Err(MlsNativeOutgoingError::InternalFailure)),
                "a native panic must never unwind into the host runtime"
            );
        }
        assert!(matches!(
            processor.discard_group("missing-operation".to_owned()),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
    }

    #[test]
    fn self_update_is_staged_and_cadence_advances_only_after_exact_ds_receipt() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let account_id = "account-a".to_owned();
        let device_id = "device-a".to_owned();
        let group_id = vec![7; 16];
        processor
            .provision_device(
                account_id.clone(),
                device_id.clone(),
                1,
                "self-update-test-challenge".to_owned(),
            )
            .expect("provision the owner credential");
        processor
            .ensure_group(
                account_id.clone(),
                device_id.clone(),
                group_id.clone(),
                vec![0, 0, 0, 0],
            )
            .expect("persist owner-only bootstrap");
        assert_eq!(
            0,
            processor
                .self_update_count(account_id.clone(), device_id.clone(), group_id.clone())
                .expect("read initial cadence count")
        );
        let initial_authenticator_fingerprint = processor
            .group_epoch_authenticator_fingerprint(
                account_id.clone(),
                device_id.clone(),
                group_id.clone(),
            )
            .expect("read initial epoch authenticator fingerprint");
        assert_eq!(32, initial_authenticator_fingerprint.len());

        let encoded = processor
            .self_update_group(account_id.clone(), device_id.clone(), group_id.clone())
            .expect("stage forced self-update");
        assert_eq!(4, encoded[1], "wire kind identifies a self-update");
        let epoch = u64::from_be_bytes(encoded[2..10].try_into().expect("epoch bytes"));
        let mut offset = 10;
        let mut take_frame = || {
            let length = u32::from_be_bytes(
                encoded[offset..offset + 4]
                    .try_into()
                    .expect("frame length"),
            ) as usize;
            offset += 4;
            let value = encoded[offset..offset + length].to_vec();
            offset += length;
            value
        };
        let operation_id = String::from_utf8(take_frame()).expect("operation id");
        let commit = take_frame();
        let commit_hash = take_frame();
        assert!(!commit.is_empty());
        assert_eq!(32, commit_hash.len());
        assert_eq!(
            0,
            processor
                .group_epoch(account_id.clone(), device_id.clone(), group_id.clone())
                .expect("durable epoch unchanged")
        );
        assert!(matches!(
            processor.group_epoch_authenticator_fingerprint(
                account_id.clone(),
                device_id.clone(),
                group_id.clone()
            ),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert_eq!(
            None,
            bridge
                .read(
                    crate::lifecycle::SELF_UPDATE_CADENCE_LABEL.to_vec(),
                    group_id.clone()
                )
                .expect("unaccepted cadence row remains absent")
        );
        assert!(matches!(
            processor.commit_group(operation_id.clone(), epoch as i64, vec![0; 32]),
            Err(MlsNativeOutgoingError::WrongGroup)
        ));
        assert_eq!(
            None,
            bridge
                .read(
                    crate::lifecycle::SELF_UPDATE_CADENCE_LABEL.to_vec(),
                    group_id.clone()
                )
                .expect("wrong receipt leaves cadence row absent")
        );
        processor
            .commit_group(operation_id, epoch as i64, commit_hash.clone())
            .expect("exact DS receipt flushes the staged update");
        assert_eq!(
            1,
            processor
                .group_epoch(account_id.clone(), device_id.clone(), group_id.clone())
                .expect("updated durable epoch")
        );
        let updated_authenticator_fingerprint = processor
            .group_epoch_authenticator_fingerprint(
                account_id.clone(),
                device_id.clone(),
                group_id.clone(),
            )
            .expect("read updated epoch authenticator fingerprint");
        assert_eq!(32, updated_authenticator_fingerprint.len());
        assert_ne!(
            initial_authenticator_fingerprint, updated_authenticator_fingerprint,
            "accepted self-update changes the epoch authenticator"
        );
        let echo_bytes = processor
            .sign_group_state_echo(
                account_id.clone(),
                device_id.clone(),
                group_id.clone(),
                epoch as i64,
                1,
                commit_hash.clone(),
            )
            .expect("sign state echo only after the accepted commit is durable");
        let echo = crate::group_state_echo::decode(&echo_bytes).expect("decode signed state echo");
        assert_eq!(
            updated_authenticator_fingerprint,
            echo.epoch_authenticator_fingerprint
        );
        assert!(processor
            .verify_group_state_echo(
                group_id.clone(),
                account_id.clone(),
                device_id.clone(),
                epoch as i64,
                1,
                commit_hash.clone(),
                updated_authenticator_fingerprint.clone(),
                crate::group_state_echo::signing_key_fingerprint(&echo.signer_public_key),
                echo_bytes.clone(),
            )
            .expect("verify pinned state echo"));
        assert!(!processor
            .verify_group_state_echo(
                group_id.clone(),
                account_id.clone(),
                device_id.clone(),
                epoch as i64 + 1,
                1,
                commit_hash,
                updated_authenticator_fingerprint,
                crate::group_state_echo::signing_key_fingerprint(&echo.signer_public_key),
                echo_bytes,
            )
            .expect("mismatched epoch is an ordinary verification refusal"));
        assert_eq!(
            1,
            processor
                .self_update_count(account_id, device_id, group_id)
                .expect("accepted update advances cadence exactly once")
        );
    }

    #[test]
    fn partial_membership_flush_blocks_retry_discard_and_same_processor_reuse() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let account = "account-a".to_owned();
        let device = "device-a".to_owned();
        let group = vec![9; 16];
        processor
            .provision_device(
                account.clone(),
                device.clone(),
                1,
                "partial-flush".to_owned(),
            )
            .expect("provision");
        processor
            .ensure_group(
                account.clone(),
                device.clone(),
                group.clone(),
                vec![0, 0, 0, 0],
            )
            .expect("bootstrap");
        let encoded = processor
            .self_update_group(account.clone(), device.clone(), group.clone())
            .expect("stage update");
        let epoch = u64::from_be_bytes(encoded[2..10].try_into().expect("epoch"));
        let mut offset = 10;
        let mut take_frame = || {
            let length = u32::from_be_bytes(encoded[offset..offset + 4].try_into().expect("length"))
                as usize;
            offset += 4;
            let value = encoded[offset..offset + length].to_vec();
            offset += length;
            value
        };
        let operation = String::from_utf8(take_frame()).expect("operation");
        let _commit = take_frame();
        let hash = take_frame();
        // A wrong receipt refuses before merge, and does not poison a valid subsequent call.
        assert!(matches!(
            processor.commit_group(operation.clone(), epoch as i64, vec![0; 32]),
            Err(MlsNativeOutgoingError::WrongGroup)
        ));
        bridge.fail_after_next_delete.store(true, Ordering::SeqCst);
        assert!(matches!(
            processor.commit_group(operation.clone(), epoch as i64, hash.clone()),
            Err(MlsNativeOutgoingError::ProviderUnavailable)
        ));
        let deletes_after_failure = bridge.delete_calls.load(Ordering::SeqCst);
        assert!(
            !bridge.fail_after_next_delete.load(Ordering::SeqCst),
            "fault occurred after a delete"
        );
        // The bridge is healthy again, but replaying a partly applied batch is not safe.
        assert!(matches!(
            processor.commit_group(operation.clone(), epoch as i64, hash),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert_eq!(
            bridge.delete_calls.load(Ordering::SeqCst),
            deletes_after_failure
        );
        assert!(matches!(
            processor.discard_group(operation),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert!(matches!(
            processor.self_update_group(account.clone(), device.clone(), group.clone()),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert!(matches!(
            processor.group_epoch_authenticator_fingerprint(account, device, group),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
    }

    #[test]
    fn restart_confirmation_requires_the_exact_committed_status_two_fence() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let group_id = vec![1, 2, 3];
        let committed = fence_marker(2, &[7; 32]);
        bridge
            .write(
                RECEIVE_FENCE_LABEL.to_vec(),
                receive_fence_key(&group_id),
                committed.clone(),
            )
            .expect("write committed fence");

        assert!(processor
            .confirm_application_message(group_id.clone(), committed.clone())
            .expect("confirmation read"));

        let in_progress = fence_marker(1, &[7; 32]);
        bridge
            .write(
                RECEIVE_FENCE_LABEL.to_vec(),
                receive_fence_key(&group_id),
                in_progress,
            )
            .expect("write in-progress fence");
        assert!(!processor
            .confirm_application_message(group_id.clone(), committed.clone())
            .expect("in-progress confirmation read"));

        bridge
            .write(
                RECEIVE_FENCE_LABEL.to_vec(),
                receive_fence_key(&group_id),
                fence_marker(2, &[8; 32]),
            )
            .expect("write different committed fence");
        assert!(!processor
            .confirm_application_message(group_id, committed)
            .expect("mismatched confirmation read"));
    }

    #[test]
    fn consecutive_application_messages_reuse_the_committed_fence() {
        let bridge = Arc::new(MemoryBridge::default());
        let group_id = seeded_group(&bridge);
        let processor = MlsNativeOutgoingProcessor::new(bridge, "device-a".to_owned())
            .expect("valid processor");

        let first = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-a".to_owned(),
                "device-a".to_owned(),
                "client-first".to_owned(),
                group_id.clone(),
                b"first message".to_vec(),
            )
            .expect("first message must stage");
        processor
            .commit_application_message(first.operation_id)
            .expect("first message must commit");

        // Before the warm-up fix, the first post-fence included the lazily-read signature key,
        // while this second pre-digest was taken before that read and therefore refused here.
        let second = processor
            .prepare_application_message(
                "account-a".to_owned(),
                "conversation-a".to_owned(),
                "device-a".to_owned(),
                "client-second".to_owned(),
                group_id,
                b"second message".to_vec(),
            )
            .expect("second message must stage against the exact post-fence");
        processor
            .commit_application_message(second.operation_id)
            .expect("second message must commit");
    }

    #[test]
    fn restart_confirmation_rejects_a_deleted_group() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor = MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned())
            .expect("valid processor");
        let group_id = vec![4, 5, 6];
        let committed = fence_marker(2, &[9; 32]);
        bridge
            .write(
                RECEIVE_FENCE_LABEL.to_vec(),
                receive_fence_key(&group_id),
                committed.clone(),
            )
            .expect("write committed fence");
        bridge
            .write(
                crate::receive::GROUP_DELETION_TOMBSTONE_LABEL.to_vec(),
                group_deletion_tombstone_key(&group_id),
                vec![1, 1],
            )
            .expect("write deletion tombstone");

        assert!(matches!(
            processor.confirm_application_message(group_id, committed),
            Err(MlsNativeOutgoingError::GroupUnavailable)
        ));
    }

    #[test]
    fn operation_ids_are_not_a_substitute_for_the_exact_wire_payload() {
        let context = TransportAadContext {
            account_id: "account-a",
            conversation_id: "conversation-a",
            group_id: &[1, 2, 3],
            sender_device_id: "device-a",
            client_message_id: "client-a",
            epoch: 0,
        };
        let aad = context.authenticated_data().expect("valid context");
        assert!(!aad.is_empty());
        assert_ne!(aad, b"device-a-1");
    }

    #[derive(Debug)]
    struct PrepareWriteBackend {
        inner: MemoryBridge,
        panic_after_write: bool,
    }

    impl MlsStorageBackendBridge for PrepareWriteBackend {
        fn read(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, MlsStorageBridgeError> {
            self.inner.read(label, key)
        }

        fn read_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, MlsStorageBridgeError> {
            self.inner.read_list(label, key)
        }

        fn write(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            self.inner.write(label, key, value)?;
            if self.panic_after_write {
                panic!("outgoing pre-fence callback lost after write");
            }
            Err(MlsStorageBridgeError::Unavailable)
        }

        fn append(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            self.inner.append(label, key, value)
        }

        fn delete(&self, label: Vec<u8>, key: Vec<u8>) -> Result<(), MlsStorageBridgeError> {
            self.inner.delete(label, key)
        }

        fn delete_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), MlsStorageBridgeError> {
            self.inner.delete_list(label, key, value)
        }
    }

    #[test]
    fn outgoing_prepare_rejection_before_fence_releases_reservation() {
        let backend = Arc::new(MemoryBridge::default());
        let processor = MlsNativeOutgoingProcessor::new(backend, "device-a".to_owned()).unwrap();
        let group_id = vec![1, 2, 3];
        for _ in 0..2 {
            let result: Result<(), MlsNativeOutgoingError> = processor
                .with_prepare_reservation(&group_id, |_| {
                    Err(MlsNativeOutgoingError::MessageInvalid)
                });
            assert!(matches!(
                result,
                Err(MlsNativeOutgoingError::MessageInvalid)
            ));
            assert!(!processor.active_groups.lock().unwrap().contains(&group_id));
        }
    }

    #[test]
    fn outgoing_prepare_unknown_pre_fence_write_keeps_group_blocked() {
        for panic_after_write in [false, true] {
            let backend = Arc::new(PrepareWriteBackend {
                inner: MemoryBridge::default(),
                panic_after_write,
            });
            let processor =
                MlsNativeOutgoingProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
            let host = ForeignMlsStorageBackend::new(backend.clone());
            let group_id = vec![1, 2, 3];
            let marker = fence_marker(0, &[7; 32]);
            let result: Result<(), MlsNativeOutgoingError> =
                processor.with_prepare_reservation(&group_id, |started| {
                    write_outgoing_pre_fence(
                        &host,
                        &receive_fence_key(&group_id),
                        marker.clone(),
                        started,
                    )
                });
            assert!(result.is_err());
            assert_eq!(
                backend
                    .inner
                    .read(RECEIVE_FENCE_LABEL.to_vec(), receive_fence_key(&group_id))
                    .unwrap(),
                Some(marker)
            );
            // A panic poisons the existing processor-wide prepare mutex; an ordinary error keeps
            // the group's explicit reservation. Both block the next prepare on this processor.
            let poisoned = processor.active_groups.is_poisoned();
            assert_eq!(poisoned, panic_after_write);
            let active = processor
                .active_groups
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            assert!(active.contains(&group_id));
            drop(active);
            let mut retried = false;
            let retry: Result<(), MlsNativeOutgoingError> =
                processor.with_prepare_reservation(&group_id, |_| {
                    retried = true;
                    Ok(())
                });
            if panic_after_write {
                assert!(matches!(
                    retry,
                    Err(MlsNativeOutgoingError::InternalFailure)
                ));
            } else {
                assert!(matches!(
                    retry,
                    Err(MlsNativeOutgoingError::OperationUnavailable)
                ));
            }
            assert!(!retried);
            let mut other_called = false;
            let other: Result<(), MlsNativeOutgoingError> =
                processor.with_prepare_reservation(&[9], |_| {
                    other_called = true;
                    Err(MlsNativeOutgoingError::MessageInvalid)
                });
            if panic_after_write {
                assert!(matches!(
                    other,
                    Err(MlsNativeOutgoingError::InternalFailure)
                ));
                assert!(!other_called);
            } else {
                assert!(matches!(other, Err(MlsNativeOutgoingError::MessageInvalid)));
                assert!(other_called);
            }
        }
    }

    #[test]
    fn outgoing_prepare_error_after_acknowledged_fence_keeps_reservation() {
        let backend = Arc::new(MemoryBridge::default());
        let processor =
            MlsNativeOutgoingProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
        let host = ForeignMlsStorageBackend::new(backend);
        let group_id = vec![7, 8, 9];
        let result: Result<(), MlsNativeOutgoingError> =
            processor.with_prepare_reservation(&group_id, |started| {
                write_outgoing_pre_fence(
                    &host,
                    &receive_fence_key(&group_id),
                    fence_marker(0, &[7; 32]),
                    started,
                )?;
                Err(MlsNativeOutgoingError::InternalFailure)
            });
        assert!(matches!(
            result,
            Err(MlsNativeOutgoingError::InternalFailure)
        ));
        assert!(processor.active_groups.lock().unwrap().contains(&group_id));
    }

    #[test]
    fn outbound_partial_flush_refuses_retry_and_pre_fence_restoration() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor =
            MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned()).unwrap();
        let host = Arc::new(ForeignMlsStorageBackend::new(bridge.clone()));
        let group_id = vec![1, 2, 3];
        let operation_id = "outgoing-1".to_owned();
        let fence_key = receive_fence_key(&group_id);
        let pre = fence_marker(0, &[1; 32]);
        let post = fence_marker(2, &[2; 32]);
        host.write(b"state", b"key", b"old".to_vec()).unwrap();
        host.write(RECEIVE_FENCE_LABEL, &fence_key, pre.clone())
            .unwrap();
        let storage = StagedMlsStorageBackend::new(host.clone());
        storage.write(b"state", b"key", b"new".to_vec()).unwrap();
        let progress = fence_marker(1, &storage.post_digest());
        processor.pending.lock().unwrap().insert(
            operation_id.clone(),
            StagedOutgoing {
                storage,
                group_id: group_id.clone(),
                pre_marker: pre,
                post_marker: post.clone(),
                commit_started: false,
            },
        );
        processor
            .active_groups
            .lock()
            .unwrap()
            .push(group_id.clone());
        bridge.fail_after_next_delete.store(true, Ordering::SeqCst);

        assert!(matches!(
            processor.commit_application_message(operation_id.clone()),
            Err(MlsNativeOutgoingError::ProviderUnavailable)
        ));
        assert!(
            host.read(b"state", b"key").unwrap().is_none(),
            "the delete landed before refusal"
        );
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(progress.clone())
        );
        assert!(!processor
            .confirm_application_message(group_id.clone(), post)
            .unwrap());
        let deletes = bridge.delete_calls.load(Ordering::SeqCst);
        assert!(matches!(
            processor.discard_application_message(operation_id.clone()),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert!(matches!(
            processor.commit_application_message(operation_id.clone()),
            Err(MlsNativeOutgoingError::OperationUnavailable)
        ));
        assert_eq!(bridge.delete_calls.load(Ordering::SeqCst), deletes);
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(progress)
        );
        assert!(processor
            .pending
            .lock()
            .unwrap()
            .contains_key(&operation_id));
        assert!(processor.active_groups.lock().unwrap().contains(&group_id));
    }

    #[test]
    fn outbound_unstarted_discard_and_successful_commit_remain_available() {
        let bridge = Arc::new(MemoryBridge::default());
        let processor =
            MlsNativeOutgoingProcessor::new(bridge.clone(), "device-a".to_owned()).unwrap();
        let host = Arc::new(ForeignMlsStorageBackend::new(bridge.clone()));
        let group_id = vec![4, 5, 6];
        let fence_key = receive_fence_key(&group_id);
        let pre = fence_marker(0, &[1; 32]);
        let post = fence_marker(2, &[2; 32]);
        host.write(b"state", b"key", b"old".to_vec()).unwrap();
        host.write(RECEIVE_FENCE_LABEL, &fence_key, pre.clone())
            .unwrap();
        let make_staged = || {
            let storage = StagedMlsStorageBackend::new(host.clone());
            storage.write(b"state", b"key", b"new".to_vec()).unwrap();
            StagedOutgoing {
                storage,
                group_id: group_id.clone(),
                pre_marker: pre.clone(),
                post_marker: post.clone(),
                commit_started: false,
            }
        };
        processor
            .pending
            .lock()
            .unwrap()
            .insert("discard".to_owned(), make_staged());
        processor
            .active_groups
            .lock()
            .unwrap()
            .push(group_id.clone());
        let newer = fence_marker(1, &[9; 32]);
        host.write(RECEIVE_FENCE_LABEL, &fence_key, newer.clone())
            .unwrap();
        assert!(matches!(
            processor.discard_application_message("discard".to_owned()),
            Err(MlsNativeOutgoingError::ProviderUnavailable)
        ));
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(newer)
        );
        assert!(processor.pending.lock().unwrap().contains_key("discard"));
        assert!(processor.active_groups.lock().unwrap().contains(&group_id));
        host.delete(RECEIVE_FENCE_LABEL, &fence_key).unwrap();
        assert!(matches!(
            processor.discard_application_message("discard".to_owned()),
            Err(MlsNativeOutgoingError::ProviderUnavailable)
        ));
        host.write(RECEIVE_FENCE_LABEL, &fence_key, pre.clone())
            .unwrap();
        host.write(
            crate::receive::GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&group_id),
            vec![1, 1],
        )
        .unwrap();
        assert!(matches!(
            processor.discard_application_message("discard".to_owned()),
            Err(MlsNativeOutgoingError::GroupUnavailable)
        ));
        host.delete(
            crate::receive::GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&group_id),
        )
        .unwrap();
        let writes = bridge.write_calls.load(Ordering::SeqCst);
        processor
            .discard_application_message("discard".to_owned())
            .unwrap();
        assert_eq!(bridge.write_calls.load(Ordering::SeqCst), writes);
        assert_eq!(host.read(b"state", b"key").unwrap(), Some(b"old".to_vec()));
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(pre.clone())
        );
        assert!(!processor.active_groups.lock().unwrap().contains(&group_id));
        processor
            .pending
            .lock()
            .unwrap()
            .insert("commit".to_owned(), make_staged());
        processor
            .active_groups
            .lock()
            .unwrap()
            .push(group_id.clone());
        processor
            .commit_application_message("commit".to_owned())
            .unwrap();
        assert_eq!(host.read(b"state", b"key").unwrap(), Some(b"new".to_vec()));
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(post.clone())
        );
        assert!(processor
            .confirm_application_message(group_id.clone(), post)
            .unwrap());
        assert!(!processor.active_groups.lock().unwrap().contains(&group_id));
    }
}
