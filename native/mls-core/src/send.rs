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

use crate::receive::{
    fence_marker, group_deletion_tombstone_key, group_is_deleted, receive_fence_key,
    validate_existing_fence, NativeOpenMlsProvider, StagedMlsStorageBackend,
};
use crate::storage::{
    ForeignMlsStorageBackend, MlsStorageBackendBridge, MlsStorageProvider,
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

/// Payload-free errors returned by the native outbound operation.
#[derive(Debug, uniffi::Error)]
pub enum MlsNativeOutgoingError {
    InvalidInput,
    ProviderUnavailable,
    GroupUnavailable,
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
            Self::MessageInvalid => "message_invalid",
            Self::OperationUnavailable => "operation_unavailable",
            Self::InternalFailure => "internal_failure",
        };
        formatter.write_str(code)
    }
}

impl std::error::Error for MlsNativeOutgoingError {}

/// Exact candidate returned by the staged outbound OpenMLS operation.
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
    active_groups: Mutex<Vec<Vec<u8>>>,
    next_operation: AtomicU64,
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
                active_groups: Mutex::new(Vec::new()),
                next_operation: AtomicU64::new(1),
            }))
        })
    }

    /// Stages one application message without flushing provider state.
    pub fn prepare_application_message(
        &self,
        account_id: String,
        conversation_id: String,
        local_device_id: String,
        client_message_id: String,
        group_id: Vec<u8>,
        plaintext: Vec<u8>,
    ) -> Result<MlsNativeOutgoingResult, MlsNativeOutgoingError> {
        let mut claimed_group = false;
        let result = outgoing_boundary(|| {
            validate_prepare_input(
                &self.bound_device_id,
                &account_id,
                &conversation_id,
                &local_device_id,
                &client_message_id,
                &group_id,
                &plaintext,
            )?;
            let mut active_groups = self
                .active_groups
                .lock()
                .map_err(|_| MlsNativeOutgoingError::InternalFailure)?;
            if active_groups.iter().any(|active| active == &group_id) {
                return Err(MlsNativeOutgoingError::OperationUnavailable);
            }
            active_groups.push(group_id.clone());
            claimed_group = true;
            self.prepare_inner(
                account_id,
                conversation_id,
                local_device_id,
                client_message_id,
                group_id.clone(),
                plaintext,
            )
        });
        if result.is_err() && claimed_group {
            if let Ok(mut active) = self.active_groups.lock() {
                active.retain(|group| group != &group_id);
            }
        }
        result
    }

    /// Flushes one staged provider operation after the application boundary has returned Applied.
    pub fn commit_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeOutgoingError> {
        let staged = self
            .pending
            .lock()
            .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
            .remove(&operation_id)
            .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
        let group_id = staged.group_id.clone();
        let result = outgoing_boundary(|| self.commit_staged(&staged));
        if result.is_ok() {
            self.release_group(&group_id);
        } else {
            self.restore_pending(operation_id, staged);
        }
        result
    }

    /// Discards a candidate whose application transaction was refused before provider flush.
    pub fn discard_application_message(
        &self,
        operation_id: String,
    ) -> Result<(), MlsNativeOutgoingError> {
        let staged = self
            .pending
            .lock()
            .map_err(|_| MlsNativeOutgoingError::InternalFailure)?
            .remove(&operation_id)
            .ok_or(MlsNativeOutgoingError::OperationUnavailable)?;
        let group_id = staged.group_id.clone();
        let result = outgoing_boundary(|| {
            if group_is_deleted(
                staged.storage.host(),
                &group_deletion_tombstone_key(&staged.group_id),
            )
            .map_err(map_receive_error)?
            {
                return Err(MlsNativeOutgoingError::GroupUnavailable);
            }
            staged
                .storage
                .host()
                .write(
                    crate::receive::RECEIVE_FENCE_LABEL,
                    &receive_fence_key(&staged.group_id),
                    staged.pre_marker.clone(),
                )
                .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)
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
    fn prepare_inner(
        &self,
        account_id: String,
        conversation_id: String,
        local_device_id: String,
        client_message_id: String,
        group_id: Vec<u8>,
        plaintext: Vec<u8>,
    ) -> Result<MlsNativeOutgoingResult, MlsNativeOutgoingError> {
        let host = Arc::new(ForeignMlsStorageBackend::new(self.backend.clone()));
        if group_is_deleted(
            host.as_ref(),
            &group_deletion_tombstone_key(&group_id),
        )
        .map_err(map_receive_error)?
        {
            return Err(MlsNativeOutgoingError::GroupUnavailable);
        }
        let fence_key = receive_fence_key(&group_id);
        let existing_fence =
            validate_existing_fence(host.as_ref(), &fence_key).map_err(map_receive_error)?;
        let staged = StagedMlsStorageBackend::new(host.clone());
        let provider = NativeOpenMlsProvider {
            crypto: openmls_rust_crypto::RustCrypto::default(),
            storage: MlsStorageProvider::new(staged.clone()),
        };
        let openmls_group_id = openmls::prelude::GroupId::from_slice(&group_id);
        let mut group = MlsGroup::load(provider.storage(), &openmls_group_id)
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?
            .ok_or(MlsNativeOutgoingError::GroupUnavailable)?;
        let loaded_state_digest = staged.state_digest();
        if let Some((_, expected_digest)) = existing_fence.as_ref() {
            if expected_digest != &loaded_state_digest {
                return Err(MlsNativeOutgoingError::ProviderUnavailable);
            }
        }

        let authenticated_data = TransportAadContext {
            account_id: &account_id,
            conversation_id: &conversation_id,
            group_id: &group_id,
            sender_device_id: &local_device_id,
            client_message_id: &client_message_id,
        }
        .authenticated_data()
        .map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
        group.set_aad(authenticated_data.clone());
        let (signature_key, signature_algorithm) = {
            let own_leaf = group
                .own_leaf_node()
                .ok_or(MlsNativeOutgoingError::GroupUnavailable)?;
            (
                own_leaf.signature_key().as_slice().to_vec(),
                group.ciphersuite().signature_algorithm(),
            )
        };
        let signer = SignatureKeyPair::read(
            provider.storage(),
            &signature_key,
            signature_algorithm,
        )
        .ok_or(MlsNativeOutgoingError::ProviderUnavailable)?;
        let created = group.create_message(&provider, &signer, &plaintext);
        // The serialized MLS message is the durable candidate; the application plaintext is not.
        plaintext.fill(0);
        let message = created
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?
            .tls_serialize_detached()
            .map_err(|_| MlsNativeOutgoingError::MessageInvalid)?;
        let pre_digest = loaded_state_digest;
        let post_digest = staged.state_digest();
        if pre_digest == post_digest {
            return Err(MlsNativeOutgoingError::ProviderUnavailable);
        }
        let pre_marker = fence_marker(0, &pre_digest);
        let post_marker = fence_marker(2, &post_digest);
        host.write(
            crate::receive::RECEIVE_FENCE_LABEL,
            &fence_key,
            pre_marker.clone(),
        )
        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;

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
                },
            );

        Ok(MlsNativeOutgoingResult {
            operation_id,
            serialized_message: message.clone(),
            authenticated_data,
            epoch: i64::try_from(group.epoch().as_u64())
                .map_err(|_| MlsNativeOutgoingError::InvalidInput)?,
            serialized_group_state: post_marker,
            pre_state_digest: pre_digest,
            post_state_digest: post_digest,
            content_digest: Sha256::digest(message).to_vec(),
        })
    }

    fn commit_staged(&self, staged: &StagedOutgoing) -> Result<(), MlsNativeOutgoingError> {
        if group_is_deleted(
            staged.storage.host(),
            &group_deletion_tombstone_key(&staged.group_id),
        )
        .map_err(map_receive_error)?
        {
            return Err(MlsNativeOutgoingError::GroupUnavailable);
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
            .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)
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
    use crate::storage::MlsStorageBridgeError;
    use openmls::prelude::*;
    use openmls_rust_crypto::RustCrypto;
    use std::collections::BTreeMap;
    use tls_codec::Deserialize as _;

    #[derive(Debug, Default)]
    struct MemoryBridge {
        singletons: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<u8>>>,
        lists: Mutex<BTreeMap<(Vec<u8>, Vec<u8>), Vec<Vec<u8>>>>,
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
            self.singletons
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label.clone(), key.clone()));
            self.lists
                .lock()
                .map_err(|_| MlsStorageBridgeError::Unavailable)?
                .remove(&(label, key));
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
        signing_key.store(provider.storage()).expect("store signing key");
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
            .expect("discard must restore the pre-operation fence");
    }

    #[test]
    fn operation_ids_are_not_a_substitute_for_the_exact_wire_payload() {
        let context = TransportAadContext {
            account_id: "account-a",
            conversation_id: "conversation-a",
            group_id: &[1, 2, 3],
            sender_device_id: "device-a",
            client_message_id: "client-a",
        };
        let aad = context.authenticated_data().expect("valid context");
        assert!(!aad.is_empty());
        assert_ne!(aad, b"device-a-1");
    }
}
