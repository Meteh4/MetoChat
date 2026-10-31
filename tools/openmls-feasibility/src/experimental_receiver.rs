//! Feature-gated receiving experiment. It refuses mismatched outer routing/identity fields and
//! stores an authenticated, locally sealed history record in the SAME transaction as OpenMLS's
//! receive ratchet. The MLS SQLite provider itself still stores secret keys in cleartext on disk.
//! Do not use this as an app store, a device directory, or a deployable receive protocol.

use openmls::prelude::{tls_codec::Deserialize, *};
use rusqlite::{params, OptionalExtension};

use crate::experimental_sender::{
    ApplicationPayload, ExperimentalDevice, SendError, SendTransaction, EXPERIMENTAL_VERSION,
    MAX_CONTENT,
};

const MAX_WIRE: usize = 256 * 1024;
const NONCE_SIZE: usize = 12;
const TAG_SIZE: usize = 16;
const LOCAL_CACHE_DOMAIN: &[u8] = b"metochat-experimental-received-cache-v1\0";

#[derive(Debug, PartialEq, Eq)]
pub enum ReceiveError {
    Storage,
    InvalidInput,
    UnboundConversation,
    MissingGroup,
    InactiveGroup,
    StaleEpoch,
    UntrustedMember,
    InvalidWire,
    WrongSender,
    EnvelopeMismatch,
    UnsupportedMessage,
    ReplayConflict,
    CorruptHistory,
    LocalHistoryUnavailable,
}

impl From<rusqlite::Error> for ReceiveError {
    fn from(_: rusqlite::Error) -> Self {
        Self::Storage
    }
}

impl From<SendError> for ReceiveError {
    fn from(error: SendError) -> Self {
        match error {
            SendError::Storage => Self::Storage,
            SendError::UnboundConversation => Self::UnboundConversation,
            SendError::UntrustedMember | SendError::DuplicateMember | SendError::WrongSigner => {
                Self::UntrustedMember
            }
            _ => Self::InvalidWire,
        }
    }
}

#[derive(PartialEq, Eq)]
pub struct ReceivedContent {
    pub sender_credential: Vec<u8>,
    pub epoch: u64,
    pub content: Vec<u8>,
}

// Debug output must never print decrypted user content, including in a failing test assertion.
impl std::fmt::Debug for ReceivedContent {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.debug_struct("ReceivedContent")
            .field("epoch", &self.epoch)
            .field("content_length", &self.content.len())
            .finish_non_exhaustive()
    }
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReceiveOutcome {
    Applied(ReceivedContent),
    Duplicate(ReceivedContent),
}

struct CachedRow {
    conversation_id: Vec<u8>,
    epoch: Vec<u8>,
    version: i64,
    sender_credential: Vec<u8>,
    sender_signature_key: Vec<u8>,
    wire: Vec<u8>,
    sealed_content: Vec<u8>,
}

impl ExperimentalDevice {
    /// Accepts only an MLS application message for this *locally bound* group and current epoch.
    /// A cache key from the host's protected storage is required to avoid losing plaintext on
    /// restart after MLS has consumed the receive ratchet. No key is saved in this SQLite file.
    /// The caller must authenticate the device directory separately, before using the pins.
    /// This method does not process commits or past-epoch deliveries; it fails closed instead.
    pub fn receive(
        &self,
        group_id: &GroupId,
        conversation_id: [u8; 16],
        client_id: [u8; 16],
        claimed_sender: &[u8],
        wire: &[u8],
        local_cache_key: &[u8; 32],
    ) -> Result<ReceiveOutcome, ReceiveError> {
        if conversation_id == [0; 16] || client_id == [0; 16]
            || group_id.as_slice().is_empty() || group_id.as_slice().len() > 256
            || claimed_sender.is_empty() || claimed_sender.len() > 256
            || wire.is_empty() || wire.len() > MAX_WIRE
        {
            return Err(ReceiveError::InvalidInput);
        }
        let transaction = SendTransaction::begin(&self.connection).map_err(ReceiveError::from)?;
        self.check_binding(&conversation_id, group_id.as_slice())
            .map_err(ReceiveError::from)?;

        let saved: Option<CachedRow> = self.connection.query_row(
            "select conversation_id, epoch, version, sender_credential, sender_signature_key, \
             wire, sealed_content from experimental_inbox where group_id = ?1 and client_id = ?2",
            params![group_id.as_slice(), client_id.as_slice()],
            |row| Ok(CachedRow {
                conversation_id: row.get(0)?,
                epoch: row.get(1)?,
                version: row.get(2)?,
                sender_credential: row.get(3)?,
                sender_signature_key: row.get(4)?,
                wire: row.get(5)?,
                sealed_content: row.get(6)?,
            }),
        ).optional()?;
        if let Some(saved) = saved {
            if saved.version != i64::from(EXPERIMENTAL_VERSION) || saved.epoch.len() != 8
                || saved.sender_credential.is_empty() || saved.sender_signature_key.is_empty()
                || saved.sealed_content.len() > MAX_CONTENT + NONCE_SIZE + TAG_SIZE
            {
                return Err(ReceiveError::CorruptHistory);
            }
            if saved.conversation_id.as_slice() != conversation_id.as_slice()
                || saved.sender_credential.as_slice() != claimed_sender
                || saved.wire.as_slice() != wire
            {
                return Err(ReceiveError::ReplayConflict);
            }
            // A changed pin must not turn an old message into a silently trusted new delivery.
            let pinned: Option<Vec<u8>> = self.connection.query_row(
                "select signature_key from experimental_device_pins where credential = ?1",
                params![claimed_sender],
                |row| row.get(0),
            ).optional()?;
            if pinned.as_deref() != Some(saved.sender_signature_key.as_slice()) {
                return Err(ReceiveError::UntrustedMember);
            }
            let epoch = u64::from_be_bytes(saved.epoch.as_slice().try_into()
                .map_err(|_| ReceiveError::CorruptHistory)?);
            let aad = cache_aad(
                group_id.as_slice(), &conversation_id, &client_id, epoch, claimed_sender,
                &saved.sender_signature_key, wire,
            );
            let content = open_local(self, local_cache_key, &aad, &saved.sealed_content)?;
            transaction.commit().map_err(ReceiveError::from)?;
            return Ok(ReceiveOutcome::Duplicate(ReceivedContent {
                sender_credential: saved.sender_credential,
                epoch,
                content,
            }));
        }
        // Detect the same MLS ciphertext routed under a different client id before decrypting it.
        let other_id: Option<Vec<u8>> = self.connection.query_row(
            "select client_id from experimental_inbox where group_id = ?1 and wire = ?2",
            params![group_id.as_slice(), wire],
            |row| row.get(0),
        ).optional()?;
        if other_id.is_some() {
            return Err(ReceiveError::ReplayConflict);
        }

        let mut group = MlsGroup::load(self.storage(), group_id)
            .map_err(|_| ReceiveError::Storage)?
            .ok_or(ReceiveError::MissingGroup)?;
        if !group.is_active() {
            return Err(ReceiveError::InactiveGroup);
        }
        self.trusted_roster(&group).map_err(ReceiveError::from)?;
        let incoming = MlsMessageIn::tls_deserialize_exact(wire)
            .map_err(|_| ReceiveError::InvalidWire)?
            .try_into_protocol_message()
            .map_err(|_| ReceiveError::UnsupportedMessage)?;
        if incoming.group_id() != group_id {
            return Err(ReceiveError::EnvelopeMismatch);
        }
        if incoming.is_handshake_message() {
            return Err(ReceiveError::UnsupportedMessage);
        }
        if incoming.epoch() != group.epoch() {
            // Supporting delayed messages after an epoch change needs an authenticated *historic*
            // device-key roster. The current group tree alone cannot validate the old signer.
            return Err(ReceiveError::StaleEpoch);
        }
        let epoch = incoming.epoch().as_u64();
        let processed = group.process_message(self, incoming)
            .map_err(|_| ReceiveError::InvalidWire)?;
        let sender_leaf = match processed.sender() {
            Sender::Member(index) => *index,
            _ => return Err(ReceiveError::WrongSender),
        };
        let member = group.members().find(|member| member.index == sender_leaf)
            .ok_or(ReceiveError::WrongSender)?;
        let sender_credential = processed.credential().serialized_content().to_vec();
        if &member.credential != processed.credential()
            || sender_credential.as_slice() != claimed_sender
        {
            return Err(ReceiveError::WrongSender);
        }
        let signature_key = member.signature_key;
        let opened = match processed.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => message.into_bytes(),
            _ => return Err(ReceiveError::UnsupportedMessage),
        };
        let payload = ApplicationPayload::decode(&opened)
            .map_err(|_| ReceiveError::EnvelopeMismatch)?;
        if payload.conversation_id != conversation_id || payload.client_id != client_id
            || payload.epoch != epoch
        {
            return Err(ReceiveError::EnvelopeMismatch);
        }
        let content = payload.content.to_vec();
        let aad = cache_aad(
            group_id.as_slice(), &conversation_id, &client_id, epoch, &sender_credential,
            &signature_key, wire,
        );
        let sealed = seal_local(self, local_cache_key, &aad, &content)?;
        self.connection.execute(
            "insert into experimental_inbox \
             (group_id, client_id, conversation_id, epoch, version, sender_credential, \
              sender_signature_key, wire, sealed_content) \
             values (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![
                group_id.as_slice(), client_id.as_slice(), conversation_id.as_slice(),
                epoch.to_be_bytes().as_slice(), i64::from(EXPERIMENTAL_VERSION),
                &sender_credential, &signature_key, wire, &sealed,
            ],
        )?;
        // Only after the MLS ratchet AND protected local content are durable may the host
        // acknowledge receipt or expose plaintext to the UI. Any error drops the group and rolls
        // back both writes, so the same ciphertext can be received again after restart.
        transaction.commit().map_err(ReceiveError::from)?;
        Ok(ReceiveOutcome::Applied(ReceivedContent {
            sender_credential,
            epoch,
            content,
        }))
    }
}

fn cache_aad(
    group_id: &[u8], conversation_id: &[u8; 16], client_id: &[u8; 16], epoch: u64,
    sender_credential: &[u8], signature_key: &[u8], wire: &[u8],
) -> Vec<u8> {
    let mut aad = LOCAL_CACHE_DOMAIN.to_vec();
    let epoch_bytes = epoch.to_be_bytes();
    for part in [
        group_id, conversation_id.as_slice(), client_id.as_slice(), epoch_bytes.as_slice(),
        sender_credential, signature_key, wire,
    ] {
        aad.extend_from_slice(&(part.len() as u32).to_be_bytes());
        aad.extend_from_slice(part);
    }
    aad
}

fn seal_local(
    device: &ExperimentalDevice, key: &[u8; 32], aad: &[u8], content: &[u8],
) -> Result<Vec<u8>, ReceiveError> {
    let nonce = device.rand().random_vec(NONCE_SIZE)
        .map_err(|_| ReceiveError::LocalHistoryUnavailable)?;
    let cipher = device.crypto().aead_encrypt(
        AeadType::Aes256Gcm, key, content, &nonce, aad,
    ).map_err(|_| ReceiveError::LocalHistoryUnavailable)?;
    let mut sealed = Vec::with_capacity(NONCE_SIZE + cipher.len());
    sealed.extend_from_slice(&nonce);
    sealed.extend_from_slice(&cipher);
    Ok(sealed)
}

fn open_local(
    device: &ExperimentalDevice, key: &[u8; 32], aad: &[u8], sealed: &[u8],
) -> Result<Vec<u8>, ReceiveError> {
    if sealed.len() < NONCE_SIZE + TAG_SIZE + 1 {
        return Err(ReceiveError::CorruptHistory);
    }
    let content = device.crypto().aead_decrypt(
        AeadType::Aes256Gcm, key, &sealed[NONCE_SIZE..], &sealed[..NONCE_SIZE], aad,
    ).map_err(|_| ReceiveError::LocalHistoryUnavailable)?;
    if content.is_empty() || content.len() > MAX_CONTENT {
        return Err(ReceiveError::CorruptHistory);
    }
    Ok(content)
}

#[cfg(test)]
mod tests {
    use super::*;
    use openmls_basic_credential::SignatureKeyPair;
    use std::path::PathBuf;

    const CONVERSATION: [u8; 16] = [0x11; 16];
    const FIRST: [u8; 16] = [0x22; 16];
    const SECOND: [u8; 16] = [0x33; 16];
    const THIRD: [u8; 16] = [0x44; 16];
    const LOCAL_KEY: [u8; 32] = [0x91; 32]; // Test fixture only; NOT an application key.
    const ALICE: &[u8] = b"alice/device-1";
    const BOB: &[u8] = b"bob/device-1";

    struct Fixture {
        alice: ExperimentalDevice,
        alice_signer: SignatureKeyPair,
        bob: ExperimentalDevice,
        bob_path: PathBuf,
        group_id: GroupId,
        _temporary: tempfile::TempDir,
    }

    fn fixture() -> Fixture {
        fixture_with_bob(|path| ExperimentalDevice::open(path).unwrap())
    }

    fn fixture_with_bob(open_bob: impl FnOnce(&std::path::Path) -> ExperimentalDevice) -> Fixture {
        let temporary = tempfile::tempdir().unwrap();
        let alice_path = temporary.path().join("alice.sqlite");
        let bob_path = temporary.path().join("bob.sqlite");
        let alice = ExperimentalDevice::open(&alice_path).unwrap();
        let bob = open_bob(&bob_path);
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        let bob_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        alice_signer.store(alice.storage()).unwrap();
        bob_signer.store(bob.storage()).unwrap();
        let alice_credential = CredentialWithKey {
            credential: BasicCredential::new(ALICE.to_vec()).into(),
            signature_key: alice_signer.to_public_vec().into(),
        };
        let bob_credential = CredentialWithKey {
            credential: BasicCredential::new(BOB.to_vec()).into(),
            signature_key: bob_signer.to_public_vec().into(),
        };
        let bob_package = KeyPackage::builder()
            .build(suite, &bob, &bob_signer, bob_credential).unwrap();
        let config = MlsGroupCreateConfig::builder().ciphersuite(suite)
            .use_ratchet_tree_extension(true).build();
        let mut group = MlsGroup::new_with_group_id(
            &alice, &alice_signer, &config,
            GroupId::from_slice(b"metochat-experimental-receiver"), alice_credential,
        ).unwrap();
        let group_id = group.group_id().clone();
        let (_commit, welcome, _) = group.add_members(
            &alice, &alice_signer, &[bob_package.key_package().clone()],
        ).unwrap();
        group.merge_pending_commit(&alice).unwrap();
        let welcome = match MlsMessageIn::tls_deserialize_exact(welcome.to_bytes().unwrap())
            .unwrap().extract()
        {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("expected MLS Welcome"),
        };
        let join_config = MlsGroupJoinConfig::builder().use_ratchet_tree_extension(true).build();
        let bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
            .unwrap().into_group(&bob).unwrap();
        drop(bob_group);
        drop(group);
        for device in [&alice, &bob] {
            device.connection.execute(
                "insert into experimental_group_bindings(conversation_id, group_id) values (?1, ?2)",
                params![CONVERSATION.as_slice(), group_id.as_slice()],
            ).unwrap();
            for (credential, key) in [
                (ALICE, alice_signer.to_public_vec()), (BOB, bob_signer.to_public_vec()),
            ] {
                device.connection.execute(
                    "insert into experimental_device_pins(credential, signature_key) values (?1, ?2)",
                    params![credential, key],
                ).unwrap();
            }
        }
        Fixture { alice, alice_signer, bob, bob_path, group_id, _temporary: temporary }
    }

    fn send(fixture: &Fixture, id: [u8; 16], content: &[u8]) -> Vec<u8> {
        fixture.alice.prepare(
            &fixture.alice_signer, &fixture.group_id, CONVERSATION, id, content,
        ).unwrap().wire
    }

    fn receive(fixture: &Fixture, id: [u8; 16], wire: &[u8]) -> Result<ReceiveOutcome, ReceiveError> {
        fixture.bob.receive(
            &fixture.group_id, CONVERSATION, id, ALICE, wire, &LOCAL_KEY,
        )
    }

    fn persisted_secrets(fixture: &Fixture) -> Vec<u8> {
        fixture.bob.connection.query_row(
            "select group_data from openmls_group_data where data_type = 'message_secrets'",
            [], |row| row.get(0),
        ).unwrap()
    }

    #[test]
    fn receive_and_duplicate_after_restart_use_only_committed_sealed_history() {
        let mut fixture = fixture();
        let content = b"content only in protected local history";
        let wire = send(&fixture, FIRST, content);
        let result = receive(&fixture, FIRST, &wire).unwrap();
        assert_eq!(result, ReceiveOutcome::Applied(ReceivedContent {
            sender_credential: ALICE.to_vec(), epoch: 1, content: content.to_vec(),
        }));
        let sealed: Vec<u8> = fixture.bob.connection.query_row(
            "select sealed_content from experimental_inbox where client_id = ?1",
            params![FIRST.as_slice()], |row| row.get(0),
        ).unwrap();
        assert!(!sealed.windows(content.len()).any(|window| window == content));
        assert_ne!(sealed.as_slice(), content);
        drop(fixture.bob);
        fixture.bob = ExperimentalDevice::open(&fixture.bob_path).unwrap();
        assert_eq!(receive(&fixture, FIRST, &wire), Ok(ReceiveOutcome::Duplicate(ReceivedContent {
            sender_credential: ALICE.to_vec(), epoch: 1, content: content.to_vec(),
        })));
        let next = send(&fixture, SECOND, b"next generation");
        assert!(matches!(receive(&fixture, SECOND, &next), Ok(ReceiveOutcome::Applied(_))));
    }

    #[test]
    fn wrong_metadata_and_untrusted_key_do_not_consume_the_receive_ratchet() {
        let fixture = fixture();
        let wire = send(&fixture, FIRST, b"private");
        let initial = persisted_secrets(&fixture);
        assert_eq!(fixture.bob.receive(
            &fixture.group_id, [0x77; 16], FIRST, ALICE, &wire, &LOCAL_KEY,
        ), Err(ReceiveError::UnboundConversation));
        assert_eq!(receive(&fixture, SECOND, &wire), Err(ReceiveError::EnvelopeMismatch));
        assert_eq!(fixture.bob.receive(
            &fixture.group_id, CONVERSATION, FIRST, BOB, &wire, &LOCAL_KEY,
        ), Err(ReceiveError::WrongSender));
        assert_eq!(initial, persisted_secrets(&fixture));
        fixture.bob.connection.execute(
            "update experimental_device_pins set signature_key = ?1 where credential = ?2",
            params![&b"different key"[..], ALICE],
        ).unwrap();
        assert_eq!(receive(&fixture, FIRST, &wire), Err(ReceiveError::UntrustedMember));
        fixture.bob.connection.execute(
            "update experimental_device_pins set signature_key = ?1 where credential = ?2",
            params![fixture.alice_signer.to_public_vec(), ALICE],
        ).unwrap();
        assert_eq!(initial, persisted_secrets(&fixture));
        assert!(matches!(receive(&fixture, FIRST, &wire), Ok(ReceiveOutcome::Applied(_))));
        assert_eq!(receive(&fixture, SECOND, &wire), Err(ReceiveError::ReplayConflict));
    }

    #[test]
    fn cache_write_failure_rolls_back_ratchet_and_can_be_retried() {
        let fixture = fixture();
        let wire = send(&fixture, FIRST, b"not acknowledged");
        let before = persisted_secrets(&fixture);
        fixture.bob.connection.execute_batch(
            "create trigger reject_received before insert on experimental_inbox \
             begin select raise(abort, 'blocked'); end;",
        ).unwrap();
        assert_eq!(receive(&fixture, FIRST, &wire), Err(ReceiveError::Storage));
        assert_eq!(persisted_secrets(&fixture), before);
        fixture.bob.connection.execute_batch("drop trigger reject_received").unwrap();
        assert!(matches!(receive(&fixture, FIRST, &wire), Ok(ReceiveOutcome::Applied(_))));
        assert_ne!(persisted_secrets(&fixture), before);
    }

    #[test]
    fn cache_wrong_key_or_tampering_never_acknowledges_a_duplicate() {
        let fixture = fixture();
        let wire = send(&fixture, FIRST, b"protected");
        receive(&fixture, FIRST, &wire).unwrap();
        let wrong_key = [0x19; 32];
        assert_eq!(fixture.bob.receive(
            &fixture.group_id, CONVERSATION, FIRST, ALICE, &wire, &wrong_key,
        ), Err(ReceiveError::LocalHistoryUnavailable));
        fixture.bob.connection.execute(
            "update experimental_inbox set sealed_content = ?1 where client_id = ?2",
            params![&b"corrupt locally sealed record"[..], FIRST.as_slice()],
        ).unwrap();
        assert_eq!(receive(&fixture, FIRST, &wire), Err(ReceiveError::LocalHistoryUnavailable));
    }

    #[test]
    fn same_epoch_reordered_delivery_can_be_opened_without_replay() {
        let fixture = fixture();
        let first = send(&fixture, FIRST, b"first");
        let second = send(&fixture, SECOND, b"second");
        let third = send(&fixture, THIRD, b"third");
        assert!(matches!(receive(&fixture, THIRD, &third), Ok(ReceiveOutcome::Applied(_))));
        assert!(matches!(receive(&fixture, FIRST, &first), Ok(ReceiveOutcome::Applied(_))));
        assert!(matches!(receive(&fixture, SECOND, &second), Ok(ReceiveOutcome::Applied(_))));
        assert!(matches!(receive(&fixture, SECOND, &second), Ok(ReceiveOutcome::Duplicate(_))));
    }

    #[cfg(feature = "experimental-sqlcipher")]
    #[test]
    fn encrypted_mls_state_and_sealed_history_reopen_together() {
        const OWNER: [u8; 16] = [0xa1; 16];
        const DB_KEY: [u8; 32] = [0xb2; 32]; // Test fixture; supplied by a real host in the future.
        let mut fixture = fixture_with_bob(|path| {
            ExperimentalDevice::create_encrypted(path, OWNER, &DB_KEY).unwrap()
        });
        let first = send(&fixture, FIRST, b"encrypted device history");
        let applied = receive(&fixture, FIRST, &first).unwrap();
        assert!(matches!(applied, ReceiveOutcome::Applied(_)));
        drop(fixture.bob);
        let disk = std::fs::read(&fixture.bob_path).unwrap();
        assert_ne!(&disk[..16], b"SQLite format 3\0");
        assert!(!disk.windows(b"message_secrets".len())
            .any(|part| part == b"message_secrets"));
        assert_eq!(
            ExperimentalDevice::open_encrypted(&fixture.bob_path, OWNER, &[0xc3; 32]).err(),
            Some(SendError::EncryptedStoreLocked),
        );
        fixture.bob = ExperimentalDevice::open_encrypted(&fixture.bob_path, OWNER, &DB_KEY).unwrap();
        assert!(matches!(
            receive(&fixture, FIRST, &first), Ok(ReceiveOutcome::Duplicate(_)),
        ));
        let second = send(&fixture, SECOND, b"next encrypted generation");
        assert!(matches!(
            receive(&fixture, SECOND, &second), Ok(ReceiveOutcome::Applied(_)),
        ));
    }
}
