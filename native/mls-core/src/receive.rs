//! Native OpenMLS receive processing over the authenticated mobile storage bridge.
//!
//! The operation is two-phase. `prepare_application_message` runs OpenMLS against an in-memory
//! staging view of the authenticated provider and returns the candidate plaintext/post-state plus
//! digests. Kotlin persists its durable receive journal before `commit_application_message` flushes
//! staged provider writes. A pre-state observation alone cannot exclude another in-flight writer;
//! an observed in-progress marker blocks recovery. These markers do not serialize other processes.
//! A cross-process durable fence and atomic flush remain unimplemented.

use crate::operational_policy::MlsOperationalConfig;
use crate::storage::{
    ForeignMlsStorageBackend, MlsStorageBackend, MlsStorageBackendBridge, MlsStorageProvider,
};
use openmls::prelude::{MlsGroup, MlsMessageIn, ProcessedMessageContent, ProtocolMessage};
use openmls_rust_crypto::RustCrypto;
use openmls_traits::OpenMlsProvider as TraitsOpenMlsProvider;
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fmt;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use tls_codec::Deserialize as _;

const MAX_DEVICE_ID_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const MAX_MESSAGE_BYTES: usize = 4 * 1024 * 1024;
const PROVIDER_STORAGE_VERSION: [u8; 2] = [0, 1];

/// The label/key used for the durable receive fence. The Kotlin recovery callback reads this exact
/// protected record rather than treating an absent native provider as an empty journal.
pub const RECEIVE_FENCE_LABEL: &[u8] = b"MetoChatReceiveFence";

/// A protected negative record that survives group-state deletion. A stale directory or Realtime
/// snapshot may still mention the conversation, but it cannot make this GroupId usable again.
pub const GROUP_DELETION_TOMBSTONE_LABEL: &[u8] = b"MetoChatGroupDeletionTombstone";
const GROUP_DELETION_TOMBSTONE_VERSION: u8 = 1;
const GROUP_DELETION_TOMBSTONE_DELETED: u8 = 1;

/// Builds the provider-versioned fence key for the opaque GroupId.
pub fn receive_fence_key(group_id: &[u8]) -> Vec<u8> {
    let mut key = Vec::with_capacity(group_id.len() + PROVIDER_STORAGE_VERSION.len());
    key.extend_from_slice(group_id);
    key.extend_from_slice(&PROVIDER_STORAGE_VERSION);
    key
}

/// Builds the provider-versioned key for the protected deletion tombstone.
pub fn group_deletion_tombstone_key(group_id: &[u8]) -> Vec<u8> {
    receive_fence_key(group_id)
}

/// Payload-free errors returned by native receive processing. No OpenMLS/provider error text,
/// ciphertext, plaintext, or key material is allowed to cross the mobile boundary.
#[derive(Debug, uniffi::Error)]
pub enum MlsNativeReceiveError {
    InvalidInput,
    ProviderUnavailable,
    GroupUnavailable,
    MessageInvalid,
    UnsupportedContent,
    OperationUnavailable,
    InternalFailure,
}

impl fmt::Display for MlsNativeReceiveError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        let code = match self {
            Self::InvalidInput => "invalid_input",
            Self::ProviderUnavailable => "provider_unavailable",
            Self::GroupUnavailable => "group_unavailable",
            Self::MessageInvalid => "message_invalid",
            Self::UnsupportedContent => "unsupported_content",
            Self::OperationUnavailable => "operation_unavailable",
            Self::InternalFailure => "internal_failure",
        };
        formatter.write_str(code)
    }
}

impl std::error::Error for MlsNativeReceiveError {}

/// One staged, authenticated application message produced by OpenMLS.
///
/// `serialized_group_state` is the opaque application checkpoint for the provider fence, not a
/// second OpenMLS snapshot. The complete provider mutation remains in the staged provider and is
/// represented by the authenticated pre/post fence records; callers must not release [plaintext]
/// until the Kotlin journal/coordinator has accepted the corresponding canonical event and dedupe
/// marker.
#[derive(uniffi::Record)]
pub struct MlsNativeReceiveResult {
    pub operation_id: String,
    pub plaintext: Vec<u8>,
    pub authenticated_data: Vec<u8>,
    /// OpenMLS exposes an unsigned epoch; the FFI uses a Kotlin-compatible signed 64-bit value.
    pub epoch: i64,
    pub serialized_group_state: Vec<u8>,
    pub pre_state_digest: Vec<u8>,
    pub post_state_digest: Vec<u8>,
    pub content_digest: Vec<u8>,
}

struct StagedReceive {
    storage: StagedMlsStorageBackend,
    group_id: Vec<u8>,
    pre_marker: Vec<u8>,
    post_marker: Vec<u8>,
    // Once a host commit is attempted, its outcome may be partial even when it reports failure.
    // This is process-local; it does not replace durable recovery or a cross-instance fence.
    commit_started: bool,
}

impl Drop for StagedReceive {
    fn drop(&mut self) {
        self.group_id.fill(0);
        self.pre_marker.fill(0);
        self.post_marker.fill(0);
    }
}

/// Opaque OpenMLS receive processor bound to one authenticated installation device.
#[derive(uniffi::Object)]
pub struct MlsNativeReceiveProcessor {
    backend: Arc<dyn MlsStorageBackendBridge>,
    bound_device_id: String,
    pending: Mutex<HashMap<String, StagedReceive>>,
    active_groups: Mutex<BTreeSet<Vec<u8>>>,
    next_operation: AtomicU64,
    operational_policy: MlsOperationalConfig,
}

#[uniffi::export]
impl MlsNativeReceiveProcessor {
    /// Creates a processor over the caller's owner-bound protected storage callback.
    #[uniffi::constructor]
    pub fn new(
        backend: Arc<dyn MlsStorageBackendBridge>,
        bound_device_id: String,
    ) -> Result<Arc<Self>, MlsNativeReceiveError> {
        receive_boundary(|| {
            let device_bytes = bound_device_id.as_bytes();
            if device_bytes.is_empty() || device_bytes.len() > MAX_DEVICE_ID_BYTES {
                return Err(MlsNativeReceiveError::InvalidInput);
            }
            Ok(Arc::new(Self {
                backend,
                bound_device_id,
                pending: Mutex::new(HashMap::new()),
                active_groups: Mutex::new(BTreeSet::new()),
                next_operation: AtomicU64::new(1),
                operational_policy: MlsOperationalConfig::approved(),
            }))
        })
    }

    /// Processes one serialized MLS application message against a staged provider view.
    ///
    /// No OpenMLS provider write reaches the host during this call. The caller must persist the
    /// returned pre/post digests in the durable receive journal before calling
    /// [Self::commit_application_message].
    pub fn prepare_application_message(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
        serialized_message: Vec<u8>,
    ) -> Result<MlsNativeReceiveResult, MlsNativeReceiveError> {
        receive_boundary(|| {
            self.with_prepare_reservation(
                &local_device_id,
                &group_id,
                &serialized_message,
                |pre_fence_write_started| {
                    self.prepare_inner(
                        group_id.clone(),
                        &serialized_message,
                        pre_fence_write_started,
                    )
                },
            )
        })
    }

    /// Flushes one staged provider operation after the Kotlin journal is durable.
    ///
    /// An in-progress fence is written before flushing. If a host process dies during the flush,
    /// startup recovery sees neither the pre nor post digest and keeps the journal blocked instead
    /// of reprocessing the ciphertext.
    pub fn commit_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeReceiveError> {
        // Claim and mark before any host callback. A callback can take effect and then fail;
        // replaying the batch or restoring the pre-marker would misrepresent partial state.
        let staged = {
            let mut pending = self
                .pending
                .lock()
                .map_err(|_| MlsNativeReceiveError::InternalFailure)?;
            let candidate = pending
                .get_mut(&operation_id)
                .ok_or(MlsNativeReceiveError::OperationUnavailable)?;
            if candidate.commit_started {
                return Err(MlsNativeReceiveError::OperationUnavailable);
            }
            candidate.commit_started = true;
            pending
                .remove(&operation_id)
                .ok_or(MlsNativeReceiveError::OperationUnavailable)?
        };
        let group_id = staged.group_id.clone();
        let result = receive_boundary(|| self.commit_staged(&staged));
        if result.is_ok() {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(&group_id);
            }
        } else {
            // Retain the reservation, but do not retry or discard this potentially partial flush.
            // The volatile flag cannot protect against process recreation or another processor.
            self.restore_pending(operation_id, staged);
        }
        result
    }

    /// Deletes past-epoch message secrets for one authenticated group.
    ///
    /// This is deliberately a native group operation: the provider callback is supplied by the
    /// authenticated owner/device boundary, and OpenMLS selects/deletes its own message-secret
    /// records. The operation is bounded twice: the approved `MaxEpochs(5)` policy is configured
    /// on group creation/join, while this pass removes records older than seven days and retains
    /// at most the same five past epochs. A missing/corrupt group fails closed and never falls back
    /// to a Kotlin-side enumeration or an alternate store.
    pub fn delete_past_epoch_secrets(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<(), MlsNativeReceiveError> {
        let mut claimed_group = false;
        let result = receive_boundary(|| {
            validate_group_maintenance_input(&self.bound_device_id, &local_device_id, &group_id)?;
            let reserved = self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeReceiveError::InternalFailure)?
                .insert(group_id.clone());
            if !reserved {
                return Err(MlsNativeReceiveError::OperationUnavailable);
            }
            claimed_group = true;
            self.delete_past_epoch_secrets_inner(group_id.clone())
        });
        if result.is_err() && claimed_group {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(&group_id);
            }
        }
        if result.is_ok() {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(&group_id);
            }
        }
        result
    }

    /// Hard-deletes all OpenMLS records addressed by one group through the authenticated provider.
    ///
    /// The tombstone is written first and is deliberately not part of [MlsGroup::delete]. This
    /// ordering makes a provider failure fail closed: an old directory/realtime row can be cached,
    /// but a later native receive will still refuse the retired GroupId rather than recreating or
    /// accepting state from the stale snapshot.
    pub fn delete_group_state(
        &self,
        local_device_id: String,
        group_id: Vec<u8>,
    ) -> Result<(), MlsNativeReceiveError> {
        let mut claimed_group = false;
        let result = receive_boundary(|| {
            validate_group_maintenance_input(&self.bound_device_id, &local_device_id, &group_id)?;
            // Fence before contending with an in-flight receive. If a prepared operation already
            // owns the group, its later commit also observes this tombstone and cannot flush stale
            // state after this deletion request.
            self.write_group_deletion_tombstone(&group_id)?;
            let reserved = self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeReceiveError::InternalFailure)?
                .insert(group_id.clone());
            if !reserved {
                return Err(MlsNativeReceiveError::OperationUnavailable);
            }
            claimed_group = true;
            self.delete_group_state_inner(group_id.clone())
        });
        if claimed_group {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(&group_id);
            }
        }
        result
    }

    /// Discards an unstarted operation only if its pre-fence is still observed and the group is
    /// not tombstoned. This is a point-in-time check, not an exclusive lock against other writers.
    pub fn discard_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeReceiveError> {
        let staged = {
            let mut pending = self
                .pending
                .lock()
                .map_err(|_| MlsNativeReceiveError::InternalFailure)?;
            let candidate = pending
                .get(&operation_id)
                .ok_or(MlsNativeReceiveError::OperationUnavailable)?;
            if candidate.commit_started {
                return Err(MlsNativeReceiveError::OperationUnavailable);
            }
            pending
                .remove(&operation_id)
                .ok_or(MlsNativeReceiveError::OperationUnavailable)?
        };
        let group_id = staged.group_id.clone();
        let result = receive_boundary(|| self.discard_staged(&staged));
        if result.is_ok() {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(&group_id);
            }
        } else {
            self.restore_pending(operation_id, staged);
        }
        result
    }
}

impl MlsNativeReceiveProcessor {
    // The callback is private and runs synchronously while the group reservation is held. Once the
    // pre-fence host write starts, even an error or panic may follow a durable write.
    fn with_prepare_reservation<T>(
        &self,
        local_device_id: &str,
        group_id: &[u8],
        serialized_message: &[u8],
        prepare: impl FnOnce(&mut bool) -> Result<T, MlsNativeReceiveError>,
    ) -> Result<T, MlsNativeReceiveError> {
        let mut claimed_group = false;
        let mut pre_fence_write_started = false;
        let result = receive_boundary(|| {
            validate_receive_input(
                &self.bound_device_id,
                local_device_id,
                group_id,
                serialized_message,
            )?;
            let reserved = self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeReceiveError::InternalFailure)?
                .insert(group_id.to_vec());
            if !reserved {
                return Err(MlsNativeReceiveError::OperationUnavailable);
            }
            claimed_group = true;
            prepare(&mut pre_fence_write_started)
        });
        if result.is_err() && claimed_group && !pre_fence_write_started {
            if let Ok(mut active) = self.active_groups.lock() {
                active.remove(group_id);
            }
        }
        result
    }

    fn commit_staged(&self, staged: &StagedReceive) -> Result<(), MlsNativeReceiveError> {
        let host = staged.storage.host();
        if group_is_deleted(host, &group_deletion_tombstone_key(&staged.group_id))? {
            return Err(MlsNativeReceiveError::GroupUnavailable);
        }
        let fence_key = receive_fence_key(&staged.group_id);
        host.write(
            RECEIVE_FENCE_LABEL,
            &fence_key,
            fence_marker(1, &staged.storage.post_digest()),
        )
        .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        staged
            .storage
            .flush()
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        host.write(RECEIVE_FENCE_LABEL, &fence_key, staged.post_marker.clone())
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)
    }

    fn discard_staged(&self, staged: &StagedReceive) -> Result<(), MlsNativeReceiveError> {
        validate_discard_pre_fence(staged.storage.host(), &staged.group_id, &staged.pre_marker)
    }

    fn restore_pending(&self, operation_id: String, staged: StagedReceive) {
        if let Ok(mut pending) = self.pending.lock() {
            pending.insert(operation_id, staged);
        }
    }

    fn delete_past_epoch_secrets_inner(
        &self,
        group_id: Vec<u8>,
    ) -> Result<(), MlsNativeReceiveError> {
        let host = ForeignMlsStorageBackend::new(self.backend.clone());
        if group_is_deleted(&host, &group_deletion_tombstone_key(&group_id))? {
            return Err(MlsNativeReceiveError::GroupUnavailable);
        }
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(host),
        };
        let openmls_group_id = openmls::prelude::GroupId::from_slice(&group_id);
        let mut group = MlsGroup::load(provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?
            .ok_or(MlsNativeReceiveError::GroupUnavailable)?;
        if group.past_epoch_deletion_policy()
            != self.operational_policy.past_epoch_deletion_policy()
        {
            group
                .set_past_epoch_deletion_policy(
                    &provider,
                    self.operational_policy.past_epoch_deletion_policy().clone(),
                )
                .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        }
        group
            .delete_past_epoch_secrets(&provider, self.operational_policy.past_epoch_cleanup())
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)
    }

    fn write_group_deletion_tombstone(&self, group_id: &[u8]) -> Result<(), MlsNativeReceiveError> {
        let host = ForeignMlsStorageBackend::new(self.backend.clone());
        let key = group_deletion_tombstone_key(group_id);
        host.write(GROUP_DELETION_TOMBSTONE_LABEL, &key, deletion_tombstone())
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        // Treat a successful callback write as insufficient until the protected provider can read
        // back the exact marker. This keeps a partial/ambiguous host mutation fail-closed before
        // OpenMLS deletion begins.
        if !group_is_deleted(&host, &key)? {
            return Err(MlsNativeReceiveError::ProviderUnavailable);
        }
        Ok(())
    }

    fn delete_group_state_inner(&self, group_id: Vec<u8>) -> Result<(), MlsNativeReceiveError> {
        let host = ForeignMlsStorageBackend::new(self.backend.clone());
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(host),
        };
        let openmls_group_id = openmls::prelude::GroupId::from_slice(&group_id);
        if let Some(mut group) = MlsGroup::load(provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?
        {
            group
                .delete(provider.storage())
                .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        }

        // The receive fence is not an OpenMLS record, so MlsGroup::delete does not know about it.
        // Remove it only after the provider's group deletion has completed; the negative tombstone
        // above remains as the durable authority against a stale snapshot.
        let fence_host = ForeignMlsStorageBackend::new(self.backend.clone());
        fence_host
            .delete(RECEIVE_FENCE_LABEL, &receive_fence_key(&group_id))
            .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)
    }

    fn prepare_inner(
        &self,
        group_id: Vec<u8>,
        serialized_message: &[u8],
        pre_fence_write_started: &mut bool,
    ) -> Result<MlsNativeReceiveResult, MlsNativeReceiveError> {
        crate::native_mls_diag("receive.prepare.begin");
        let host = Arc::new(ForeignMlsStorageBackend::new(self.backend.clone()));
        let deletion_key = group_deletion_tombstone_key(&group_id);
        crate::native_mls_diag("receive.group-deletion.read.begin");
        if group_is_deleted(host.as_ref(), &deletion_key)? {
            crate::native_mls_diag("receive.group-deletion.present");
            return Err(MlsNativeReceiveError::GroupUnavailable);
        }
        crate::native_mls_diag("receive.group-deletion.absent");
        let fence_key = receive_fence_key(&group_id);
        crate::native_mls_diag("receive.fence.validate.begin");
        let existing_fence = validate_existing_fence(host.as_ref(), &fence_key)?;
        crate::native_mls_diag("receive.fence.validate.ok");
        let staged = StagedMlsStorageBackend::new(host.clone());
        let provider = NativeOpenMlsProvider {
            crypto: RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let openmls_group_id = openmls::prelude::GroupId::from_slice(&group_id);
        crate::native_mls_diag("receive.group-load.begin");
        let mut group = match MlsGroup::load(provider.storage(), &openmls_group_id) {
            Ok(Some(group)) => {
                crate::native_mls_diag("receive.group-load.ok");
                group
            }
            Ok(None) => {
                crate::native_mls_diag("receive.group-load.missing");
                return Err(MlsNativeReceiveError::GroupUnavailable);
            }
            Err(_) => {
                crate::native_mls_diag("receive.group-load.failed");
                return Err(MlsNativeReceiveError::ProviderUnavailable);
            }
        };
        crate::native_mls_diag("receive.pre-digest.compute.begin");
        let loaded_state_digest = staged.state_digest();
        crate::native_mls_diag("receive.pre-digest.compute.ok");
        if let Some((_, expected_digest)) = existing_fence.as_ref() {
            crate::native_mls_diag("receive.fence.compare.begin");
            if expected_digest != &loaded_state_digest {
                crate::native_mls_diag("receive.fence.compare.mismatch");
                // A fence from an earlier receive must agree with the authenticated provider view
                // before another ciphertext is admitted. Otherwise a stale/cross-process mutation
                // could be mistaken for the current pre-state.
                return Err(MlsNativeReceiveError::ProviderUnavailable);
            }
            crate::native_mls_diag("receive.fence.compare.ok");
        }
        if group.past_epoch_deletion_policy()
            != self.operational_policy.past_epoch_deletion_policy()
        {
            // Do not rewrite an older group configuration while a durable receive fence exists:
            // that policy migration would legitimately change the digest that recovery is waiting
            // for. The foreground maintenance pass can normalize the same group independently.
            if existing_fence.is_some() {
                return Err(MlsNativeReceiveError::ProviderUnavailable);
            }
            group
                .set_past_epoch_deletion_policy(
                    &provider,
                    self.operational_policy.past_epoch_deletion_policy().clone(),
                )
                .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
        }
        let pre_digest = staged.state_digest();
        let input = MlsMessageIn::tls_deserialize_exact(serialized_message)
            .map_err(|_| MlsNativeReceiveError::MessageInvalid)?;
        let protocol: ProtocolMessage = input
            .try_into_protocol_message()
            .map_err(|_| MlsNativeReceiveError::MessageInvalid)?;
        let processed = group
            .process_message(&provider, protocol)
            .map_err(|_| MlsNativeReceiveError::MessageInvalid)?;
        let epoch = i64::try_from(processed.epoch().as_u64())
            .map_err(|_| MlsNativeReceiveError::InvalidInput)?;
        let authenticated_data = processed.aad().to_vec();
        let plaintext = match processed.into_content() {
            ProcessedMessageContent::ApplicationMessage(application) => application.into_bytes(),
            _ => return Err(MlsNativeReceiveError::UnsupportedContent),
        };
        crate::native_mls_diag("receive.post-digest.compute.begin");
        let post_digest = staged.state_digest();
        crate::native_mls_diag("receive.post-digest.compute.ok");
        let pre_marker = fence_marker(0, &pre_digest);
        let post_marker = fence_marker(2, &post_digest);
        crate::native_mls_diag("receive.pre-fence.write.begin");
        write_receive_pre_fence(
            host.as_ref(),
            &fence_key,
            pre_marker.clone(),
            pre_fence_write_started,
        )?;
        crate::native_mls_diag("receive.pre-fence.write.ok");

        let operation_id = format!(
            "{}-{}",
            self.bound_device_id,
            self.next_operation.fetch_add(1, Ordering::Relaxed)
        );
        self.pending
            .lock()
            .map_err(|_| MlsNativeReceiveError::InternalFailure)?
            .insert(
                operation_id.clone(),
                StagedReceive {
                    storage: staged,
                    group_id,
                    pre_marker: pre_marker.clone(),
                    post_marker: post_marker.clone(),
                    commit_started: false,
                },
            );

        Ok(MlsNativeReceiveResult {
            operation_id,
            plaintext,
            authenticated_data,
            epoch,
            // The app-side state row stores the same fence checkpoint that the recovery reader
            // authenticates. It is deliberately not a substitute for the provider records.
            serialized_group_state: post_marker.clone(),
            // Journal/recovery digests are over the canonical provider-state projection. The fence
            // marker embeds those digests so the restart reader can return the same contract after
            // authenticating the protected marker; it must not hash the marker framing itself.
            pre_state_digest: pre_digest,
            post_state_digest: post_digest,
            content_digest: Sha256::digest(serialized_message).to_vec(),
        })
    }
}

/// Hybrid provider: OpenMLS's audited RustCrypto implementation supplies crypto/randomness while
/// MetoChat's provider supplies every persistent value through the foreign protected-store bridge.
pub(crate) struct NativeOpenMlsProvider<B> {
    pub(crate) crypto: RustCrypto,
    pub(crate) storage: MlsStorageProvider<B>,
}

impl<B: MlsStorageBackend> TraitsOpenMlsProvider for NativeOpenMlsProvider<B> {
    type CryptoProvider = RustCrypto;
    type RandProvider = RustCrypto;
    type StorageProvider = MlsStorageProvider<B>;

    fn storage(&self) -> &Self::StorageProvider {
        &self.storage
    }

    fn crypto(&self) -> &Self::CryptoProvider {
        &self.crypto
    }

    fn rand(&self) -> &Self::RandProvider {
        &self.crypto
    }
}

/// In-memory transaction view for one OpenMLS receive. Reads are loaded lazily from the authenticated
/// host; all writes are retained until [Self::flush] is called after journal preparation.
#[derive(Clone)]
pub(crate) struct StagedMlsStorageBackend {
    host: Arc<ForeignMlsStorageBackend>,
    state: Arc<Mutex<StagedStorageState>>,
}

#[derive(Default)]
struct StagedStorageState {
    // OpenMLS has distinct singleton and append-list operations. Keep their caches distinct even
    // when a backend uses the same logical label/key pair; otherwise a singleton read could be
    // mistaken for a one-item list (or vice versa) during a staged receive.
    rows: BTreeMap<(u8, Vec<u8>, Vec<u8>), Vec<Vec<u8>>>,
    // Dirty keys are logical host keys, so one flush deletes the old singleton/list representation
    // before writing the staged replacement.
    dirty: BTreeSet<(Vec<u8>, Vec<u8>)>,
}

impl Drop for StagedStorageState {
    fn drop(&mut self) {
        // The provider cache contains decrypted OpenMLS state and private-key records. Rust's normal
        // Vec drop only releases those bytes, so explicitly overwrite every owned cache/key buffer
        // when the staged candidate is discarded or completed.
        let rows = std::mem::take(&mut self.rows);
        for ((_kind, mut label, mut key), mut values) in rows {
            label.fill(0);
            key.fill(0);
            for value in &mut values {
                value.fill(0);
            }
        }
        let dirty = std::mem::take(&mut self.dirty);
        for (mut label, mut key) in dirty {
            label.fill(0);
            key.fill(0);
        }
    }
}

impl StagedMlsStorageBackend {
    pub(crate) fn new(host: Arc<ForeignMlsStorageBackend>) -> Self {
        Self {
            host,
            state: Arc::new(Mutex::new(StagedStorageState::default())),
        }
    }

    pub(crate) fn host(&self) -> &ForeignMlsStorageBackend {
        &self.host
    }

    fn load_single(
        &self,
        label: &[u8],
        key: &[u8],
    ) -> Result<Option<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
        let map_key = (0, label.to_vec(), key.to_vec());
        if let Some(rows) = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?
            .rows
            .get(&map_key)
            .cloned()
        {
            return Ok(rows.into_iter().next());
        }
        let value = self.host.read(label, key)?;
        let mut state = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
        state
            .rows
            .insert(map_key, value.clone().into_iter().collect());
        Ok(value)
    }

    fn load_list(
        &self,
        label: &[u8],
        key: &[u8],
    ) -> Result<Vec<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
        let map_key = (1, label.to_vec(), key.to_vec());
        if let Some(rows) = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?
            .rows
            .get(&map_key)
            .cloned()
        {
            return Ok(rows);
        }
        let rows = self.host.read_list(label, key)?;
        let mut state = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
        state.rows.insert(map_key, rows.clone());
        Ok(rows)
    }

    pub(crate) fn state_digest(&self) -> Vec<u8> {
        let state = self.state.lock().expect("staged storage mutex poisoned");
        let mut canonical = Vec::new();
        for ((kind, label, key), rows) in state.rows.iter() {
            canonical.push(*kind);
            append_length(&mut canonical, label.len());
            canonical.extend_from_slice(label);
            append_length(&mut canonical, key.len());
            canonical.extend_from_slice(key);
            append_length(&mut canonical, rows.len());
            for value in rows {
                append_length(&mut canonical, value.len());
                canonical.extend_from_slice(value);
            }
        }
        Sha256::digest(canonical).to_vec()
    }

    pub(crate) fn post_digest(&self) -> Vec<u8> {
        self.state_digest()
    }

    pub(crate) fn flush(&self) -> Result<(), crate::storage::MlsStorageBridgeError> {
        let dirty = {
            let state = self
                .state
                .lock()
                .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
            state
                .dirty
                .iter()
                .map(|key| {
                    let singleton = state.rows.get(&(0, key.0.clone(), key.1.clone())).cloned();
                    let list = state.rows.get(&(1, key.0.clone(), key.1.clone())).cloned();
                    (key.clone(), singleton, list)
                })
                .collect::<Vec<_>>()
        };
        // One batch, not one host call per key (P04-007). The mutations are built in the same order the loop used
        // to issue them, so a backend that only replays them behaves exactly as before; a backend that can commit
        // them together now has the whole flush to commit. `outcome` is deliberately not discarded into a bool:
        // `Replayed` means the old non-atomic path ran, which is the thing the acceptance clause forbids, and the
        // caller needs to be able to tell the two apart.
        let mut mutations = Vec::with_capacity(dirty.len() * 2);
        for ((label, key), singleton, list) in dirty {
            mutations.push(crate::storage::StorageMutation::Delete {
                label: label.clone(),
                key: key.clone(),
            });
            if let Some(rows) = singleton {
                if rows.len() == 1 {
                    mutations.push(crate::storage::StorageMutation::Write {
                        label: label.clone(),
                        key: key.clone(),
                        value: rows[0].clone(),
                    });
                }
            }
            if let Some(rows) = list {
                for value in rows {
                    mutations.push(crate::storage::StorageMutation::Append {
                        label: label.clone(),
                        key: key.clone(),
                        value,
                    });
                }
            }
        }
        let _outcome = self.host.commit_batch(&mutations)?;
        Ok(())
    }
}

impl MlsStorageBackend for StagedMlsStorageBackend {
    type Error = crate::storage::MlsStorageBridgeError;

    fn read(&self, label: &[u8], key: &[u8]) -> Result<Option<Vec<u8>>, Self::Error> {
        self.load_single(label, key)
    }

    fn read_list(&self, label: &[u8], key: &[u8]) -> Result<Vec<Vec<u8>>, Self::Error> {
        self.load_list(label, key)
    }

    fn write(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
        let logical_key = (label.to_vec(), key.to_vec());
        let singleton_key = (0, label.to_vec(), key.to_vec());
        let list_key = (1, label.to_vec(), key.to_vec());
        let mut state = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
        // A singleton replacement removes any list representation for the same provider address.
        state.rows.remove(&list_key);
        state.rows.insert(singleton_key, vec![value]);
        state.dirty.insert(logical_key);
        Ok(())
    }

    fn append(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
        let mut rows = self.load_list(label, key)?;
        rows.push(value);
        let logical_key = (label.to_vec(), key.to_vec());
        let singleton_key = (0, label.to_vec(), key.to_vec());
        let list_key = (1, label.to_vec(), key.to_vec());
        let mut state = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
        // The append-list view is authoritative after an append; discard a stale singleton cache.
        state.rows.remove(&singleton_key);
        state.rows.insert(list_key, rows);
        state.dirty.insert(logical_key);
        Ok(())
    }

    fn delete(&self, label: &[u8], key: &[u8]) -> Result<(), Self::Error> {
        let logical_key = (label.to_vec(), key.to_vec());
        let mut state = self
            .state
            .lock()
            .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
        state.rows.remove(&(0, label.to_vec(), key.to_vec()));
        state.rows.remove(&(1, label.to_vec(), key.to_vec()));
        state.dirty.insert(logical_key);
        Ok(())
    }

    fn delete_list(&self, label: &[u8], key: &[u8], value: &[u8]) -> Result<(), Self::Error> {
        let mut rows = self.load_list(label, key)?;
        if let Some(index) = rows.iter().position(|candidate| candidate == value) {
            rows.remove(index);
            let logical_key = (label.to_vec(), key.to_vec());
            let singleton_key = (0, label.to_vec(), key.to_vec());
            let list_key = (1, label.to_vec(), key.to_vec());
            let mut state = self
                .state
                .lock()
                .map_err(|_| crate::storage::MlsStorageBridgeError::Unavailable)?;
            state.rows.remove(&singleton_key);
            state.rows.insert(list_key, rows);
            state.dirty.insert(logical_key);
        }
        Ok(())
    }
}

fn append_length(output: &mut Vec<u8>, length: usize) {
    output.extend_from_slice(&(length as u64).to_be_bytes());
}

pub(crate) fn fence_marker(status: u8, digest: &[u8]) -> Vec<u8> {
    let mut marker = Vec::with_capacity(2 + digest.len());
    marker.push(1);
    marker.push(status);
    marker.extend_from_slice(digest);
    marker
}

fn deletion_tombstone() -> Vec<u8> {
    vec![
        GROUP_DELETION_TOMBSTONE_VERSION,
        GROUP_DELETION_TOMBSTONE_DELETED,
    ]
}

pub(crate) fn group_is_deleted(
    host: &ForeignMlsStorageBackend,
    key: &[u8],
) -> Result<bool, MlsNativeReceiveError> {
    let Some(marker) = host
        .read(GROUP_DELETION_TOMBSTONE_LABEL, key)
        .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?
    else {
        return Ok(false);
    };
    if marker != deletion_tombstone() {
        return Err(MlsNativeReceiveError::ProviderUnavailable);
    }
    Ok(true)
}

/// Do not overwrite a newer fence when discarding a never-started staged operation. This read is
/// not atomic with a competing writer and does not prove exclusive ownership or provider safety.
pub(crate) fn validate_discard_pre_fence(
    host: &ForeignMlsStorageBackend,
    group_id: &[u8],
    expected_pre: &[u8],
) -> Result<(), MlsNativeReceiveError> {
    if group_is_deleted(host, &group_deletion_tombstone_key(group_id))? {
        return Err(MlsNativeReceiveError::GroupUnavailable);
    }
    if expected_pre.len() != 34 || expected_pre[0] != 1 || expected_pre[1] != 0 {
        return Err(MlsNativeReceiveError::ProviderUnavailable);
    }
    let mut current = host
        .read(RECEIVE_FENCE_LABEL, &receive_fence_key(group_id))
        .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?;
    let matches = current.as_deref() == Some(expected_pre);
    if let Some(marker) = current.as_mut() {
        marker.fill(0);
    }
    if !matches {
        return Err(MlsNativeReceiveError::ProviderUnavailable);
    }
    Ok(())
}

pub(crate) fn validate_existing_fence(
    host: &ForeignMlsStorageBackend,
    fence_key: &[u8],
) -> Result<Option<(u8, Vec<u8>)>, MlsNativeReceiveError> {
    let Some(marker) = host
        .read(RECEIVE_FENCE_LABEL, fence_key)
        .map_err(|_| MlsNativeReceiveError::ProviderUnavailable)?
    else {
        // A group that has never entered the receive protocol has no fence yet. The first prepare
        // creates the authenticated pre-state marker before it returns a candidate.
        return Ok(None);
    };
    if marker.len() != 2 + 32 || marker[0] != 1 || !matches!(marker[1], 0 | 2) {
        // In-progress, unknown, truncated, or otherwise unauthenticated fence records are not an
        // empty journal. Refuse until startup recovery can inspect the durable journal/provider.
        return Err(MlsNativeReceiveError::ProviderUnavailable);
    }
    Ok(Some((marker[1], marker[2..].to_vec())))
}

// A callback may persist the marker and then fail or panic. Arm the local reservation first.
fn write_receive_pre_fence(
    host: &ForeignMlsStorageBackend,
    fence_key: &[u8],
    pre_marker: Vec<u8>,
    write_started: &mut bool,
) -> Result<(), MlsNativeReceiveError> {
    *write_started = true;
    host.write(RECEIVE_FENCE_LABEL, fence_key, pre_marker)
        .map_err(|_| {
            crate::native_mls_diag("receive.pre-fence.write.failed");
            MlsNativeReceiveError::ProviderUnavailable
        })
}

fn validate_receive_input(
    bound_device_id: &str,
    local_device_id: &str,
    group_id: &[u8],
    serialized_message: &[u8],
) -> Result<(), MlsNativeReceiveError> {
    validate_group_maintenance_input(bound_device_id, local_device_id, group_id)?;
    if serialized_message.is_empty() || serialized_message.len() > MAX_MESSAGE_BYTES {
        return Err(MlsNativeReceiveError::InvalidInput);
    }
    Ok(())
}

fn validate_group_maintenance_input(
    bound_device_id: &str,
    local_device_id: &str,
    group_id: &[u8],
) -> Result<(), MlsNativeReceiveError> {
    if bound_device_id != local_device_id
        || local_device_id.is_empty()
        || local_device_id.as_bytes().len() > MAX_DEVICE_ID_BYTES
        || group_id.is_empty()
        || group_id.len() > MAX_GROUP_ID_BYTES
    {
        return Err(MlsNativeReceiveError::InvalidInput);
    }
    Ok(())
}

fn receive_boundary<T>(
    operation: impl FnOnce() -> Result<T, MlsNativeReceiveError>,
) -> Result<T, MlsNativeReceiveError> {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(result) => result,
        Err(_) => Err(MlsNativeReceiveError::InternalFailure),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[derive(Debug, Default)]
    struct FenceBackend {
        value: Mutex<Option<Vec<u8>>>,
    }

    impl MlsStorageBackendBridge for FenceBackend {
        fn read(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(self.value.lock().unwrap().clone())
        }

        fn read_list(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(self.value.lock().unwrap().clone().into_iter().collect())
        }

        fn write(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            *self.value.lock().unwrap() = Some(value);
            Ok(())
        }

        fn append(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            *self.value.lock().unwrap() = Some(value);
            Ok(())
        }

        fn delete(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            *self.value.lock().unwrap() = None;
            Ok(())
        }

        fn delete_list(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            _value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            Ok(())
        }
    }

    #[derive(Debug)]
    struct PrepareFenceBackend {
        inner: FenceBackend,
        panic_after_write: bool,
    }

    impl MlsStorageBackendBridge for PrepareFenceBackend {
        fn read(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            self.inner.read(label, key)
        }

        fn read_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            self.inner.read_list(label, key)
        }

        fn write(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.inner.write(label, key, value)?;
            if self.panic_after_write {
                panic!("callback lost after write");
            }
            Err(crate::storage::MlsStorageBridgeError::Unavailable)
        }

        fn append(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.inner.append(label, key, value)
        }

        fn delete(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.inner.delete(label, key)
        }

        fn delete_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.inner.delete_list(label, key, value)
        }
    }

    #[test]
    fn prepare_rejection_before_fence_write_releases_group_reservation() {
        let backend = Arc::new(FenceBackend::default());
        let processor = MlsNativeReceiveProcessor::new(backend, "device-a".to_owned()).unwrap();
        let group_id = vec![1, 2, 3];
        for _ in 0..2 {
            let result: Result<(), MlsNativeReceiveError> =
                processor.with_prepare_reservation("device-a", &group_id, &[9], |_| {
                    Err(MlsNativeReceiveError::MessageInvalid)
                });
            assert!(matches!(result, Err(MlsNativeReceiveError::MessageInvalid)));
            assert!(!processor.active_groups.lock().unwrap().contains(&group_id));
        }
    }

    #[test]
    fn prepare_unknown_pre_fence_write_keeps_same_processor_group_reserved() {
        for panic_after_write in [false, true] {
            let backend = Arc::new(PrepareFenceBackend {
                inner: FenceBackend::default(),
                panic_after_write,
            });
            let processor =
                MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
            let host = ForeignMlsStorageBackend::new(backend.clone());
            let group_id = vec![1, 2, 3];
            let marker = fence_marker(0, &[7; 32]);
            let result: Result<(), MlsNativeReceiveError> =
                processor.with_prepare_reservation("device-a", &group_id, &[9], |started| {
                    write_receive_pre_fence(
                        &host,
                        &receive_fence_key(&group_id),
                        marker.clone(),
                        started,
                    )
                });
            assert!(result.is_err());
            assert_eq!(*backend.inner.value.lock().unwrap(), Some(marker));
            assert!(processor.active_groups.lock().unwrap().contains(&group_id));
            let mut retried = false;
            let retry: Result<(), MlsNativeReceiveError> =
                processor.with_prepare_reservation("device-a", &group_id, &[9], |_| {
                    retried = true;
                    Ok(())
                });
            assert!(matches!(
                retry,
                Err(MlsNativeReceiveError::OperationUnavailable)
            ));
            assert!(!retried);
            // The barrier is group-scoped, not a process-wide admission lock.
            let other: Result<(), MlsNativeReceiveError> =
                processor.with_prepare_reservation("device-a", &[4, 5, 6], &[9], |_| {
                    Err(MlsNativeReceiveError::MessageInvalid)
                });
            assert!(matches!(other, Err(MlsNativeReceiveError::MessageInvalid)));
        }
    }

    #[test]
    fn prepare_failure_after_acknowledged_pre_fence_keeps_reservation() {
        let backend = Arc::new(FenceBackend::default());
        let processor =
            MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
        let host = ForeignMlsStorageBackend::new(backend);
        let group_id = vec![7, 8, 9];
        let result: Result<(), MlsNativeReceiveError> =
            processor.with_prepare_reservation("device-a", &group_id, &[9], |started| {
                write_receive_pre_fence(
                    &host,
                    &receive_fence_key(&group_id),
                    fence_marker(0, &[7; 32]),
                    started,
                )?;
                Err(MlsNativeReceiveError::InternalFailure)
            });
        assert!(matches!(
            result,
            Err(MlsNativeReceiveError::InternalFailure)
        ));
        assert!(processor.active_groups.lock().unwrap().contains(&group_id));
    }

    #[test]
    fn receive_boundary_maps_a_panic_to_a_payload_free_error() {
        let result: Result<(), MlsNativeReceiveError> =
            receive_boundary(|| panic!("synthetic receive panic"));
        assert!(matches!(
            result,
            Err(MlsNativeReceiveError::InternalFailure)
        ));
    }

    #[test]
    fn maintenance_input_reuses_the_bounded_authenticated_group_contract() {
        assert!(validate_group_maintenance_input("device-a", "device-a", &[1, 2, 3]).is_ok());
        assert!(matches!(
            validate_group_maintenance_input("device-a", "device-b", &[1, 2, 3]),
            Err(MlsNativeReceiveError::InvalidInput)
        ));
        assert!(matches!(
            validate_group_maintenance_input("device-a", "device-a", &[]),
            Err(MlsNativeReceiveError::InvalidInput)
        ));
        assert!(matches!(
            validate_group_maintenance_input(
                "device-a",
                "device-a",
                &vec![0; MAX_GROUP_ID_BYTES + 1],
            ),
            Err(MlsNativeReceiveError::InvalidInput)
        ));
    }

    #[test]
    fn restart_fence_rejects_in_progress_and_unknown_markers() {
        let backend = Arc::new(FenceBackend::default());
        let host = ForeignMlsStorageBackend::new(backend.clone());
        let key = receive_fence_key(&[1, 2, 3]);

        assert!(validate_existing_fence(&host, &key).is_ok());

        *backend.value.lock().unwrap() = Some(fence_marker(1, &[7; 32]));
        assert!(matches!(
            validate_existing_fence(&host, &key),
            Err(MlsNativeReceiveError::ProviderUnavailable)
        ));

        *backend.value.lock().unwrap() = Some(vec![0; 34]);
        assert!(matches!(
            validate_existing_fence(&host, &key),
            Err(MlsNativeReceiveError::ProviderUnavailable)
        ));

        *backend.value.lock().unwrap() = Some(fence_marker(2, &[8; 32]));
        assert!(validate_existing_fence(&host, &key).is_ok());
    }

    #[derive(Debug)]
    struct RefusingBackend;

    impl MlsStorageBackendBridge for RefusingBackend {
        fn read(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(None)
        }

        fn read_list(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(Vec::new())
        }

        fn write(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            _value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            Err(crate::storage::MlsStorageBridgeError::Unavailable)
        }

        fn append(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            _value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            Err(crate::storage::MlsStorageBridgeError::Unavailable)
        }

        fn delete(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            Err(crate::storage::MlsStorageBridgeError::Unavailable)
        }

        fn delete_list(
            &self,
            _label: Vec<u8>,
            _key: Vec<u8>,
            _value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            Err(crate::storage::MlsStorageBridgeError::Unavailable)
        }
    }

    #[test]
    fn native_deletion_tombstone_refuses_a_later_receive() {
        let backend = Arc::new(FenceBackend::default());
        let processor = MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned())
            .expect("valid processor");
        let host = ForeignMlsStorageBackend::new(backend);
        host.write(
            GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&[1, 2, 3]),
            deletion_tombstone(),
        )
        .expect("tombstone write");

        assert!(matches!(
            processor.prepare_application_message("device-a".to_owned(), vec![1, 2, 3], vec![9]),
            Err(MlsNativeReceiveError::GroupUnavailable)
        ));
        assert!(processor.active_groups.lock().unwrap().is_empty());
    }

    #[test]
    fn native_deletion_tombstone_blocks_a_staged_commit() {
        let backend = Arc::new(FenceBackend::default());
        let processor = MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned())
            .expect("valid processor");
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        let group_id = vec![4, 5, 6];
        host.write(
            GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&group_id),
            deletion_tombstone(),
        )
        .expect("tombstone write");
        let staged = StagedReceive {
            storage: StagedMlsStorageBackend::new(host),
            group_id,
            pre_marker: fence_marker(0, &[1; 32]),
            post_marker: fence_marker(2, &[2; 32]),
            commit_started: false,
        };

        assert!(matches!(
            processor.commit_staged(&staged),
            Err(MlsNativeReceiveError::GroupUnavailable)
        ));
    }

    #[test]
    fn commit_failure_restores_pending_operation_and_group_reservation() {
        let backend = Arc::new(RefusingBackend);
        let processor = MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned())
            .expect("valid processor");
        let host = Arc::new(ForeignMlsStorageBackend::new(backend));
        let group_id = vec![1, 2, 3];
        let operation_id = "device-a-1".to_owned();
        let staged = StagedReceive {
            storage: StagedMlsStorageBackend::new(host),
            group_id: group_id.clone(),
            pre_marker: fence_marker(0, &[1; 32]),
            post_marker: fence_marker(2, &[2; 32]),
            commit_started: false,
        };
        processor
            .pending
            .lock()
            .unwrap()
            .insert(operation_id.clone(), staged);
        processor
            .active_groups
            .lock()
            .unwrap()
            .insert(group_id.clone());

        assert!(matches!(
            processor.commit_application_message(operation_id.clone()),
            Err(MlsNativeReceiveError::ProviderUnavailable)
        ));
        assert!(processor
            .pending
            .lock()
            .unwrap()
            .contains_key(&operation_id));
        assert!(processor.active_groups.lock().unwrap().contains(&group_id));
    }

    // Test bridge simulates a host callback which deletes a row and only then reports failure.
    #[derive(Debug, Default)]
    struct PartialDeleteBackend {
        rows: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<Vec<u8>>>>,
        fail_after_delete: std::sync::atomic::AtomicBool,
        deletes: std::sync::atomic::AtomicUsize,
        writes: std::sync::atomic::AtomicUsize,
    }

    impl MlsStorageBackendBridge for PartialDeleteBackend {
        fn read(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Option<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(self
                .rows
                .lock()
                .unwrap()
                .get(&(label, key))
                .and_then(|v| v.first().cloned()))
        }

        fn read_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<Vec<Vec<u8>>, crate::storage::MlsStorageBridgeError> {
            Ok(self
                .rows
                .lock()
                .unwrap()
                .get(&(label, key))
                .cloned()
                .unwrap_or_default())
        }

        fn write(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.writes.fetch_add(1, Ordering::SeqCst);
            self.rows.lock().unwrap().insert((label, key), vec![value]);
            Ok(())
        }

        fn append(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.rows
                .lock()
                .unwrap()
                .entry((label, key))
                .or_default()
                .push(value);
            Ok(())
        }

        fn delete(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            self.rows.lock().unwrap().remove(&(label, key));
            self.deletes.fetch_add(1, Ordering::SeqCst);
            if self.fail_after_delete.swap(false, Ordering::SeqCst) {
                return Err(crate::storage::MlsStorageBridgeError::Unavailable);
            }
            Ok(())
        }

        fn delete_list(
            &self,
            label: Vec<u8>,
            key: Vec<u8>,
            value: Vec<u8>,
        ) -> Result<(), crate::storage::MlsStorageBridgeError> {
            if let Some(rows) = self.rows.lock().unwrap().get_mut(&(label, key)) {
                if let Some(index) = rows.iter().position(|row| *row == value) {
                    rows.remove(index);
                }
            }
            Ok(())
        }
    }

    #[test]
    fn receive_partial_flush_refuses_retry_and_pre_fence_restoration() {
        let backend = Arc::new(PartialDeleteBackend::default());
        let processor =
            MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        let group_id = vec![1, 2, 3];
        let operation_id = "device-a-1".to_owned();
        let fence_key = receive_fence_key(&group_id);
        host.write(b"state", b"key", b"old".to_vec()).unwrap();
        host.write(RECEIVE_FENCE_LABEL, &fence_key, fence_marker(0, &[1; 32]))
            .unwrap();
        let storage = StagedMlsStorageBackend::new(host.clone());
        storage.write(b"state", b"key", b"new".to_vec()).unwrap();
        let progress = fence_marker(1, &storage.post_digest());
        let staged = StagedReceive {
            storage,
            group_id: group_id.clone(),
            pre_marker: fence_marker(0, &[1; 32]),
            post_marker: fence_marker(2, &[2; 32]),
            commit_started: false,
        };
        processor
            .pending
            .lock()
            .unwrap()
            .insert(operation_id.clone(), staged);
        processor
            .active_groups
            .lock()
            .unwrap()
            .insert(group_id.clone());
        backend.fail_after_delete.store(true, Ordering::SeqCst);

        assert!(matches!(
            processor.commit_application_message(operation_id.clone()),
            Err(MlsNativeReceiveError::ProviderUnavailable)
        ));
        assert!(
            host.read(b"state", b"key").unwrap().is_none(),
            "the callback deleted before failing"
        );
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(progress.clone())
        );
        let deletes = backend.deletes.load(Ordering::SeqCst);
        assert!(matches!(
            processor.discard_application_message(operation_id.clone()),
            Err(MlsNativeReceiveError::OperationUnavailable)
        ));
        assert!(matches!(
            processor.commit_application_message(operation_id.clone()),
            Err(MlsNativeReceiveError::OperationUnavailable)
        ));
        assert_eq!(backend.deletes.load(Ordering::SeqCst), deletes);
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
        assert!(matches!(
            processor.prepare_application_message("device-a".to_owned(), group_id, vec![9]),
            Err(MlsNativeReceiveError::OperationUnavailable)
        ));
    }

    #[test]
    fn receive_unstarted_discard_and_successful_commit_still_release_reservation() {
        let backend = Arc::new(PartialDeleteBackend::default());
        let processor =
            MlsNativeReceiveProcessor::new(backend.clone(), "device-a".to_owned()).unwrap();
        let host = Arc::new(ForeignMlsStorageBackend::new(backend.clone()));
        let group_id = vec![4, 5, 6];
        let fence_key = receive_fence_key(&group_id);
        host.write(b"state", b"key", b"old".to_vec()).unwrap();
        host.write(RECEIVE_FENCE_LABEL, &fence_key, fence_marker(0, &[1; 32]))
            .unwrap();
        let make_staged = || {
            let storage = StagedMlsStorageBackend::new(host.clone());
            storage.write(b"state", b"key", b"new".to_vec()).unwrap();
            StagedReceive {
                storage,
                group_id: group_id.clone(),
                pre_marker: fence_marker(0, &[1; 32]),
                post_marker: fence_marker(2, &[2; 32]),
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
            .insert(group_id.clone());
        // Another processor may have advanced the marker while this candidate was pending.
        let newer = fence_marker(1, &[9; 32]);
        host.write(RECEIVE_FENCE_LABEL, &fence_key, newer.clone())
            .unwrap();
        assert!(matches!(
            processor.discard_application_message("discard".to_owned()),
            Err(MlsNativeReceiveError::ProviderUnavailable)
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
            Err(MlsNativeReceiveError::ProviderUnavailable)
        ));
        host.write(RECEIVE_FENCE_LABEL, &fence_key, fence_marker(0, &[1; 32]))
            .unwrap();
        host.write(
            GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&group_id),
            deletion_tombstone(),
        )
        .unwrap();
        assert!(matches!(
            processor.discard_application_message("discard".to_owned()),
            Err(MlsNativeReceiveError::GroupUnavailable)
        ));
        host.delete(
            GROUP_DELETION_TOMBSTONE_LABEL,
            &group_deletion_tombstone_key(&group_id),
        )
        .unwrap();
        let writes = backend.writes.load(Ordering::SeqCst);
        processor
            .discard_application_message("discard".to_owned())
            .unwrap();
        assert_eq!(backend.writes.load(Ordering::SeqCst), writes);
        assert_eq!(host.read(b"state", b"key").unwrap(), Some(b"old".to_vec()));
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(fence_marker(0, &[1; 32]))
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
            .insert(group_id.clone());
        processor
            .commit_application_message("commit".to_owned())
            .unwrap();
        assert_eq!(host.read(b"state", b"key").unwrap(), Some(b"new".to_vec()));
        assert_eq!(
            host.read(RECEIVE_FENCE_LABEL, &fence_key).unwrap(),
            Some(fence_marker(2, &[2; 32]))
        );
        assert!(!processor.active_groups.lock().unwrap().contains(&group_id));
    }
}
