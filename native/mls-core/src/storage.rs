//! Vault-backed `StorageProvider<1>` for OpenMLS.
//!
//! OpenMLS calls its storage provider synchronously. The provider below therefore contains only a
//! synchronous *Rust-facing* boundary: a mobile host supplies [`MlsStorageBackend`], whose six
//! operations must be backed by the Kotlin `MlsStoragePrimitives` layer. The Rust adapter owns no
//! database, file, memory, or plaintext fallback. The host remains responsible for entering the
//! same authenticated Room transaction domain used by messages and the outbox.

use core::fmt;
use openmls_traits::storage::{self, traits, StorageProvider, CURRENT_VERSION};
use serde::de::DeserializeOwned;
use std::sync::Arc;

/// The OpenMLS storage-provider version this crate is compiled against.
///
/// `StorageProvider::version()` is inherited from the pinned OpenMLS trait and returns this same
/// value. A dependency upgrade must change the pin and adapter together; an unknown provider
/// version is never decoded as version 1.
pub const MLS_STORAGE_PROVIDER_VERSION: u16 = storage::CURRENT_VERSION;

/// The six operations crossing from Rust into the authenticated mobile storage layer.
///
/// `label` and `key` are opaque serialized OpenMLS addressing bytes. The adapter appends the pinned
/// provider version to the key before invoking the backend. A production backend must bind the
/// call to the authenticated owner and protected-record schema, then forward it to the six Kotlin
/// primitives. It must not write `value` directly to Room, a file, or an unprotected cache.
///
/// The trait is synchronous because OpenMLS's `StorageProvider` trait is synchronous. The concrete
/// Android/iOS bridge must provide the bounded host-call mechanism that enters the suspend Kotlin
/// primitive layer; this crate deliberately provides no alternate store when that bridge is absent.
pub trait MlsStorageBackend {
    /// A redacted host error. It must not require exposing plaintext or secret bytes when formatted.
    type Error: Send + Sync + 'static;

    /// Reads one protected singleton value for `(label, key)`.
    fn read(&self, label: &[u8], key: &[u8]) -> Result<Option<Vec<u8>>, Self::Error>;

    /// Reads every authenticated item in the append-list for `(label, key)` in item order.
    fn read_list(&self, label: &[u8], key: &[u8]) -> Result<Vec<Vec<u8>>, Self::Error>;

    /// Replaces the protected value for `(label, key)`.
    fn write(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error>;

    /// Appends one protected item to `(label, key)`.
    fn append(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error>;

    /// Hard-deletes every item for `(label, key)`.
    fn delete(&self, label: &[u8], key: &[u8]) -> Result<(), Self::Error>;

    /// Authenticates the list and hard-deletes the first item equal to `value`.
    fn delete_list(&self, label: &[u8], key: &[u8], value: &[u8]) -> Result<(), Self::Error>;

    /// Commits a whole staged flush as one unit, or not at all (P04-007).
    ///
    /// The six primitives above are one host round trip per record, and a staged flush touches many records: a
    /// crash between a `delete` and the `write` that replaces it leaves the group half-advanced, and the only
    /// thing meeting that today is recovery refusing to proceed (`ProviderStateDiverged`). That is fail-closed,
    /// not atomic. This method exists so a host that can do better has somewhere to say so.
    ///
    /// The default implementation replays the mutations through the primitives, which is exactly the old
    /// behaviour: a backend that cannot offer atomicity keeps working and keeps its documented weakness. A
    /// backend that *can* wraps the batch in one transaction and returns [StorageBatchOutcome::Atomic]. The
    /// caller must therefore treat `Replayed` as "not atomic" rather than "failed" - the mutations did land.
    fn commit_batch(&self, mutations: &[StorageMutation]) -> Result<StorageBatchOutcome, Self::Error> {
        for mutation in mutations {
            match mutation {
                StorageMutation::Write { label, key, value } => {
                    self.write(label, key, value.clone())?;
                }
                StorageMutation::Append { label, key, value } => {
                    self.append(label, key, value.clone())?;
                }
                StorageMutation::Delete { label, key } => {
                    self.delete(label, key)?;
                }
                StorageMutation::DeleteItem { label, key, value } => {
                    self.delete_list(label, key, value)?;
                }
            }
        }
        Ok(StorageBatchOutcome::Replayed)
    }
}

/// One durable mutation inside a staged flush, in the order the staged view produced it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum StorageMutation {
    Write {
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    },
    Append {
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    },
    Delete {
        label: Vec<u8>,
        key: Vec<u8>,
    },
    DeleteItem {
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    },
}

/// How a batch actually landed. `Atomic` means one transaction; `Replayed` means one host call per mutation,
/// which is the pre-P04-007 path and is reported rather than hidden so no caller can mistake it for the other.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StorageBatchOutcome {
    Atomic,
    Replayed,
}

/// Payload-free errors returned by the mobile storage callback. The callback must not expose Room,
/// vault, owner, or plaintext details to the native layer.
#[derive(Debug, uniffi::Error)]
pub enum MlsStorageBridgeError {
    /// The authenticated owner, vault, or protected record was not available.
    Unavailable,
    /// The label/key/value exceeded the bridge's bounded input contract.
    InvalidInput,
    /// A protected record existed but could not be authenticated or decoded.
    Corrupt,
}

// A foreign callback can fail outside its declared error type. Collapse that failure to the same
// payload-free refusal used by an unavailable protected store; callback text and panic payloads
// must never cross the native boundary.
impl From<uniffi::UnexpectedUniFFICallbackError> for MlsStorageBridgeError {
    fn from(_: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Unavailable
    }
}

impl fmt::Display for MlsStorageBridgeError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        let code = match self {
            Self::Unavailable => "unavailable",
            Self::InvalidInput => "invalid_input",
            Self::Corrupt => "corrupt",
        };
        formatter.write_str(code)
    }
}

impl std::error::Error for MlsStorageBridgeError {}

/// Six synchronous callbacks used by the native OpenMLS `StorageProvider`.
///
/// This is a foreign-trait boundary rather than an in-Rust fallback provider. A platform
/// implementation must bind the callback instance to the authenticated owner/device namespace and
/// route each operation to its protected storage primitives.
#[uniffi::export(rust, foreign)]
pub trait MlsStorageBackendBridge: Send + Sync + fmt::Debug {
    fn read(&self, label: Vec<u8>, key: Vec<u8>) -> Result<Option<Vec<u8>>, MlsStorageBridgeError>;

    fn read_list(
        &self,
        label: Vec<u8>,
        key: Vec<u8>,
    ) -> Result<Vec<Vec<u8>>, MlsStorageBridgeError>;

    fn write(
        &self,
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    ) -> Result<(), MlsStorageBridgeError>;

    fn append(
        &self,
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    ) -> Result<(), MlsStorageBridgeError>;

    fn delete(&self, label: Vec<u8>, key: Vec<u8>) -> Result<(), MlsStorageBridgeError>;

    fn delete_list(
        &self,
        label: Vec<u8>,
        key: Vec<u8>,
        value: Vec<u8>,
    ) -> Result<(), MlsStorageBridgeError>;

    /// Commits a whole staged flush in one host transaction (P04-007).
    ///
    /// The six callbacks above are one suspend Kotlin call per record, and the Android bridge opens a Room
    /// transaction per primitive. A staged flush touches many records, so replaying it through those callbacks
    /// leaves the group half-advanced if the process dies mid-loop. This callback is the host's chance to wrap
    /// the batch instead: the Kotlin side runs the mutations inside one `transactions.write` and returns
    /// `Atomic`.
    ///
    /// The default replays the batch through the six callbacks, which is the pre-P04-007 behaviour, so an
    /// implementation that has not been updated still works and still reports what it did. Returning `Atomic`
    /// without actually using one transaction is the one thing a host must not do: the return value is the only
    /// evidence the caller has, and this crate does not re-verify it.
    fn commit_batch(
        &self,
        mutations: Vec<StorageMutation>,
    ) -> Result<StorageBatchOutcome, MlsStorageBridgeError> {
        for mutation in mutations {
            match mutation {
                StorageMutation::Write { label, key, value } => self.write(label, key, value)?,
                StorageMutation::Append { label, key, value } => self.append(label, key, value)?,
                StorageMutation::Delete { label, key } => self.delete(label, key)?,
                StorageMutation::DeleteItem { label, key, value } => {
                    self.delete_list(label, key, value)?;
                }
            }
        }
        Ok(StorageBatchOutcome::Replayed)
    }
}

/// Adapts the UniFFI trait object to the generic OpenMLS provider backend.
#[derive(Debug)]
pub struct ForeignMlsStorageBackend {
    bridge: Arc<dyn MlsStorageBackendBridge>,
}

impl ForeignMlsStorageBackend {
    pub fn new(bridge: Arc<dyn MlsStorageBackendBridge>) -> Self {
        Self { bridge }
    }
}

impl MlsStorageBackend for ForeignMlsStorageBackend {
    type Error = MlsStorageBridgeError;

    /// Forwarded rather than left to the trait's replay default: the whole point of the batch is that the host
    /// gets one chance to wrap it, and the default would take that chance away by doing the loop here again.
    fn commit_batch(&self, mutations: &[StorageMutation]) -> Result<StorageBatchOutcome, Self::Error> {
        self.bridge.commit_batch(mutations.to_vec())
    }

    fn read(&self, label: &[u8], key: &[u8]) -> Result<Option<Vec<u8>>, Self::Error> {
        self.bridge.read(label.to_vec(), key.to_vec())
    }

    fn read_list(&self, label: &[u8], key: &[u8]) -> Result<Vec<Vec<u8>>, Self::Error> {
        self.bridge.read_list(label.to_vec(), key.to_vec())
    }

    fn write(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
        self.bridge.write(label.to_vec(), key.to_vec(), value)
    }

    fn append(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
        self.bridge.append(label.to_vec(), key.to_vec(), value)
    }

    fn delete(&self, label: &[u8], key: &[u8]) -> Result<(), Self::Error> {
        self.bridge.delete(label.to_vec(), key.to_vec())
    }

    fn delete_list(&self, label: &[u8], key: &[u8], value: &[u8]) -> Result<(), Self::Error> {
        self.bridge
            .delete_list(label.to_vec(), key.to_vec(), value.to_vec())
    }
}

/// Errors from the adapter. Formatting and debugging are deliberately redacted.
pub enum MlsStorageError<E> {
    /// The authenticated host primitive refused or could not complete the operation.
    Backend(E),
    /// OpenMLS's typed storage value could not be serialized or decoded.
    Serialization,
    /// A companion value required to reconstruct group state was absent.
    MissingRequiredValue,
}

impl<E> fmt::Debug for MlsStorageError<E> {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        let kind = match self {
            Self::Backend(_) => "backend",
            Self::Serialization => "serialization",
            Self::MissingRequiredValue => "missing_required_value",
        };
        formatter
            .debug_struct("MlsStorageError")
            .field("kind", &kind)
            .finish()
    }
}

impl<E> fmt::Display for MlsStorageError<E> {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Backend(_) => formatter.write_str("MLS storage backend failure"),
            Self::Serialization => formatter.write_str("MLS storage serialization failure"),
            Self::MissingRequiredValue => formatter.write_str("MLS storage required value missing"),
        }
    }
}

impl<E: 'static> std::error::Error for MlsStorageError<E> {}

impl<E> From<serde_json::Error> for MlsStorageError<E> {
    fn from(_: serde_json::Error) -> Self {
        Self::Serialization
    }
}

/// A project-owned OpenMLS `StorageProvider<1>` over an explicitly supplied protected backend.
///
/// There is no default constructor and no embedded memory provider. Production construction must
/// supply the owner-bound bridge that delegates to the six Kotlin primitives.
pub struct MlsStorageProvider<B> {
    backend: B,
}

impl<B> MlsStorageProvider<B> {
    /// Constructs a provider over a caller-owned authenticated backend.
    pub fn new(backend: B) -> Self {
        Self { backend }
    }

    /// Borrows the host bridge for lifecycle or test inspection.
    pub fn backend(&self) -> &B {
        &self.backend
    }
}

impl<B: MlsStorageBackend> MlsStorageProvider<B> {
    fn versioned_key<const VERSION: u16>(key: &[u8]) -> Vec<u8> {
        let mut versioned = Vec::with_capacity(key.len() + core::mem::size_of::<u16>());
        versioned.extend_from_slice(key);
        versioned.extend_from_slice(&VERSION.to_be_bytes());
        versioned
    }

    fn write<const VERSION: u16>(
        &self,
        label: &[u8],
        key: &[u8],
        value: Vec<u8>,
    ) -> Result<(), MlsStorageError<B::Error>> {
        self.backend
            .write(label, &Self::versioned_key::<VERSION>(key), value)
            .map_err(MlsStorageError::Backend)
    }

    fn append<const VERSION: u16>(
        &self,
        label: &[u8],
        key: &[u8],
        value: Vec<u8>,
    ) -> Result<(), MlsStorageError<B::Error>> {
        self.backend
            .append(label, &Self::versioned_key::<VERSION>(key), value)
            .map_err(MlsStorageError::Backend)
    }

    fn read<T: DeserializeOwned>(
        &self,
        label: &[u8],
        key: &[u8],
    ) -> Result<Option<T>, MlsStorageError<B::Error>> {
        self.backend
            .read(
                label,
                &Self::versioned_key::<MLS_STORAGE_PROVIDER_VERSION>(key),
            )
            .map_err(MlsStorageError::Backend)?
            .map(|bytes| {
                serde_json::from_slice(&bytes)
                    .map_err(|_| MlsStorageError::<B::Error>::Serialization)
            })
            .transpose()
    }

    fn read_list<T: DeserializeOwned>(
        &self,
        label: &[u8],
        key: &[u8],
    ) -> Result<Vec<T>, MlsStorageError<B::Error>> {
        self.backend
            .read_list(
                label,
                &Self::versioned_key::<MLS_STORAGE_PROVIDER_VERSION>(key),
            )
            .map_err(MlsStorageError::Backend)?
            .into_iter()
            .map(|bytes| {
                serde_json::from_slice(&bytes)
                    .map_err(|_| MlsStorageError::<B::Error>::Serialization)
            })
            .collect()
    }

    fn delete<const VERSION: u16>(
        &self,
        label: &[u8],
        key: &[u8],
    ) -> Result<(), MlsStorageError<B::Error>> {
        self.backend
            .delete(label, &Self::versioned_key::<VERSION>(key))
            .map_err(MlsStorageError::Backend)
    }

    fn delete_list<const VERSION: u16>(
        &self,
        label: &[u8],
        key: &[u8],
        value: &[u8],
    ) -> Result<(), MlsStorageError<B::Error>> {
        self.backend
            .delete_list(label, &Self::versioned_key::<VERSION>(key), value)
            .map_err(MlsStorageError::Backend)
    }
}

const KEY_PACKAGE_LABEL: &[u8] = b"KeyPackage";
const PSK_LABEL: &[u8] = b"Psk";
const ENCRYPTION_KEY_PAIR_LABEL: &[u8] = b"EncryptionKeyPair";
const SIGNATURE_KEY_PAIR_LABEL: &[u8] = b"SignatureKeyPair";
const EPOCH_KEY_PAIRS_LABEL: &[u8] = b"EpochKeyPairs";
const TREE_LABEL: &[u8] = b"Tree";
const GROUP_CONTEXT_LABEL: &[u8] = b"GroupContext";
const INTERIM_TRANSCRIPT_HASH_LABEL: &[u8] = b"InterimTranscriptHash";
const CONFIRMATION_TAG_LABEL: &[u8] = b"ConfirmationTag";
const JOIN_CONFIG_LABEL: &[u8] = b"MlsGroupJoinConfig";
const OWN_LEAF_NODES_LABEL: &[u8] = b"OwnLeafNodes";
const GROUP_STATE_LABEL: &[u8] = b"GroupState";
const QUEUED_PROPOSAL_LABEL: &[u8] = b"QueuedProposal";
const PROPOSAL_QUEUE_REFS_LABEL: &[u8] = b"ProposalQueueRefs";
const OWN_LEAF_NODE_INDEX_LABEL: &[u8] = b"OwnLeafNodeIndex";
const EPOCH_SECRETS_LABEL: &[u8] = b"EpochSecrets";
const RESUMPTION_PSK_STORE_LABEL: &[u8] = b"ResumptionPsk";
const MESSAGE_SECRETS_LABEL: &[u8] = b"MessageSecrets";

fn epoch_key_pairs_id(
    group_id: &impl traits::GroupId<MLS_STORAGE_PROVIDER_VERSION>,
    epoch: &impl traits::EpochKey<MLS_STORAGE_PROVIDER_VERSION>,
    leaf_index: u32,
) -> Result<Vec<u8>, serde_json::Error> {
    let mut key = serde_json::to_vec(group_id)?;
    key.extend_from_slice(&serde_json::to_vec(epoch)?);
    key.extend_from_slice(&serde_json::to_vec(&leaf_index)?);
    Ok(key)
}

impl<B: MlsStorageBackend> StorageProvider<CURRENT_VERSION> for MlsStorageProvider<B> {
    type Error = MlsStorageError<B::Error>;

    fn queue_proposal<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ProposalRef: traits::ProposalRef<CURRENT_VERSION>,
        QueuedProposal: traits::QueuedProposal<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        proposal_ref: &ProposalRef,
        proposal: &QueuedProposal,
    ) -> Result<(), Self::Error> {
        // write proposal to key (group_id, proposal_ref)
        let key = serde_json::to_vec(&(group_id, proposal_ref))?;
        let value = serde_json::to_vec(proposal)?;
        self.write::<CURRENT_VERSION>(QUEUED_PROPOSAL_LABEL, &key, value)?;

        // update proposal list for group_id
        let key = serde_json::to_vec(group_id)?;
        let value = serde_json::to_vec(proposal_ref)?;
        self.append::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &key, value)?;

        Ok(())
    }

    fn write_tree<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        TreeSync: traits::TreeSync<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        tree: &TreeSync,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            TREE_LABEL,
            &serde_json::to_vec(&group_id)?,
            serde_json::to_vec(&tree)?,
        )
    }

    fn write_interim_transcript_hash<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        InterimTranscriptHash: traits::InterimTranscriptHash<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        interim_transcript_hash: &InterimTranscriptHash,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            INTERIM_TRANSCRIPT_HASH_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(interim_transcript_hash)?,
        )
    }

    fn write_context<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        GroupContext: traits::GroupContext<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        group_context: &GroupContext,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            GROUP_CONTEXT_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(group_context)?,
        )
    }

    fn write_confirmation_tag<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ConfirmationTag: traits::ConfirmationTag<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        confirmation_tag: &ConfirmationTag,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            CONFIRMATION_TAG_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(confirmation_tag)?,
        )
    }

    fn write_signature_key_pair<
        SignaturePublicKey: traits::SignaturePublicKey<CURRENT_VERSION>,
        SignatureKeyPair: traits::SignatureKeyPair<CURRENT_VERSION>,
    >(
        &self,
        public_key: &SignaturePublicKey,
        signature_key_pair: &SignatureKeyPair,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            SIGNATURE_KEY_PAIR_LABEL,
            &serde_json::to_vec(public_key)?,
            serde_json::to_vec(signature_key_pair)?,
        )
    }

    fn queued_proposal_refs<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ProposalRef: traits::ProposalRef<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Vec<ProposalRef>, Self::Error> {
        self.read_list(PROPOSAL_QUEUE_REFS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn queued_proposals<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ProposalRef: traits::ProposalRef<CURRENT_VERSION>,
        QueuedProposal: traits::QueuedProposal<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Vec<(ProposalRef, QueuedProposal)>, Self::Error> {
        let refs: Vec<ProposalRef> =
            self.read_list(PROPOSAL_QUEUE_REFS_LABEL, &serde_json::to_vec(group_id)?)?;

        refs.into_iter()
            .map(|proposal_ref| -> Result<_, _> {
                let key = (group_id, &proposal_ref);
                let key = serde_json::to_vec(&key)?;

                let proposal = self
                    .read(QUEUED_PROPOSAL_LABEL, &key)?
                    .ok_or(MlsStorageError::<B::Error>::MissingRequiredValue)?;
                Ok((proposal_ref, proposal))
            })
            .collect::<Result<Vec<_>, _>>()
    }

    fn tree<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        TreeSync: traits::TreeSync<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<TreeSync>, Self::Error> {
        self.read(TREE_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn group_context<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        GroupContext: traits::GroupContext<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<GroupContext>, Self::Error> {
        self.read(GROUP_CONTEXT_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn interim_transcript_hash<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        InterimTranscriptHash: traits::InterimTranscriptHash<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<InterimTranscriptHash>, Self::Error> {
        self.read(
            INTERIM_TRANSCRIPT_HASH_LABEL,
            &serde_json::to_vec(group_id)?,
        )
    }

    fn confirmation_tag<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ConfirmationTag: traits::ConfirmationTag<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<ConfirmationTag>, Self::Error> {
        self.read(CONFIRMATION_TAG_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn signature_key_pair<
        SignaturePublicKey: traits::SignaturePublicKey<CURRENT_VERSION>,
        SignatureKeyPair: traits::SignatureKeyPair<CURRENT_VERSION>,
    >(
        &self,
        public_key: &SignaturePublicKey,
    ) -> Result<Option<SignatureKeyPair>, Self::Error> {
        self.read(SIGNATURE_KEY_PAIR_LABEL, &serde_json::to_vec(public_key)?)
    }

    fn write_key_package<
        HashReference: traits::HashReference<CURRENT_VERSION>,
        KeyPackage: traits::KeyPackage<CURRENT_VERSION>,
    >(
        &self,
        hash_ref: &HashReference,
        key_package: &KeyPackage,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            KEY_PACKAGE_LABEL,
            &serde_json::to_vec(hash_ref)?,
            serde_json::to_vec(key_package)?,
        )
    }

    fn write_psk<
        PskId: traits::PskId<CURRENT_VERSION>,
        PskBundle: traits::PskBundle<CURRENT_VERSION>,
    >(
        &self,
        psk_id: &PskId,
        psk: &PskBundle,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            PSK_LABEL,
            &serde_json::to_vec(&psk_id)?,
            serde_json::to_vec(&psk)?,
        )
    }

    fn write_encryption_key_pair<
        EncryptionKey: traits::EncryptionKey<CURRENT_VERSION>,
        HpkeKeyPair: traits::HpkeKeyPair<CURRENT_VERSION>,
    >(
        &self,
        public_key: &EncryptionKey,
        key_pair: &HpkeKeyPair,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            ENCRYPTION_KEY_PAIR_LABEL,
            &serde_json::to_vec(public_key)?,
            serde_json::to_vec(key_pair)?,
        )
    }

    fn key_package<
        KeyPackageRef: traits::HashReference<CURRENT_VERSION>,
        KeyPackage: traits::KeyPackage<CURRENT_VERSION>,
    >(
        &self,
        hash_ref: &KeyPackageRef,
    ) -> Result<Option<KeyPackage>, Self::Error> {
        let key = serde_json::to_vec(&hash_ref)?;
        self.read(KEY_PACKAGE_LABEL, &key)
    }

    fn psk<PskBundle: traits::PskBundle<CURRENT_VERSION>, PskId: traits::PskId<CURRENT_VERSION>>(
        &self,
        psk_id: &PskId,
    ) -> Result<Option<PskBundle>, Self::Error> {
        self.read(PSK_LABEL, &serde_json::to_vec(&psk_id)?)
    }

    fn encryption_key_pair<
        HpkeKeyPair: traits::HpkeKeyPair<CURRENT_VERSION>,
        EncryptionKey: traits::EncryptionKey<CURRENT_VERSION>,
    >(
        &self,
        public_key: &EncryptionKey,
    ) -> Result<Option<HpkeKeyPair>, Self::Error> {
        self.read(ENCRYPTION_KEY_PAIR_LABEL, &serde_json::to_vec(public_key)?)
    }

    fn delete_signature_key_pair<
        SignaturePublicKeuy: traits::SignaturePublicKey<CURRENT_VERSION>,
    >(
        &self,
        public_key: &SignaturePublicKeuy,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(SIGNATURE_KEY_PAIR_LABEL, &serde_json::to_vec(public_key)?)
    }

    fn delete_encryption_key_pair<EncryptionKey: traits::EncryptionKey<CURRENT_VERSION>>(
        &self,
        public_key: &EncryptionKey,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(ENCRYPTION_KEY_PAIR_LABEL, &serde_json::to_vec(&public_key)?)
    }

    fn delete_key_package<KeyPackageRef: traits::HashReference<CURRENT_VERSION>>(
        &self,
        hash_ref: &KeyPackageRef,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(KEY_PACKAGE_LABEL, &serde_json::to_vec(&hash_ref)?)
    }

    fn delete_psk<PskKey: traits::PskId<CURRENT_VERSION>>(
        &self,
        psk_id: &PskKey,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(PSK_LABEL, &serde_json::to_vec(&psk_id)?)
    }

    fn group_state<
        GroupState: traits::GroupState<CURRENT_VERSION>,
        GroupId: traits::GroupId<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<GroupState>, Self::Error> {
        self.read(GROUP_STATE_LABEL, &serde_json::to_vec(&group_id)?)
    }

    fn write_group_state<
        GroupState: traits::GroupState<CURRENT_VERSION>,
        GroupId: traits::GroupId<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        group_state: &GroupState,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            GROUP_STATE_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(group_state)?,
        )
    }

    fn delete_group_state<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(GROUP_STATE_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn message_secrets<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        MessageSecrets: traits::MessageSecrets<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<MessageSecrets>, Self::Error> {
        self.read(MESSAGE_SECRETS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_message_secrets<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        MessageSecrets: traits::MessageSecrets<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        message_secrets: &MessageSecrets,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            MESSAGE_SECRETS_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(message_secrets)?,
        )
    }

    fn delete_message_secrets<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(MESSAGE_SECRETS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn resumption_psk_store<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ResumptionPskStore: traits::ResumptionPskStore<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<ResumptionPskStore>, Self::Error> {
        self.read(RESUMPTION_PSK_STORE_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_resumption_psk_store<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ResumptionPskStore: traits::ResumptionPskStore<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        resumption_psk_store: &ResumptionPskStore,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            RESUMPTION_PSK_STORE_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(resumption_psk_store)?,
        )
    }

    fn delete_all_resumption_psk_secrets<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(RESUMPTION_PSK_STORE_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn own_leaf_index<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        LeafNodeIndex: traits::LeafNodeIndex<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<LeafNodeIndex>, Self::Error> {
        self.read(OWN_LEAF_NODE_INDEX_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_own_leaf_index<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        LeafNodeIndex: traits::LeafNodeIndex<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        own_leaf_index: &LeafNodeIndex,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            OWN_LEAF_NODE_INDEX_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(own_leaf_index)?,
        )
    }

    fn delete_own_leaf_index<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(OWN_LEAF_NODE_INDEX_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn group_epoch_secrets<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        GroupEpochSecrets: traits::GroupEpochSecrets<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<GroupEpochSecrets>, Self::Error> {
        self.read(EPOCH_SECRETS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_group_epoch_secrets<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        GroupEpochSecrets: traits::GroupEpochSecrets<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        group_epoch_secrets: &GroupEpochSecrets,
    ) -> Result<(), Self::Error> {
        self.write::<CURRENT_VERSION>(
            EPOCH_SECRETS_LABEL,
            &serde_json::to_vec(group_id)?,
            serde_json::to_vec(group_epoch_secrets)?,
        )
    }

    fn delete_group_epoch_secrets<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(EPOCH_SECRETS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_encryption_epoch_key_pairs<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        EpochKey: traits::EpochKey<CURRENT_VERSION>,
        HpkeKeyPair: traits::HpkeKeyPair<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        epoch: &EpochKey,
        leaf_index: u32,
        key_pairs: &[HpkeKeyPair],
    ) -> Result<(), Self::Error> {
        let key = epoch_key_pairs_id(group_id, epoch, leaf_index)?;
        let value = serde_json::to_vec(key_pairs)?;
        self.write::<CURRENT_VERSION>(EPOCH_KEY_PAIRS_LABEL, &key, value)
    }

    fn encryption_epoch_key_pairs<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        EpochKey: traits::EpochKey<CURRENT_VERSION>,
        HpkeKeyPair: traits::HpkeKeyPair<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        epoch: &EpochKey,
        leaf_index: u32,
    ) -> Result<Vec<HpkeKeyPair>, Self::Error> {
        let key = epoch_key_pairs_id(group_id, epoch, leaf_index)?;
        Ok(self
            .read(EPOCH_KEY_PAIRS_LABEL, &key)?
            .unwrap_or_else(Vec::new))
    }

    fn delete_encryption_epoch_key_pairs<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        EpochKey: traits::EpochKey<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        epoch: &EpochKey,
        leaf_index: u32,
    ) -> Result<(), Self::Error> {
        let key = epoch_key_pairs_id(group_id, epoch, leaf_index)?;
        self.delete::<CURRENT_VERSION>(EPOCH_KEY_PAIRS_LABEL, &key)
    }

    fn clear_proposal_queue<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ProposalRef: traits::ProposalRef<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        let proposal_refs: Vec<ProposalRef> =
            self.read_list(PROPOSAL_QUEUE_REFS_LABEL, &serde_json::to_vec(group_id)?)?;
        for proposal_ref in proposal_refs {
            let key = serde_json::to_vec(&(group_id, proposal_ref))?;
            self.delete::<CURRENT_VERSION>(QUEUED_PROPOSAL_LABEL, &key)?;
        }
        self.delete::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn mls_group_join_config<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        MlsGroupJoinConfig: traits::MlsGroupJoinConfig<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Option<MlsGroupJoinConfig>, Self::Error> {
        self.read(JOIN_CONFIG_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn write_mls_join_config<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        MlsGroupJoinConfig: traits::MlsGroupJoinConfig<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        config: &MlsGroupJoinConfig,
    ) -> Result<(), Self::Error> {
        let key = serde_json::to_vec(group_id)?;
        let value = serde_json::to_vec(config)?;

        self.write::<CURRENT_VERSION>(JOIN_CONFIG_LABEL, &key, value)
    }

    fn own_leaf_nodes<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        LeafNode: traits::LeafNode<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
    ) -> Result<Vec<LeafNode>, Self::Error> {
        self.read_list(OWN_LEAF_NODES_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn append_own_leaf_node<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        LeafNode: traits::LeafNode<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        leaf_node: &LeafNode,
    ) -> Result<(), Self::Error> {
        let key = serde_json::to_vec(group_id)?;
        let value = serde_json::to_vec(leaf_node)?;
        self.append::<CURRENT_VERSION>(OWN_LEAF_NODES_LABEL, &key, value)
    }

    fn delete_own_leaf_nodes<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(OWN_LEAF_NODES_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn delete_group_config<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(JOIN_CONFIG_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn delete_tree<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(TREE_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn delete_confirmation_tag<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(CONFIRMATION_TAG_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn delete_context<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(GROUP_CONTEXT_LABEL, &serde_json::to_vec(group_id)?)
    }

    fn delete_interim_transcript_hash<GroupId: traits::GroupId<CURRENT_VERSION>>(
        &self,
        group_id: &GroupId,
    ) -> Result<(), Self::Error> {
        self.delete::<CURRENT_VERSION>(
            INTERIM_TRANSCRIPT_HASH_LABEL,
            &serde_json::to_vec(group_id)?,
        )
    }

    fn remove_proposal<
        GroupId: traits::GroupId<CURRENT_VERSION>,
        ProposalRef: traits::ProposalRef<CURRENT_VERSION>,
    >(
        &self,
        group_id: &GroupId,
        proposal_ref: &ProposalRef,
    ) -> Result<(), Self::Error> {
        let queue_key = serde_json::to_vec(group_id)?;
        let queue_value = serde_json::to_vec(proposal_ref)?;
        self.delete_list::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &queue_key, &queue_value)?;
        let proposal_key = serde_json::to_vec(&(group_id, proposal_ref))?;
        self.delete::<CURRENT_VERSION>(QUEUED_PROPOSAL_LABEL, &proposal_key)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use openmls_traits::storage::{self, traits, StorageProvider};
    use serde::{Deserialize, Serialize};
    use std::collections::BTreeMap;
    use std::sync::Mutex;

    #[derive(Debug)]
    struct BackendFailure;

    #[derive(Default)]
    struct RecordingBackend {
        rows: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<Vec<u8>>>>,
        calls: Mutex<Vec<Call>>,
    }

    #[derive(Clone, Debug, PartialEq, Eq)]
    enum Call {
        Read,
        ReadList,
        Write,
        Append,
        Delete,
        DeleteList,
    }

    impl RecordingBackend {
        fn record(&self, call: Call) {
            self.calls.lock().unwrap().push(call);
        }

        fn calls(&self) -> Vec<Call> {
            self.calls.lock().unwrap().clone()
        }
    }

    impl MlsStorageBackend for RecordingBackend {
        type Error = BackendFailure;

        fn read(&self, label: &[u8], key: &[u8]) -> Result<Option<Vec<u8>>, Self::Error> {
            self.record(Call::Read);
            Ok(self
                .rows
                .lock()
                .unwrap()
                .get(&(label.to_vec(), key.to_vec()))
                .and_then(|values| values.first().cloned()))
        }

        fn read_list(&self, label: &[u8], key: &[u8]) -> Result<Vec<Vec<u8>>, Self::Error> {
            self.record(Call::ReadList);
            Ok(self
                .rows
                .lock()
                .unwrap()
                .get(&(label.to_vec(), key.to_vec()))
                .cloned()
                .unwrap_or_default())
        }

        fn write(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
            self.record(Call::Write);
            self.rows
                .lock()
                .unwrap()
                .insert((label.to_vec(), key.to_vec()), vec![value]);
            Ok(())
        }

        fn append(&self, label: &[u8], key: &[u8], value: Vec<u8>) -> Result<(), Self::Error> {
            self.record(Call::Append);
            self.rows
                .lock()
                .unwrap()
                .entry((label.to_vec(), key.to_vec()))
                .or_default()
                .push(value);
            Ok(())
        }

        fn delete(&self, label: &[u8], key: &[u8]) -> Result<(), Self::Error> {
            self.record(Call::Delete);
            self.rows
                .lock()
                .unwrap()
                .remove(&(label.to_vec(), key.to_vec()));
            Ok(())
        }

        fn delete_list(&self, label: &[u8], key: &[u8], value: &[u8]) -> Result<(), Self::Error> {
            self.record(Call::DeleteList);
            let mut rows = self.rows.lock().unwrap();
            let row_key = (label.to_vec(), key.to_vec());
            let should_remove = if let Some(values) = rows.get_mut(&row_key) {
                if let Some(index) = values.iter().position(|item| item == value) {
                    values.remove(index);
                }
                values.is_empty()
            } else {
                false
            };
            if should_remove {
                rows.remove(&row_key);
            }
            Ok(())
        }
    }

    #[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
    struct TestGroupId(u8);

    impl storage::Key<MLS_STORAGE_PROVIDER_VERSION> for TestGroupId {}
    impl traits::GroupId<MLS_STORAGE_PROVIDER_VERSION> for TestGroupId {}

    #[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
    struct TestTree(Vec<u8>);

    impl storage::Entity<MLS_STORAGE_PROVIDER_VERSION> for TestTree {}
    impl traits::TreeSync<MLS_STORAGE_PROVIDER_VERSION> for TestTree {}

    #[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
    struct TestProposalRef(u8);

    impl storage::Key<MLS_STORAGE_PROVIDER_VERSION> for TestProposalRef {}
    impl storage::Entity<MLS_STORAGE_PROVIDER_VERSION> for TestProposalRef {}
    impl traits::ProposalRef<MLS_STORAGE_PROVIDER_VERSION> for TestProposalRef {}

    #[derive(Clone, Debug, Deserialize, Eq, PartialEq, Serialize)]
    struct TestProposal(Vec<u8>);

    impl storage::Entity<MLS_STORAGE_PROVIDER_VERSION> for TestProposal {}
    impl traits::QueuedProposal<MLS_STORAGE_PROVIDER_VERSION> for TestProposal {}

    type Provider = MlsStorageProvider<RecordingBackend>;

    #[test]
    fn provider_is_pinned_and_delegates_singletons_without_local_storage() {
        let provider = Provider::new(RecordingBackend::default());
        let group_id = TestGroupId(7);
        let tree = TestTree(vec![1, 2, 3]);

        assert_eq!(
            <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::version(),
            MLS_STORAGE_PROVIDER_VERSION
        );
        <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::write_tree(
            &provider, &group_id, &tree,
        )
        .unwrap();
        assert_eq!(
            <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::tree::<
                TestGroupId,
                TestTree,
            >(&provider, &group_id,)
            .unwrap(),
            Some(tree)
        );

        let calls = provider.backend().calls();
        assert_eq!(calls, vec![Call::Write, Call::Read]);
        let rows = provider.backend().rows.lock().unwrap();
        let ((label, key), values) = rows.iter().next().unwrap();
        assert_eq!(label.as_slice(), b"Tree");
        assert!(key.ends_with(&MLS_STORAGE_PROVIDER_VERSION.to_be_bytes()));
        assert_eq!(values.len(), 1);
    }

    #[test]
    fn unknown_provider_version_is_not_reinterpreted_as_current_state() {
        let provider = Provider::new(RecordingBackend::default());
        let group_id = TestGroupId(11);
        let mut unknown_key = serde_json::to_vec(&group_id).unwrap();
        unknown_key.extend_from_slice(&2u16.to_be_bytes());
        provider.backend().rows.lock().unwrap().insert(
            (b"Tree".to_vec(), unknown_key),
            vec![serde_json::to_vec(&TestTree(vec![9])).unwrap()],
        );

        assert_eq!(
            <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::tree::<
                TestGroupId,
                TestTree,
            >(&provider, &group_id,)
            .unwrap(),
            None,
            "a row from an unknown provider version must not be reinterpreted",
        );
    }

    #[test]
    fn proposal_queue_uses_authenticated_item_deletion_and_hard_deletes_proposal() {
        let provider = Provider::new(RecordingBackend::default());
        let group_id = TestGroupId(9);
        let proposal_ref = TestProposalRef(4);
        let proposal = TestProposal(vec![8, 9]);

        <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::queue_proposal(
            &provider,
            &group_id,
            &proposal_ref,
            &proposal,
        )
        .unwrap();
        assert_eq!(
            <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::queued_proposals::<
                TestGroupId,
                TestProposalRef,
                TestProposal,
            >(&provider, &group_id)
            .unwrap(),
            vec![(proposal_ref.clone(), proposal)]
        );

        <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::remove_proposal(
            &provider,
            &group_id,
            &proposal_ref,
        )
        .unwrap();
        assert!(
            <Provider as StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>::queued_proposals::<
                TestGroupId,
                TestProposalRef,
                TestProposal,
            >(&provider, &group_id)
            .unwrap()
            .is_empty()
        );
        assert!(provider.backend().calls().contains(&Call::DeleteList));
        assert!(provider.backend().calls().contains(&Call::Delete));
    }

    #[test]
    fn adapter_debug_and_display_do_not_include_backend_error_text() {
        let error = MlsStorageError::<String>::Backend("secret-looking backend detail".to_owned());
        let debug = format!("{error:?}");
        let display = error.to_string();
        assert!(!debug.contains("secret-looking"));
        assert!(!display.contains("secret-looking"));
        assert_eq!(display, "MLS storage backend failure");
    }

    #[allow(dead_code)]
    fn storage_provider_error_is_object_safe_for_openmls() {
        fn assert_provider_error<T: StorageProvider<MLS_STORAGE_PROVIDER_VERSION>>() {}
        assert_provider_error::<Provider>();
    }
}
