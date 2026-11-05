use super::*;
use openmls::prelude::tls_codec::Deserialize as _;
use rusqlite::params;
use std::{path::PathBuf, time::{SystemTime, UNIX_EPOCH}};

const ALICE: [u8; 16] = [0x33; 16];
const BOB: [u8; 16] = [0x44; 16];
const CONVERSATION: [u8; 16] = [0x11; 16];
const BOOTSTRAP: [u8; 16] = [0x22; 16];
const REVISION: u32 = 5;

struct Device {
    path: PathBuf,
    key: [u8; 32],
    store: MlsDeviceStore,
    member: Member,
}

impl Device {
    fn new(dir: &std::path::Path, label: &str, owner: [u8; 16], key_byte: u8, id: &str, revision: i64) -> Self {
        let path = dir.join(format!("{label}.db"));
        let key = [key_byte; 32]; // Disposable test fixtures; NEVER shipping vault keys.
        let store = MlsDeviceStore::create(&path, owner, id, &key).unwrap();
        let member = Member {
            user_id: owner, device_id: id.to_owned(), signature_key: store.signature_key(),
            directory_revision: revision,
        };
        Self { path, key, store, member }
    }

    fn reopen(&self) -> MlsDeviceStore {
        MlsDeviceStore::open(&self.path, self.member.user_id, &self.member.device_id, &self.key).unwrap()
    }
}

struct Fixture {
    _directory: tempfile::TempDir,
    alice: Device,
    bob: Device,
    tablet: Device,
    bob_package: crate::PendingPackage,
    tablet_package: crate::PendingPackage,
    members: Vec<Member>,
}

impl Fixture {
    fn new() -> Self {
        let directory = tempfile::tempdir().unwrap();
        let alice = Device::new(directory.path(), "alice", ALICE, 0x91, "alice-phone-01", 4);
        let bob = Device::new(directory.path(), "bob", BOB, 0x92, "bob-phone-01", 7);
        let tablet = Device::new(directory.path(), "tablet", BOB, 0x93, "bob-tablet-02", 7);
        let members = vec![alice.member.clone(), bob.member.clone(), tablet.member.clone()];
        let own = [crate::ObservedDevice {
            device_id: alice.member.device_id.clone(), signature_key: alice.member.signature_key,
        }];
        let peers = [bob.member.clone(), tablet.member.clone()].map(|member| crate::ObservedDevice {
            device_id: member.device_id, signature_key: member.signature_key,
        });
        for device in [&alice, &bob, &tablet] {
            assert_eq!(device.store.observe_directory(ALICE, 4, &own),
                Ok(crate::DirectoryObservation::FirstObservedUnverified));
            assert_eq!(device.store.observe_directory(BOB, 7, &peers),
                Ok(crate::DirectoryObservation::FirstObservedUnverified));
        }
        let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
        let bob_package = bob.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
        let tablet_package = tablet.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
        Self { _directory: directory, alice, bob, tablet, bob_package, tablet_package, members }
    }

    fn claimed(&self) -> Vec<ClaimedPackage> {
        [(&self.bob, &self.bob_package), (&self.tablet, &self.tablet_package)]
            .into_iter().map(|(device, package)| ClaimedPackage {
                target: PackageTarget { member: device.member.clone(), package_ref: package.reference },
                wire: package.wire.clone(),
            }).collect()
    }

    fn prepare(&self) -> Result<PreparedWelcome, BootstrapError> {
        self.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION, &self.members, &self.claimed())
    }

    fn accept(&self, device: &Device, prepared: &PreparedWelcome) -> Result<JoinOutcome, BootstrapError> {
        let package = if device.member.device_id == self.bob.member.device_id {
            &self.bob_package
        } else { &self.tablet_package };
        device.store.accept_initial(
            CONVERSATION, BOOTSTRAP, prepared.group_id, REVISION, &self.alice.member,
            &self.members, &prepared.recipients, package.reference, &prepared.wire,
        )
    }
}

#[test]
fn three_independent_encrypted_stores_reopen_the_same_signed_epoch_one_group() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    assert_eq!(prepared.roster.len(), 3);
    assert_eq!(prepared.recipients.len(), 2);
    assert_ne!(prepared.group_id, [0; 32]);
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION).unwrap(), Some(prepared.clone()));
    assert_eq!(fixture.prepare(), Err(BootstrapError::Conflict));
    assert_eq!(fixture.accept(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.accept(&fixture.tablet, &prepared), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.accept(&fixture.bob, &prepared), Ok(JoinOutcome::AlreadyStored));

    let reopened_alice = fixture.alice.reopen();
    let reopened_bob = fixture.bob.reopen();
    let reopened_tablet = fixture.tablet.reopen();
    assert_eq!(reopened_alice.load_prepared_initial(CONVERSATION).unwrap(), Some(prepared.clone()));
    assert_eq!(reopened_bob.accept_initial(CONVERSATION, BOOTSTRAP, prepared.group_id,
        REVISION, &fixture.alice.member, &fixture.members, &prepared.recipients,
        fixture.bob_package.reference, &prepared.wire), Ok(JoinOutcome::AlreadyStored));

    let group_id = GroupId::from_slice(&prepared.group_id);
    let mut alice_group = MlsGroup::load(reopened_alice.storage(), &group_id).unwrap().unwrap();
    let mut bob_group = MlsGroup::load(reopened_bob.storage(), &group_id).unwrap().unwrap();
    let mut tablet_group = MlsGroup::load(reopened_tablet.storage(), &group_id).unwrap().unwrap();
    for group in [&alice_group, &bob_group, &tablet_group] {
        assert_eq!(group.epoch().as_u64(), 1);
        assert_eq!(group.members().count(), 3);
    }
    // Cryptographic cross-device check. This is an isolated Rust test, NOT the product's
    // authenticated app send/receive implementation or Android/iOS/Desktop interop evidence.
    let signer = SignatureKeyPair::read(reopened_alice.storage(),
        &fixture.alice.member.signature_key, SUITE.signature_algorithm()).unwrap();
    let wire = alice_group.create_message(&reopened_alice, &signer, b"ciphertext from native group")
        .unwrap().to_bytes().unwrap();
    for (provider, group) in [(&reopened_bob, &mut bob_group), (&reopened_tablet, &mut tablet_group)] {
        let input = MlsMessageIn::tls_deserialize_exact(&wire).unwrap()
            .try_into_protocol_message().unwrap();
        let message = group.process_message(provider, input).unwrap();
        assert_eq!(message.credential().serialized_content(), fixture.alice.member.credential().as_slice());
        match message.into_content() {
            ProcessedMessageContent::ApplicationMessage(content) =>
                assert_eq!(content.into_bytes(), b"ciphertext from native group"),
            _ => panic!("expected an authenticated MLS application message"),
        }
    }
}

#[test]
fn offline_recipient_joins_original_welcome_after_sender_seals_epoch_one_message() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    let client = [0x41; 16];
    let content = bound_content(CONVERSATION, client, "sent while recipient was offline");
    let sealed = fixture.alice.store.prepare_application(CONVERSATION, client, &content,
        welcome.group_id, 1, REVISION).unwrap();
    let relay_row = delivery(&sealed, &fixture.alice.member, [0x51; 16], 1);
    assert!(!fixture.bob.store.has_initial_group(CONVERSATION).unwrap());
    assert_eq!(fixture.accept(&fixture.bob, &welcome), Ok(JoinOutcome::Applied));
    let reopened = fixture.bob.reopen();
    let opened = reopened.complete_application(&relay_row).unwrap();
    assert_eq!(opened.content, content);
    assert_eq!(opened.sender_device_id, fixture.alice.member.device_id);
    assert_eq!(reopened.application_cursor(CONVERSATION).unwrap(),
        Some(ApplicationCursor { delivery_order: 1, message_id: relay_row.message_id }));
    assert_eq!(fixture.accept(&fixture.tablet, &welcome), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.tablet.reopen().complete_application(&relay_row).unwrap().content, content);
}

#[test]
fn offline_initial_welcome_replays_two_author_activated_rotations_in_native_order() {
    use crate::epoch::RotationOutcome;

    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    assert!(!fixture.bob.store.has_initial_group(CONVERSATION).unwrap());

    let first_client = [0xd1; 16];
    let first_content = bound_content(CONVERSATION, first_client, "epoch one offline");
    let first = fixture.alice.store.prepare_application(CONVERSATION, first_client,
        &first_content, welcome.group_id, 1, REVISION).unwrap();
    let first_message = delivery(&first, &fixture.alice.member, [0xe1; 16], 1);
    fixture.alice.store.acknowledge_application_ordered(first_client, first_message.message_id,
        first_message.created_at_us, 1, false).unwrap();
    fixture.alice.store.stage_application(&first_message).unwrap();
    fixture.alice.store.complete_application(&first_message).unwrap();

    // Only the author merges, durably ACKs and confirms activation. Bob has not even joined
    // the initial Welcome, but keeps the original private KeyPackage on his own installation.
    let first_id = [0xd2; 16];
    let first_commit = fixture.alice.store.prepare_rotation(CONVERSATION, first_id,
        welcome.group_id, 1, REVISION).unwrap();
    let first_event = rotation_delivery(&first_commit, &fixture.alice.member, 2);
    assert_eq!(fixture.alice.store.apply_rotation(&first_event), Ok(RotationOutcome::Applied));
    fixture.alice.store.mark_rotation_acknowledged(CONVERSATION, first_id).unwrap();
    fixture.alice.store.mark_rotation_activated(CONVERSATION, first_id).unwrap();

    let second_client = [0xd3; 16];
    let second_content = bound_content(CONVERSATION, second_client, "epoch two offline");
    let second = fixture.alice.store.prepare_application(CONVERSATION, second_client,
        &second_content, welcome.group_id, 2, REVISION).unwrap();
    let second_message = delivery(&second, &fixture.alice.member, [0xe2; 16], 3);
    fixture.alice.store.acknowledge_application_ordered(second_client, second_message.message_id,
        second_message.created_at_us, 3, false).unwrap();
    fixture.alice.store.stage_application(&second_message).unwrap();
    fixture.alice.store.complete_application(&second_message).unwrap();

    let second_id = [0xd4; 16];
    let second_commit = fixture.alice.store.prepare_rotation(CONVERSATION, second_id,
        welcome.group_id, 2, REVISION).unwrap();
    let second_event = rotation_delivery(&second_commit, &fixture.alice.member, 4);
    assert_eq!(fixture.alice.store.apply_rotation(&second_event), Ok(RotationOutcome::Applied));
    fixture.alice.store.mark_rotation_acknowledged(CONVERSATION, second_id).unwrap();
    fixture.alice.store.mark_rotation_activated(CONVERSATION, second_id).unwrap();

    let third_client = [0xd5; 16];
    let third_content = bound_content(CONVERSATION, third_client, "epoch three offline");
    let third = fixture.alice.store.prepare_application(CONVERSATION, third_client,
        &third_content, welcome.group_id, 3, REVISION).unwrap();
    let third_message = delivery(&third, &fixture.alice.member, [0xe3; 16], 5);
    fixture.alice.store.acknowledge_application_ordered(third_client, third_message.message_id,
        third_message.created_at_us, 5, false).unwrap();
    fixture.alice.store.stage_application(&third_message).unwrap();
    fixture.alice.store.complete_application(&third_message).unwrap();

    // The target must join its OWN immutable epoch-1 Welcome, then consume ALL events in
    // delivery order. A hint for the latest Commit alone cannot skip an earlier signed wire.
    assert_eq!(fixture.accept(&fixture.bob, &welcome), Ok(JoinOutcome::Applied));
    let bob = fixture.bob.reopen();
    assert!(bob.apply_rotation(&second_event).is_err());
    assert_eq!(bob.application_cursor(CONVERSATION).unwrap(), None);
    bob.stage_application(&first_message).unwrap();
    assert_eq!(bob.complete_application(&first_message).unwrap().content, first_content);
    assert_eq!(bob.apply_rotation(&first_event), Ok(RotationOutcome::Applied));
    assert_eq!(bob.unacked_rotations().unwrap(), vec![(CONVERSATION, first_id)]);
    bob.mark_rotation_acknowledged(CONVERSATION, first_id).unwrap();
    bob.stage_application(&second_message).unwrap();
    assert_eq!(bob.complete_application(&second_message).unwrap().content, second_content);
    let bob = fixture.bob.reopen();
    assert_eq!(bob.apply_rotation(&second_event), Ok(RotationOutcome::Applied));
    assert_eq!(bob.unacked_rotations().unwrap(), vec![(CONVERSATION, second_id)]);
    bob.mark_rotation_acknowledged(CONVERSATION, second_id).unwrap();
    bob.stage_application(&third_message).unwrap();
    assert_eq!(bob.complete_application(&third_message).unwrap().content, third_content);
    assert_eq!(bob.application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 5);
    assert_eq!(bob.application_history(CONVERSATION, None, 20).unwrap()
        .iter().map(|opened| opened.epoch).collect::<Vec<_>>(), vec![3, 2, 1]);
    // A timed-out initial ACK can be retried AFTER those signed rotations without rolling
    // the ratchet back. A different relay envelope may never impersonate that saved join.
    assert_eq!(fixture.accept(&fixture.bob, &welcome), Ok(JoinOutcome::AlreadyStored));
    let mut reordered = fixture.members.clone();
    reordered.reverse();
    assert_eq!(fixture.bob.store.accept_initial(CONVERSATION, BOOTSTRAP,
        welcome.group_id, REVISION, &fixture.alice.member, &reordered,
        &welcome.recipients, fixture.bob_package.reference, &welcome.wire),
        Ok(JoinOutcome::AlreadyStored), "the signed roster is compared canonically");
    let mut substituted = welcome.clone();
    *substituted.wire.last_mut().unwrap() ^= 1;
    assert_eq!(fixture.accept(&fixture.bob, &substituted), Err(BootstrapError::Conflict));
    assert_eq!(bob.application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 5);
}

#[test]
fn bad_signed_package_reference_or_incomplete_pin_set_never_leaks_welcome() {
    let fixture = Fixture::new();
    let mut claimed = fixture.claimed();
    claimed[0].target.package_ref[0] ^= 1;
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &fixture.members, &claimed), Err(BootstrapError::PackageRefMismatch));
    let mut claimed = fixture.claimed();
    let last = claimed[0].wire.len() - 1;
    claimed[0].wire[last] ^= 1;
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &fixture.members, &claimed), Err(BootstrapError::InvalidKeyPackage));
    let missing_tablet = fixture.members[..2].to_vec();
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &missing_tablet, &fixture.claimed()), Err(BootstrapError::IncompleteRoster));
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION), Ok(None));
    assert_eq!(fixture.prepare().unwrap().roster.len(), 3);
}

#[test]
fn sender_or_group_substitution_rolls_back_private_package_consumption_before_ack() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    let mut wrong_wire = prepared.wire.clone();
    let last = wrong_wire.len() - 1;
    wrong_wire[last] ^= 1;
    assert_eq!(fixture.bob.store.accept_initial(CONVERSATION, BOOTSTRAP,
        prepared.group_id, REVISION, &fixture.alice.member, &fixture.members,
        &prepared.recipients, fixture.bob_package.reference, &wrong_wire),
        Err(BootstrapError::WrongWelcome));
    let mut other_group = prepared.group_id;
    other_group[0] ^= 1;
    assert_eq!(fixture.bob.store.accept_initial(CONVERSATION, BOOTSTRAP,
        other_group, REVISION, &fixture.alice.member, &fixture.members,
        &prepared.recipients, fixture.bob_package.reference, &prepared.wire),
        Err(BootstrapError::WrongWelcome));
    let mut changed_sender = fixture.alice.member.clone();
    changed_sender.signature_key = [0x99; 32];
    assert_eq!(fixture.bob.store.accept_initial(CONVERSATION, BOOTSTRAP,
        prepared.group_id, REVISION, &changed_sender, &fixture.members,
        &prepared.recipients, fixture.bob_package.reference, &prepared.wire),
        Err(BootstrapError::WrongSigner));
    assert!(MlsGroup::load(fixture.bob.store.storage(),
        &GroupId::from_slice(&prepared.group_id)).unwrap().is_none());
    assert_eq!(fixture.accept(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.bob.store.accept_initial(CONVERSATION, BOOTSTRAP,
        prepared.group_id, REVISION, &fixture.alice.member, &fixture.members,
        &prepared.recipients, fixture.bob_package.reference, &wrong_wire),
        Err(BootstrapError::Conflict));
    assert_eq!(fixture.accept(&fixture.bob, &prepared), Ok(JoinOutcome::AlreadyStored));
}

#[test]
fn interrupted_welcome_outbox_write_rolls_back_mls_group_and_claimed_refs() {
    let fixture = Fixture::new();
    fixture.alice.store.connection().execute_batch(
        "create trigger deny_welcome before insert on mls_initial_welcome_outbox \
         begin select raise(abort, 'interrupted before Welcome commit'); end;",
    ).unwrap();
    assert_eq!(fixture.prepare(), Err(BootstrapError::Storage));
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION), Ok(None));
    let refs: i64 = fixture.alice.store.connection().query_row(
        "select count(*) from mls_claimed_refs", [], |row| row.get(0),
    ).unwrap();
    assert_eq!(refs, 0);
    let groups: i64 = fixture.alice.store.connection().query_row(
        "select count(*) from mls_group_binding", [], |row| row.get(0),
    ).unwrap();
    assert_eq!(groups, 0);
    fixture.alice.store.connection().execute_batch("drop trigger deny_welcome").unwrap();
    assert_eq!(fixture.prepare().unwrap().recipients.len(), 2);
}

#[test]
fn stale_directory_revision_or_omitted_sibling_blocks_bootstrap() {
    let fixture = Fixture::new();
    let mut roster = fixture.members.clone();
    roster[1].directory_revision = 8;
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &roster, &fixture.claimed()), Err(BootstrapError::MissingPin));
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &fixture.members[..2], &fixture.claimed()[..1]), Err(BootstrapError::IncompleteRoster));
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION), Ok(None));
}

#[test]
fn changed_directory_revision_refuses_committed_welcome_retry_without_reencrypting() {
    let fixture = Fixture::new();
    let original = fixture.prepare().unwrap();
    let peers = [&fixture.bob.member, &fixture.tablet.member].map(|member| crate::ObservedDevice {
        device_id: member.device_id.clone(), signature_key: member.signature_key,
    });
    assert_eq!(fixture.alice.store.observe_directory(BOB, 8, &peers),
        Ok(crate::DirectoryObservation::UnchangedUnverified));
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION),
        Err(BootstrapError::MissingPin));
    assert_eq!(fixture.alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &fixture.members, &fixture.claimed()), Err(BootstrapError::MissingPin));
    let old_wire: Vec<u8> = fixture.alice.store.connection().query_row(
        "select wire from mls_initial_welcome_outbox where conversation_id=?1",
        params![CONVERSATION.as_slice()], |row| row.get(0),
    ).unwrap();
    assert_eq!(old_wire, original.wire);
}

#[test]
fn one_time_claimed_package_cannot_seed_a_second_conversation() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    let other_conversation = [0x71; 16];
    assert_eq!(fixture.alice.store.prepare_initial(other_conversation, [0x72; 16], REVISION,
        &fixture.members, &fixture.claimed()), Err(BootstrapError::Conflict));
    assert_eq!(fixture.alice.store.load_prepared_initial(other_conversation), Ok(None));
    assert_eq!(fixture.alice.store.load_prepared_initial(CONVERSATION).unwrap(), Some(prepared));
}

use crate::application::{ApplicationCursor, ApplicationDelivery, ApplicationError, PreparedApplication};

fn bound_content(conversation: [u8; 16], client: [u8; 16], text: &str) -> Vec<u8> {
    let mut content = vec![2u8];
    content.extend_from_slice(serde_json::to_string(&serde_json::json!({
        "conversationId": crate::format_uuid(conversation),
        "clientId": crate::format_uuid(client),
        "content": { "type": "text", "text": text },
    })).unwrap().as_bytes());
    content
}

fn bound_title(conversation: [u8; 16], client: [u8; 16], title: &str) -> Vec<u8> {
    let mut content = vec![2u8];
    content.extend_from_slice(&serde_json::to_vec(&serde_json::json!({
        "conversationId": format_uuid(conversation), "clientId": format_uuid(client),
        "content": {"type":"com.metoly.metochat.core.model.message.MessageContent.System",
            "event":{"kind":"TitleChanged","actorName":"","memberName":"","newTitle":title}}
    })).unwrap());
    content
}

fn delivery<'a>(prepared: &'a PreparedApplication, sender: &'a Member,
    message: [u8; 16], order: i64) -> ApplicationDelivery<'a> {
    ApplicationDelivery {
        message_id: message, conversation_id: CONVERSATION, client_id: prepared.client_id,
        group_id: prepared.group_id, epoch: prepared.epoch,
        membership_revision: prepared.membership_revision, wire_version: prepared.wire_version,
        sender_id: sender.user_id, sender_device_id: &sender.device_id,
        roster: &prepared.roster, wire: &prepared.wire,
        delivery_order: order, created_at_us: 1_700_000_000_000_000 + order,
        sender_was_group_admin: false,
    }
}

#[test]
fn non_admin_title_ack_can_only_renew_the_private_intent_after_exact_native_confirmation() {
    use crate::title_intent::TitleIntentError;
    let fixture = Fixture::new();
    let mut conversation = CONVERSATION;
    conversation[6] = 0x41;
    conversation[8] = 0x81;
    let mut rejected = [0x31; 16];
    rejected[6] = 0x41;
    rejected[8] = 0x81;
    let mut replacement = [0x32; 16];
    replacement[6] = 0x42;
    replacement[8] = 0x82;
    let prepared = fixture.alice.store.prepare_initial(conversation, BOOTSTRAP, REVISION,
        &fixture.members, &fixture.claimed()).unwrap();
    let title_content = |client| {
        let mut sealed = vec![2u8];
        sealed.extend_from_slice(&serde_json::to_vec(&serde_json::json!({
            "conversationId":format_uuid(conversation), "clientId":format_uuid(client),
            "content": {"type":"com.metoly.metochat.core.model.message.MessageContent.System",
                "event":{"kind":"TitleChanged","actorName":"","memberName":"","newTitle":"Family"}}
        })).unwrap());
        sealed
    };
    let original = fixture.alice.store.reserve_group_title(conversation, rejected,
        "Family", &[BOB]).unwrap();
    assert_eq!(fixture.alice.store.renew_rejected_group_title(conversation, rejected, replacement),
        Err(TitleIntentError::Conflict)); // No committed ciphertext or ACK exists yet.
    let first = fixture.alice.store.prepare_application(conversation, rejected,
        &title_content(rejected), prepared.group_id, 1, REVISION).unwrap();
    assert_eq!(fixture.alice.store.renew_rejected_group_title(conversation, rejected, replacement),
        Err(TitleIntentError::Conflict)); // Prepared is NOT a server ACK.
    assert_eq!(fixture.alice.store.complete_group_title(conversation), Ok(false));
    let old_message = [0x61; 16];
    fixture.alice.store.acknowledge_application(rejected, old_message,
        1_700_000_000_000_000, false).unwrap();
    assert_eq!(fixture.alice.store.complete_group_title(conversation), Ok(false));
    let renewed = fixture.alice.store.renew_rejected_group_title(conversation, rejected,
        replacement).unwrap();
    assert_eq!(renewed.conversation_id, original.conversation_id);
    assert_eq!(renewed.members, original.members);
    assert_eq!(renewed.title, original.title);
    assert_eq!(renewed.client_id, replacement);
    assert_eq!(fixture.alice.store.renew_rejected_group_title(conversation, rejected, replacement),
        Ok(renewed.clone())); // Lost native reply cannot rotate twice.
    assert_eq!(fixture.alice.store.load_application(rejected), Ok(Some(first.clone())));
    assert!(!fixture.alice.store.application_record(conversation, old_message).unwrap().unwrap()
        .sender_was_group_admin);
    let reopened = fixture.alice.reopen();
    assert_eq!(reopened.pending_group_title(), Ok(Some(renewed.clone())));
    let second = reopened.prepare_application(conversation, replacement,
        &title_content(replacement), prepared.group_id, 1, REVISION).unwrap();
    assert_ne!(second.wire, first.wire);
    assert_eq!(reopened.complete_group_title(conversation), Ok(false));
    reopened.acknowledge_application(replacement, [0x62; 16],
        1_700_000_000_000_001, true).unwrap();
    assert_eq!(reopened.complete_group_title(conversation), Ok(true));
    assert_eq!(reopened.pending_group_title(), Ok(None));
    assert_eq!(reopened.load_application(rejected), Ok(Some(first)));
}

#[test]
fn an_authorized_old_title_ack_cannot_be_reclassified_for_renewal() {
    use crate::title_intent::TitleIntentError;
    let fixture = Fixture::new();
    let mut conversation = CONVERSATION;
    conversation[6] = 0x41;
    conversation[8] = 0x81;
    let mut client = [0x31; 16];
    client[6] = 0x41;
    client[8] = 0x81;
    let mut next = [0x32; 16];
    next[6] = 0x42;
    next[8] = 0x82;
    let prepared = fixture.alice.store.prepare_initial(conversation, BOOTSTRAP, REVISION,
        &fixture.members, &fixture.claimed()).unwrap();
    fixture.alice.store.reserve_group_title(conversation, client, "Family", &[BOB]).unwrap();
    let mut sealed = vec![2u8];
    sealed.extend_from_slice(&serde_json::to_vec(&serde_json::json!({
        "conversationId":format_uuid(conversation), "clientId":format_uuid(client),
        "content":{"type":"com.metoly.metochat.core.model.message.MessageContent.System",
            "event":{"kind":"TitleChanged","actorName":"","memberName":"","newTitle":"Family"}}
    })).unwrap());
    fixture.alice.store.prepare_application(conversation, client, &sealed,
        prepared.group_id, 1, REVISION).unwrap();
    fixture.alice.store.acknowledge_application(client, [0x63; 16],
        1_700_000_000_000_000, true).unwrap();
    assert_eq!(fixture.alice.store.renew_rejected_group_title(conversation, client, next),
        Err(TitleIntentError::Conflict));
    assert_eq!(fixture.alice.store.pending_group_title().unwrap().unwrap().client_id, client);
    assert_eq!(fixture.alice.store.complete_group_title(conversation), Ok(true));
}

#[test]
fn authorized_title_index_is_atomic_with_ack_and_receive_and_rebuilt_on_v11_upgrade() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let first_client = [0xa1; 16];
    let first_content = bound_title(CONVERSATION, first_client, "Original private title");
    let first = fixture.alice.store.prepare_application(CONVERSATION, first_client,
        &first_content, welcome.group_id, 1, REVISION).unwrap();
    let mut first_row = delivery(&first, &fixture.alice.member, [0xb1; 16], 11);
    first_row.sender_was_group_admin = true;
    assert_eq!(fixture.bob.store.indexed_group_title(CONVERSATION), Ok(None));
    fixture.bob.store.stage_application(&first_row).unwrap();
    assert_eq!(fixture.bob.store.indexed_group_title(CONVERSATION), Ok(None),
        "an uncompleted receive must not name a group");
    fixture.bob.store.complete_application(&first_row).unwrap();
    fixture.bob.store.complete_application(&first_row).unwrap(); // Exact replay cannot duplicate the reference.
    assert_eq!(fixture.bob.store.indexed_group_title(CONVERSATION).unwrap().unwrap().content,
        first_content);
    fixture.alice.store.acknowledge_application(first_client, first_row.message_id,
        first_row.created_at_us, true).unwrap();
    fixture.alice.store.acknowledge_application(first_client, first_row.message_id,
        first_row.created_at_us, true).unwrap();
    assert_eq!(fixture.alice.reopen().indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        first_row.message_id);

    let rejected_client = [0xa2; 16];
    let rejected = fixture.alice.store.prepare_application(CONVERSATION, rejected_client,
        &bound_title(CONVERSATION, rejected_client, "Unauthorized title"),
        welcome.group_id, 1, REVISION).unwrap();
    let rejected_row = delivery(&rejected, &fixture.alice.member, [0xb2; 16], 12);
    fixture.bob.store.stage_application(&rejected_row).unwrap();
    fixture.bob.store.complete_application(&rejected_row).unwrap();
    fixture.alice.store.acknowledge_application(rejected_client, rejected_row.message_id,
        rejected_row.created_at_us, false).unwrap();
    assert_eq!(fixture.bob.store.indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        first_row.message_id);
    assert_eq!(fixture.alice.store.indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        first_row.message_id);

    let latest_client = [0xa3; 16];
    let latest = fixture.alice.store.prepare_application(CONVERSATION, latest_client,
        &bound_title(CONVERSATION, latest_client, "New private title"),
        welcome.group_id, 1, REVISION).unwrap();
    let mut latest_row = delivery(&latest, &fixture.alice.member, [0xb3; 16], 13);
    latest_row.sender_was_group_admin = true;
    fixture.bob.store.stage_application(&latest_row).unwrap();
    fixture.bob.store.complete_application(&latest_row).unwrap();
    assert_eq!(fixture.bob.reopen().indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        latest_row.message_id);
    // Emulate a previously created v11 SQLCipher file. Reopen backfills the two authorized
    // references, skips the false role and keeps the same OpenMLS signer and receive cursor.
    fixture.bob.store.connection().execute_batch(
        "drop table mls_title_index; drop index mls_send_delivery_order_idx;
         drop index mls_receive_delivery_history_idx;
         alter table mls_send_outbox drop column delivery_order; pragma user_version=11;"
    ).unwrap();
    let migrated = fixture.bob.reopen();
    assert_eq!(migrated.signature_key(), fixture.bob.member.signature_key);
    assert_eq!(migrated.indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        latest_row.message_id);
    assert_eq!(migrated.connection().query_row("select count(*) from mls_title_index", [],
        |r| r.get::<_, i64>(0)).unwrap(), 2);
    migrated.hide_applications_for_me(CONVERSATION, &[latest_row.message_id]).unwrap();
    assert_eq!(migrated.indexed_group_title(CONVERSATION).unwrap().unwrap().message_id,
        first_row.message_id);
    migrated.hide_applications_for_me(CONVERSATION, &[first_row.message_id]).unwrap();
    assert_eq!(migrated.indexed_group_title(CONVERSATION), Ok(None));
}

#[test]
fn application_send_retry_multi_device_receive_and_own_echo_survive_restart() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    fixture.accept(&fixture.tablet, &welcome).unwrap();
    let client = [0x42; 16];
    let content = bound_content(CONVERSATION, client, "signed ciphertext");
    assert!(fixture.alice.store.has_initial_group(CONVERSATION).unwrap());
    let sent = fixture.alice.store.prepare_application(CONVERSATION, client, &content,
        welcome.group_id, 1, REVISION).unwrap();
    assert_eq!(fixture.alice.store.load_application(client).unwrap(), Some(sent.clone()));
    assert_eq!(fixture.alice.reopen().prepared_for_content(CONVERSATION, client, &content).unwrap(),
        Some(sent.clone()));
    assert_eq!(fixture.alice.store.pending_applications().unwrap(), vec![sent.clone()]);
    assert_eq!(fixture.alice.store.prepare_application(CONVERSATION, client, &content,
        welcome.group_id, 1, REVISION), Err(ApplicationError::DuplicateClientId));
    let next_id = [0x43; 16];
    assert_eq!(fixture.alice.store.prepare_application(CONVERSATION, next_id,
        &bound_content(CONVERSATION, next_id, "blocked"), welcome.group_id, 1, REVISION),
        Err(ApplicationError::PendingAttempt));
    assert_eq!(fixture.alice.store.prepared_for_content(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "other")), Err(ApplicationError::DuplicateClientId));

    let row = delivery(&sent, &fixture.alice.member, [0x51; 16], 8);
    let bob_opened = fixture.bob.store.stage_application(&row).unwrap();
    assert_eq!(bob_opened.content, content);
    assert_eq!(bob_opened.sender_device_id, fixture.alice.member.device_id);
    assert_eq!(fixture.bob.reopen().stage_application(&row).unwrap(), bob_opened);
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(), None);
    assert_eq!(fixture.bob.store.complete_application(&row).unwrap(), bob_opened);
    assert_eq!(fixture.bob.reopen().complete_application(&row).unwrap(), bob_opened);
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(),
        Some(ApplicationCursor { delivery_order: 8, message_id: row.message_id }));
    assert_eq!(fixture.bob.store.application_history(CONVERSATION, None, 10).unwrap(), vec![bob_opened]);
    assert_eq!(fixture.tablet.store.stage_application(&row).unwrap().content, content);
    fixture.tablet.store.complete_application(&row).unwrap();

    // The sender never tries to decrypt its own MLS ciphertext: exact SQLCipher sent history.
    assert_eq!(fixture.alice.store.stage_application(&row).unwrap().content, content);
    assert_eq!(fixture.alice.store.complete_application(&row).unwrap().content, content);
    assert!(fixture.alice.store.pending_applications().unwrap().is_empty());
    fixture.alice.store.acknowledge_application(client, row.message_id, row.created_at_us, false).unwrap();
    assert_eq!(fixture.alice.store.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
    assert_eq!(fixture.alice.reopen().application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 8);
    let newer = fixture.alice.store.prepare_application(CONVERSATION, next_id,
        &bound_content(CONVERSATION, next_id, "later"), welcome.group_id, 1, REVISION).unwrap();
    assert_ne!(newer.wire, sent.wire);
    fixture.alice.store.acknowledge_application(next_id, [0x52; 16], 1_700_000_000_000_010, false).unwrap();
    let later = delivery(&newer, &fixture.alice.member, [0x52; 16], 10);
    fixture.bob.store.stage_application(&later).unwrap();
    fixture.bob.store.complete_application(&later).unwrap();
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 10);
    let recent = fixture.bob.store.application_history(CONVERSATION, None, 1).unwrap();
    assert_eq!(recent.len(), 1);
    assert_eq!(recent[0].message_id, [0x52; 16]);
    let older = fixture.bob.store.application_history(CONVERSATION,
        Some((recent[0].created_at_us, recent[0].message_id)), 10).unwrap();
    assert_eq!(older.len(), 1);
    assert_eq!(older[0].message_id, [0x51; 16]);
}

#[test]
fn sender_ack_and_opened_history_follow_relay_order_when_server_times_are_inverted() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let first_client = [0xa1; 16];
    let first = fixture.alice.store.prepare_application(CONVERSATION, first_client,
        &bound_content(CONVERSATION, first_client, "first"), welcome.group_id, 1, REVISION).unwrap();
    let mut first_row = delivery(&first, &fixture.alice.member, [0xb1; 16], 30);
    first_row.created_at_us += 100;
    fixture.alice.store.acknowledge_application_ordered(first_client, first_row.message_id,
        first_row.created_at_us, first_row.delivery_order, false).unwrap();
    assert_eq!(fixture.alice.store.acknowledge_application_ordered(first_client,
        first_row.message_id, first_row.created_at_us, 33, false),
        Err(ApplicationError::ReplayConflict));
    fixture.alice.store.acknowledge_application_ordered(first_client, first_row.message_id,
        first_row.created_at_us, first_row.delivery_order, false).unwrap();
    let bob_client = [0xe1; 16];
    let bob_wire = fixture.bob.store.prepare_application(CONVERSATION, bob_client,
        &bound_content(CONVERSATION, bob_client, "colliding order"),
        welcome.group_id, 1, REVISION).unwrap();
    let colliding = delivery(&bob_wire, &fixture.bob.member, [0xe2; 16], first_row.delivery_order);
    assert_eq!(fixture.alice.store.stage_application(&colliding),
        Err(ApplicationError::ReplayConflict), "A different sender cannot reuse our ACK's order");

    let second_client = [0xa2; 16];
    let second = fixture.alice.store.prepare_application(CONVERSATION, second_client,
        &bound_content(CONVERSATION, second_client, "second"), welcome.group_id, 1, REVISION).unwrap();
    let mut second_row = delivery(&second, &fixture.alice.member, [0xb2; 16], 31);
    second_row.created_at_us = first_row.created_at_us - 50;
    fixture.alice.store.acknowledge_application_ordered(second_client, second_row.message_id,
        second_row.created_at_us, second_row.delivery_order, false).unwrap();
    let reopened = fixture.alice.reopen();
    assert!(reopened.has_complete_application_order(CONVERSATION).unwrap());
    let time_sorted = reopened.application_history(CONVERSATION, None, 10).unwrap();
    assert_eq!([time_sorted[0].message_id, time_sorted[1].message_id],
        [first_row.message_id, second_row.message_id]);
    let ordered = reopened.application_history_by_order(CONVERSATION, None, 10).unwrap();
    assert_eq!([ordered[0].message_id, ordered[1].message_id],
        [second_row.message_id, first_row.message_id]);
    assert_eq!([ordered[0].delivery_order, ordered[1].delivery_order], [Some(31), Some(30)]);
    assert_eq!(reopened.application_history_by_order(CONVERSATION, Some(31), 10).unwrap().len(), 1);
    assert_eq!(reopened.application_cursor(CONVERSATION).unwrap(), None,
        "A sender ACK must not skip the receive feed");
    for row in [&first_row, &second_row] {
        assert_eq!(fixture.bob.store.stage_application(row).unwrap().delivery_order,
            Some(row.delivery_order));
        fixture.bob.store.complete_application(row).unwrap();
        fixture.alice.store.stage_application(row).unwrap();
        fixture.alice.store.complete_application(row).unwrap();
    }
    assert_eq!(fixture.alice.reopen().application_history_by_order(CONVERSATION, None, 10)
        .unwrap().len(), 2, "An own echo must not duplicate the sender history");
    assert_eq!(fixture.alice.store.application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 31);
}

#[test]
fn v12_sender_ack_order_stays_unknown_until_the_exact_readback_or_own_echo() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    let client = [0xc1; 16];
    let prepared = fixture.alice.store.prepare_application(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "old sender row"), welcome.group_id, 1, REVISION).unwrap();
    let row = delivery(&prepared, &fixture.alice.member, [0xd1; 16], 19);
    fixture.alice.store.acknowledge_application(client, row.message_id, row.created_at_us,
        false).unwrap();
    fixture.alice.store.connection().execute_batch(
        "drop index mls_send_delivery_order_idx; drop index mls_receive_delivery_history_idx;
         alter table mls_send_outbox drop column delivery_order; pragma user_version=12;"
    ).unwrap();
    let upgraded = fixture.alice.reopen();
    assert_eq!(upgraded.signature_key(), fixture.alice.member.signature_key);
    assert!(!upgraded.has_complete_application_order(CONVERSATION).unwrap());
    assert_eq!(upgraded.application_record(CONVERSATION, row.message_id).unwrap()
        .unwrap().delivery_order, None);
    assert!(matches!(upgraded.application_history_by_order(CONVERSATION, None, 10),
        Err(ApplicationError::CorruptState)));
    assert_eq!(upgraded.acknowledge_application_ordered(client, row.message_id,
        row.created_at_us, 0, false), Err(ApplicationError::InvalidInput));
    upgraded.acknowledge_application_ordered(client, row.message_id, row.created_at_us,
        row.delivery_order, false).unwrap();
    assert!(upgraded.has_complete_application_order(CONVERSATION).unwrap());
    assert_eq!(upgraded.application_record(CONVERSATION, row.message_id).unwrap()
        .unwrap().delivery_order, Some(row.delivery_order));
}

#[test]
fn server_role_snapshot_survives_reopen_and_replay_cannot_change_it() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let client = [0x91; 16];
    let content = bound_content(CONVERSATION, client, "protected title placeholder");
    let prepared = fixture.alice.store.prepare_application(CONVERSATION, client, &content,
        welcome.group_id, 1, REVISION).unwrap();
    let mut row = delivery(&prepared, &fixture.alice.member, [0x92; 16], 41);
    row.sender_was_group_admin = true;
    assert!(fixture.bob.store.stage_application(&row).unwrap().sender_was_group_admin);
    let changed_before_completion = ApplicationDelivery { sender_was_group_admin: false,
        ..delivery(&prepared, &fixture.alice.member, [0x92; 16], 41) };
    assert_eq!(fixture.bob.store.complete_application(&changed_before_completion),
        Err(ApplicationError::ReplayConflict));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(), None);
    assert!(fixture.bob.store.complete_application(&row).unwrap().sender_was_group_admin);
    assert!(fixture.bob.reopen().application_record(CONVERSATION, row.message_id)
        .unwrap().unwrap().sender_was_group_admin);
    fixture.alice.store.acknowledge_application(client, row.message_id,
        row.created_at_us, true).unwrap();
    assert!(fixture.alice.reopen().application_record(CONVERSATION, row.message_id)
        .unwrap().unwrap().sender_was_group_admin);
    fixture.alice.store.stage_application(&row).unwrap();
    fixture.alice.store.complete_application(&row).unwrap();
    let changed = ApplicationDelivery { sender_was_group_admin: false, ..row };
    assert_eq!(fixture.bob.store.stage_application(&changed), Err(ApplicationError::ReplayConflict));
    assert_eq!(fixture.alice.store.acknowledge_application(client, changed.message_id,
        changed.created_at_us, false), Err(ApplicationError::ReplayConflict));
}

#[test]
fn local_star_requires_authenticated_completed_history_and_survives_restart() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let client = [0x73; 16];
    let message = [0x74; 16];
    let prepared = fixture.alice.store.prepare_application(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "private star"), welcome.group_id, 1, REVISION).unwrap();
    let row = delivery(&prepared, &fixture.alice.member, message, 11);
    fixture.bob.store.stage_application(&row).unwrap();
    assert_eq!(fixture.bob.store.set_application_starred(CONVERSATION, message, true),
        Err(ApplicationError::MissingOutbox), "An uncompleted receive is not a message");
    assert_eq!(fixture.bob.store.starred_applications(None, 10).unwrap().len(), 0);
    fixture.bob.store.complete_application(&row).unwrap();
    assert_eq!(fixture.bob.store.set_application_starred([0x99; 16], message, true),
        Err(ApplicationError::MissingGroup));
    assert_eq!(fixture.bob.store.set_application_starred(CONVERSATION, [0x75; 16], true),
        Err(ApplicationError::MissingOutbox));
    fixture.bob.store.set_application_starred(CONVERSATION, message, true).unwrap();
    fixture.bob.store.set_application_starred(CONVERSATION, message, true).unwrap();
    assert!(fixture.bob.reopen().application_record(CONVERSATION, message).unwrap().unwrap().is_starred);
    let starred = fixture.bob.reopen().starred_applications(None, 10).unwrap();
    assert_eq!(starred.len(), 1);
    assert_eq!(starred[0].message_id, message);
    assert!(starred[0].is_starred);
    fixture.bob.store.set_application_starred(CONVERSATION, message, false).unwrap();
    assert!(fixture.bob.store.starred_applications(None, 10).unwrap().is_empty());
    assert!(!fixture.bob.reopen().application_history(CONVERSATION, None, 10).unwrap()[0].is_starred);
    // Only the local account/device changed; this cannot mutate the sender's history.
    assert!(fixture.alice.store.starred_applications(None, 10).unwrap().is_empty());
}

#[test]
fn native_star_keyset_pages_equal_timestamp_ids_without_skipping() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let time = 1_700_000_000_000_010;
    let first_client = [0x71; 16];
    let first_id = [0x74; 16];
    let first = fixture.alice.store.prepare_application(CONVERSATION, first_client,
        &bound_content(CONVERSATION, first_client, "first"), welcome.group_id, 1, REVISION).unwrap();
    let first_row = ApplicationDelivery { created_at_us: time,
        ..delivery(&first, &fixture.alice.member, first_id, 20) };
    fixture.bob.store.stage_application(&first_row).unwrap();
    fixture.bob.store.complete_application(&first_row).unwrap();
    fixture.alice.store.acknowledge_application(first_client, first_id, time, false).unwrap();
    let next_client = [0x72; 16];
    let next_id = [0x73; 16];
    let next = fixture.alice.store.prepare_application(CONVERSATION, next_client,
        &bound_content(CONVERSATION, next_client, "second"), welcome.group_id, 1, REVISION).unwrap();
    let next_row = ApplicationDelivery { created_at_us: time,
        ..delivery(&next, &fixture.alice.member, next_id, 21) };
    fixture.bob.store.stage_application(&next_row).unwrap();
    fixture.bob.store.complete_application(&next_row).unwrap();
    for id in [first_id, next_id] {
        fixture.bob.store.set_application_starred(CONVERSATION, id, true).unwrap();
    }
    let newest = fixture.bob.store.starred_applications_page(None, 1).unwrap();
    assert_eq!(newest[0].message_id, first_id);
    let older = fixture.bob.store.starred_applications_page(Some((time, first_id)), 1).unwrap();
    assert_eq!(older[0].message_id, next_id);
    assert!(fixture.bob.reopen().starred_applications_page(Some((time, next_id)), 1).unwrap().is_empty());
    assert!(fixture.bob.store.starred_applications(Some(time), 10).unwrap().is_empty(),
        "The older timestamp-only ABI keeps its original exclusive behavior");
}

#[test]
fn local_hide_is_atomic_preserves_authenticated_read_boundary_and_does_not_touch_peer() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    fixture.accept(&fixture.tablet, &welcome).unwrap();
    let client = [0x78; 16];
    let message = [0x79; 16];
    let prepared = fixture.alice.store.prepare_application(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "hidden locally"), welcome.group_id, 1, REVISION).unwrap();
    let row = delivery(&prepared, &fixture.alice.member, message, 11);
    fixture.tablet.store.stage_application(&row).unwrap();
    fixture.tablet.store.complete_application(&row).unwrap();
    fixture.bob.store.stage_application(&row).unwrap();
    assert_eq!(fixture.bob.store.hide_applications_for_me(CONVERSATION, &[message]),
        Err(ApplicationError::MissingOutbox), "A staged row must never be hidden");
    fixture.bob.store.complete_application(&row).unwrap();
    fixture.bob.store.set_application_starred(CONVERSATION, message, true).unwrap();
    let cursor = fixture.bob.store.application_cursor(CONVERSATION).unwrap();
    assert_eq!(fixture.bob.store.hide_applications_for_me(CONVERSATION,
        &[message, [0x7a; 16]]), Err(ApplicationError::MissingOutbox));
    assert!(fixture.bob.store.application_record(CONVERSATION, message).unwrap().unwrap().is_starred);
    assert_eq!(fixture.bob.store.hide_applications_for_me(CONVERSATION,
        &[message, message]), Err(ApplicationError::InvalidInput));
    assert_eq!(fixture.bob.store.hide_applications_for_me(CONVERSATION, &[message]), Ok(()));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(), cursor);
    assert!(fixture.bob.store.application_history(CONVERSATION, None, 10).unwrap().is_empty());
    assert!(fixture.bob.store.starred_applications(None, 10).unwrap().is_empty());
    let record = fixture.bob.reopen().application_record(CONVERSATION, message).unwrap().unwrap();
    assert!(record.is_hidden);
    assert!(!record.is_starred);
    assert_eq!(record.content, bound_content(CONVERSATION, client, "hidden locally"));
    assert!(fixture.bob.reopen().hidden_applications(CONVERSATION, None, 1).unwrap() ==
        vec![record.clone()], "The authenticated local hide survives a restart");
    assert!(fixture.bob.store.hidden_applications(CONVERSATION,
        Some((record.created_at_us, message)), 1).unwrap().is_empty());
    assert!(matches!(fixture.bob.store.hidden_applications(CONVERSATION, None, 0),
        Err(ApplicationError::InvalidInput)));
    // A forged/corrupt hide-index timestamp cannot be used as an erasure candidate.
    fixture.bob.store.connection().execute(
        "update mls_message_hide set created_at_us=?1 where message_id=?2",
        params![record.created_at_us + 1, message.as_slice()],
    ).unwrap();
    assert!(matches!(fixture.bob.store.hidden_applications(CONVERSATION, None, 1),
        Err(ApplicationError::CorruptState)));
    fixture.bob.store.connection().execute(
        "update mls_message_hide set created_at_us=?1 where message_id=?2",
        params![record.created_at_us, message.as_slice()],
    ).unwrap();
    assert_eq!(fixture.bob.reopen().application_cursor(CONVERSATION).unwrap(), cursor);
    assert_eq!(fixture.bob.store.hide_applications_for_me(CONVERSATION, &[message]), Ok(()));
    assert_eq!(fixture.bob.store.set_application_starred(CONVERSATION, message, true),
        Err(ApplicationError::MissingOutbox));
    // A personal UI mask never becomes an MLS event or changes another member's view.
    assert_eq!(fixture.tablet.store.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
    assert!(!fixture.tablet.store.application_record(CONVERSATION, message).unwrap().unwrap().is_hidden);
}

#[test]
fn tamper_replay_out_of_order_and_wrong_sender_roll_back_without_advancing_cursor() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let client = [0x61; 16];
    let sent = fixture.alice.store.prepare_application(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "auth"), welcome.group_id, 1, REVISION).unwrap();
    let row = delivery(&sent, &fixture.alice.member, [0x62; 16], 4);
    let altered = {
        let mut wire = sent.wire.clone();
        *wire.last_mut().unwrap() ^= 1;
        wire
    };
    assert!(matches!(fixture.bob.store.stage_application(&ApplicationDelivery {
        wire: &altered, ..row
    }), Err(ApplicationError::InvalidWire)));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(), None);
    assert_eq!(fixture.bob.store.stage_application(&ApplicationDelivery {
        sender_id: fixture.bob.member.user_id,
        sender_device_id: &fixture.bob.member.device_id,
        ..row
    }), Err(ApplicationError::WrongSender));
    let opened = fixture.bob.store.stage_application(&row).unwrap();
    assert_eq!(fixture.bob.store.stage_application(&ApplicationDelivery {
        delivery_order: 5, ..row
    }), Err(ApplicationError::ReplayConflict));
    assert_eq!(fixture.bob.store.complete_application(&ApplicationDelivery {
        wire: &altered, ..row
    }), Err(ApplicationError::ReplayConflict));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap(), None);
    assert_eq!(fixture.bob.store.complete_application(&row).unwrap(), opened);
    assert_eq!(fixture.bob.store.stage_application(&ApplicationDelivery {
        message_id: [0x63; 16], delivery_order: 3, ..row
    }), Err(ApplicationError::OutOfOrder));
}

#[test]
fn confirmed_sender_history_and_sqlcipher_draft_are_read_only_after_restart() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    let client = [0x81; 16];
    let content = bound_content(CONVERSATION, client, "protected sender history");
    let sent = fixture.alice.store.prepare_application(CONVERSATION, client, &content,
        welcome.group_id, 1, REVISION).unwrap();
    assert_eq!(fixture.alice.store.read_application_draft(CONVERSATION).unwrap(), None);
    fixture.alice.store.save_application_draft(CONVERSATION, b"local unsent draft").unwrap();
    assert_eq!(fixture.alice.reopen().read_application_draft(CONVERSATION).unwrap(),
        Some(b"local unsent draft".to_vec()));
    let message = [0x82; 16];
    fixture.alice.store.acknowledge_application(client, message, 1_700_000_000_000_001, false).unwrap();
    assert_eq!(fixture.alice.store.acknowledge_application(client, [0x83; 16],
        1_700_000_000_000_001, false), Err(ApplicationError::ReplayConflict));
    assert!(fixture.alice.store.pending_applications().unwrap().is_empty());
    assert_eq!(fixture.alice.reopen().load_application(client).unwrap(), Some(sent));
    let history = fixture.alice.store.application_history(CONVERSATION, None, 10).unwrap();
    assert_eq!(history.len(), 1);
    assert_eq!(history[0].content, content);
    assert_eq!(history[0].sender_id, ALICE);
    assert_eq!(fixture.alice.store.application_cursor(CONVERSATION).unwrap(), None);
    fixture.alice.store.clear_application_draft(CONVERSATION).unwrap();
    assert_eq!(fixture.alice.reopen().read_application_draft(CONVERSATION).unwrap(), None);
    assert_ne!(&std::fs::read(&fixture.alice.path).unwrap()[..16], b"SQLite format 3\0");
}

#[test]
fn a_changed_directory_revision_blocks_new_application_wire_but_preserves_exact_attempt() {
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    let client = [0x91; 16];
    let sent = fixture.alice.store.prepare_application(CONVERSATION, client,
        &bound_content(CONVERSATION, client, "first"), welcome.group_id, 1, REVISION).unwrap();
    let peers = [&fixture.bob.member, &fixture.tablet.member].map(|member| crate::ObservedDevice {
        device_id: member.device_id.clone(), signature_key: member.signature_key,
    });
    fixture.alice.store.observe_directory(BOB, 8, &peers).unwrap();
    assert_eq!(fixture.alice.store.load_application(client), Err(ApplicationError::UntrustedRoster));
    let next = [0x92; 16];
    assert_eq!(fixture.alice.store.prepare_application(CONVERSATION, next,
        &bound_content(CONVERSATION, next, "next"), welcome.group_id, 1, REVISION),
        Err(ApplicationError::PendingAttempt));
    assert_eq!(fixture.alice.store.connection().query_row(
        "select wire from mls_send_outbox where client_id=?1",
        params![client.as_slice()], |row| row.get::<_, Vec<u8>>(0),
    ).unwrap(), sent.wire);
}

#[test]
fn versioned_session_abi_exposes_only_exact_epoch_one_wire_and_authenticated_content() {
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    use crate::{ffi::MlsPublicBuffer, session_ffi::{metochat_mls_v2_execute,
        metochat_mls_v2_free_private_buffer, metochat_mls_v2_abi_version,
        metochat_mls_v2_operation_set_version}};
    use serde_json::{json, Value};
    use std::ptr;

    fn execute(store: &MlsDeviceStore, owner: [u8; 16], operation: Value) -> (i32, Value) {
        let mut command = operation;
        command.as_object_mut().unwrap().insert("owner_id".into(),
            json!(crate::format_uuid(owner)));
        let bytes = serde_json::to_vec(&command).unwrap();
        let mut output = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
        let status = unsafe { metochat_mls_v2_execute(store, bytes.as_ptr(), bytes.len(), &mut output) };
        let result = if status == 0 {
            let response = unsafe { std::slice::from_raw_parts(output.data, output.length) };
            let value = serde_json::from_slice(response).unwrap();
            assert_eq!(unsafe { metochat_mls_v2_free_private_buffer(output.data, output.length) }, 0);
            value
        } else {
            assert!(output.data.is_null());
            assert_eq!(output.length, 0);
            Value::Null
        };
        (status, result)
    }

    assert_eq!(metochat_mls_v2_abi_version(), 2);
    assert_eq!(metochat_mls_v2_operation_set_version(), 1);
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let load = json!({"operation":"load_initial","conversation_id":crate::format_uuid(CONVERSATION)});
    let (code, saved_welcome) = execute(&fixture.alice.store, ALICE, load.clone());
    assert_eq!(code, 0);
    assert_eq!(saved_welcome["prepared"]["welcome_wire"], STANDARD.encode(&welcome.wire));
    assert_eq!(saved_welcome["prepared"]["group_id"], STANDARD.encode(welcome.group_id));
    assert_eq!(saved_welcome["prepared"]["roster"].as_array().unwrap().len(), 3);
    assert_eq!(execute(&fixture.alice.store, BOB, load).0, 4); // Wrong signed-in owner.

    let client = [0xa1; 16];
    let content = bound_content(CONVERSATION, client, "from v2 ABI");
    let request = json!({
        "operation":"prepare_content", "conversation_id":crate::format_uuid(CONVERSATION),
        "client_id":crate::format_uuid(client), "content":STANDARD.encode(&content),
        "enabled":true, "group_id":STANDARD.encode(welcome.group_id),
        "epoch":1, "membership_revision":REVISION,
        "roster":saved_welcome["prepared"]["roster"].clone(),
    });
    let mut missing = request.clone();
    missing.as_object_mut().unwrap().remove("roster");
    assert_eq!(execute(&fixture.alice.store, ALICE, missing).0, 1);
    let mut omitted = request.clone();
    omitted["roster"].as_array_mut().unwrap().pop();
    assert_eq!(execute(&fixture.alice.store, ALICE, omitted).0, 7);
    let mut substituted = request.clone();
    substituted["roster"][1]["signature_key"] = json!(STANDARD.encode([0x75; 32]));
    assert_eq!(execute(&fixture.alice.store, ALICE, substituted).0, 7);
    let mut duplicate = request.clone();
    let repeated = duplicate["roster"][1].clone();
    duplicate["roster"][2] = repeated;
    assert_eq!(execute(&fixture.alice.store, ALICE, duplicate).0, 7);
    let mut reordered = request.clone();
    reordered["roster"].as_array_mut().unwrap().swap(1, 2);
    assert_eq!(execute(&fixture.alice.store, ALICE, reordered).0, 7);
    assert_eq!(execute(&fixture.alice.reopen(), ALICE, json!({
        "operation":"load_content", "client_id":crate::format_uuid(client),
    })), (0, Value::Null), "no rejected roster may commit a sender generation");
    let (code, prepared) = execute(&fixture.alice.store, ALICE, request);
    assert_eq!(code, 0);
    let wire = prepared["prepared"]["wire"].as_str().unwrap();
    assert!(!wire.is_empty());
    let (code, retry) = execute(&fixture.alice.reopen(), ALICE, json!({
        "operation":"load_content", "client_id":crate::format_uuid(client),
    }));
    assert_eq!(code, 0);
    assert_eq!(retry, prepared);
    let row = json!({
        "id":crate::format_uuid([0xa2; 16]),
        "conversation_id":crate::format_uuid(CONVERSATION),
        "sender_id":crate::format_uuid(ALICE),
        "sender_device_id":&fixture.alice.member.device_id,
        "client_id":crate::format_uuid(client), "group_id":STANDARD.encode(welcome.group_id),
        "epoch":1, "membership_revision":REVISION, "wire_version":1,
        "wire":wire, "roster":prepared["prepared"]["roster"].clone(),
        "created_at_us":1_700_000_000_000_005i64, "delivery_order":5,
    });
    let (code, staged) = execute(&fixture.bob.store, BOB, json!({"operation":"stage","row":row}));
    assert_eq!(code, 0);
    assert_eq!(staged["sender_id"], crate::format_uuid(ALICE));
    assert_eq!(staged["content"], STANDARD.encode(&content));
    assert_eq!(execute(&fixture.bob.store, BOB, json!({"operation":"complete","row":row})),
        (0, staged.clone()));
    let (code, history) = execute(&fixture.bob.reopen(), BOB, json!({
        "operation":"history", "conversation_id":crate::format_uuid(CONVERSATION),
        "before_created_at_us":null, "before_message_id":null, "limit":100,
    }));
    assert_eq!(code, 0);
    assert_eq!(history.as_array().unwrap().len(), 1);
    assert_eq!(history[0], staged);
    let star = json!({"operation":"set_starred",
        "conversation_id":crate::format_uuid(CONVERSATION),
        "message_id":crate::format_uuid([0xa2; 16]), "starred":true});
    assert_eq!(execute(&fixture.bob.store, ALICE, star.clone()).0, 4);
    assert_eq!(execute(&fixture.bob.store, BOB, star), (0, json!(true)));
    let (code, starred) = execute(&fixture.bob.reopen(), BOB, json!({
        "operation":"starred", "before_created_at_us":null, "limit":30,
    }));
    assert_eq!(code, 0);
    assert_eq!(starred[0]["is_starred"], true);
    assert_eq!(starred[0]["content"], STANDARD.encode(&content));
    assert_eq!(starred.as_array().unwrap().len(), 1);
    let (code, page) = execute(&fixture.bob.store, BOB, json!({
        "operation":"starred_page", "before_created_at_us":1_700_000_000_000_005i64,
        "before_message_id":crate::format_uuid([0xa3; 16]), "limit":1,
    }));
    assert_eq!(code, 0);
    assert_eq!(page[0]["message_id"], crate::format_uuid([0xa2; 16]));
    assert_eq!(execute(&fixture.bob.store, BOB, json!({
        "operation":"starred_page", "before_created_at_us":1_700_000_000_000_005i64,
        "before_message_id":crate::format_uuid([0xa2; 16]), "limit":1,
    })), (0, json!([])));
    assert_eq!(execute(&fixture.bob.store, BOB, json!({
        "operation":"starred_page", "before_created_at_us":1_700_000_000_000_005i64,
        "before_message_id":null, "limit":1,
    })).0, 1);
    let hidden = json!({"operation":"hide_for_me",
        "conversation_id":crate::format_uuid(CONVERSATION),
        "message_ids":[crate::format_uuid([0xa2; 16])],
    });
    assert_eq!(execute(&fixture.bob.store, ALICE, hidden.clone()).0, 4);
    assert_eq!(execute(&fixture.bob.store, BOB, hidden), (0, json!(true)));
    let (code, record) = execute(&fixture.bob.reopen(), BOB, json!({
        "operation":"history_record", "conversation_id":crate::format_uuid(CONVERSATION),
        "message_id":crate::format_uuid([0xa2; 16]),
    }));
    assert_eq!(code, 0);
    assert_eq!(record["is_hidden"], true);
    assert_eq!(record["is_starred"], false);
    assert_eq!(execute(&fixture.bob.store, BOB, json!({
        "operation":"starred", "before_created_at_us":null, "limit":30,
    })), (0, json!([])));
    assert_eq!(execute(&fixture.bob.store, BOB, json!({
        "operation":"history", "conversation_id":crate::format_uuid(CONVERSATION),
        "before_created_at_us":null, "before_message_id":null, "limit":30,
    })), (0, json!([])));
    assert_eq!(execute(&fixture.bob.store, BOB, json!({
        "operation":"stage", "row":{
            "id":crate::format_uuid([0xa2; 16]),
            "conversation_id":crate::format_uuid(CONVERSATION),
            "sender_id":crate::format_uuid(ALICE),
            "sender_device_id":&fixture.alice.member.device_id,
            "client_id":crate::format_uuid(client), "group_id":STANDARD.encode(welcome.group_id),
            "epoch":1, "membership_revision":REVISION, "wire_version":2,
            "wire":wire, "roster":prepared["prepared"]["roster"].clone(),
            "created_at_us":1_700_000_000_000_005i64, "delivery_order":5,
        }
    })).0, 1);
}

fn rotation_delivery<'a>(prepared: &'a crate::epoch::PreparedRotation,
    sender: &'a Member, order: i64) -> crate::epoch::RotationDelivery<'a> {
    crate::epoch::RotationDelivery {
        conversation_id: prepared.conversation_id, commit_id: prepared.commit_id,
        sender_id: sender.user_id, sender_device_id: &sender.device_id,
        group_id: prepared.group_id, from_epoch: prepared.from_epoch,
        to_epoch: prepared.from_epoch + 1, from_revision: prepared.membership_revision,
        to_revision: prepared.membership_revision, from_roster: &prepared.roster,
        to_roster: &prepared.roster, commit_wire: &prepared.commit_wire,
        wire_version: 1, delivery_order: order,
    }
}

#[test]
fn authenticated_rotation_reopens_three_devices_and_preserves_old_and_new_epoch_history() {
    use crate::epoch::{EpochError, RotationOutcome};
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    fixture.accept(&fixture.tablet, &welcome).unwrap();
    let old_client = [0x70; 16];
    let old = fixture.alice.store.prepare_application(CONVERSATION, old_client,
        &bound_content(CONVERSATION, old_client, "old epoch"), welcome.group_id, 1, REVISION).unwrap();
    let old_row = delivery(&old, &fixture.alice.member, [0x71; 16], 1);
    fixture.alice.store.acknowledge_application(old_client, old_row.message_id,
        old_row.created_at_us, false).unwrap();
    for device in [&fixture.alice, &fixture.bob, &fixture.tablet] {
        device.store.stage_application(&old_row).unwrap();
        device.store.complete_application(&old_row).unwrap();
    }
    let commit_id = [0x72; 16];
    let prepared = fixture.alice.store.prepare_rotation(CONVERSATION, commit_id,
        welcome.group_id, 1, REVISION).unwrap();
    assert_eq!(fixture.alice.reopen().load_rotation(commit_id), Ok(Some(prepared.clone())));
    assert_eq!(fixture.alice.store.prepare_rotation(CONVERSATION, [0x73; 16],
        welcome.group_id, 1, REVISION), Err(EpochError::PendingApplication));
    let row = rotation_delivery(&prepared, &fixture.alice.member, 2);
    for device in [&fixture.bob, &fixture.tablet, &fixture.alice] {
        assert_eq!(device.store.apply_rotation(&row), Ok(RotationOutcome::Applied));
        assert_eq!(device.reopen().apply_rotation(&row), Ok(RotationOutcome::AlreadyStored));
        assert_eq!(device.store.application_cursor(CONVERSATION).unwrap().unwrap(),
            crate::application::ApplicationCursor { delivery_order: 2, message_id: commit_id });
        assert_eq!(device.store.unacked_rotations().unwrap(), vec![(CONVERSATION, commit_id)]);
        device.store.mark_rotation_acknowledged(CONVERSATION, commit_id).unwrap();
    }
    assert_eq!(fixture.alice.store.pending_rotations(), Ok(vec![prepared.clone()]));
    assert_eq!(fixture.alice.reopen().local_comparison_snapshot(CONVERSATION),
        Err(crate::verification::IdentityCheckError::Conflict),
        "a locally merged Commit is not stable until its server activation is confirmed");
    fixture.alice.store.mark_rotation_activated(CONVERSATION, commit_id).unwrap();
    assert!(fixture.alice.reopen().pending_rotations().unwrap().is_empty());
    assert_eq!(fixture.alice.reopen().local_comparison_snapshot(CONVERSATION).unwrap().epoch, 2);
    assert_eq!(fixture.bob.store.application_history(CONVERSATION, None, 20).unwrap()[0].epoch, 1);
    let next_client = [0x74; 16];
    let next = fixture.alice.store.prepare_application(CONVERSATION, next_client,
        &bound_content(CONVERSATION, next_client, "next epoch"), welcome.group_id, 2, REVISION).unwrap();
    assert_eq!(next.epoch, 2);
    let next_row = delivery(&next, &fixture.alice.member, [0x75; 16], 3);
    fixture.alice.store.acknowledge_application(next_client, next_row.message_id,
        next_row.created_at_us, false).unwrap();
    for device in [&fixture.alice, &fixture.bob, &fixture.tablet] {
        assert_eq!(device.store.stage_application(&next_row).unwrap().epoch, 2);
        device.store.complete_application(&next_row).unwrap();
        let reopened = device.reopen();
        assert_eq!(reopened.application_history(CONVERSATION, None, 20).unwrap()
            .iter().map(|opened| opened.epoch).collect::<Vec<_>>(), vec![2, 1]);
        assert!(reopened.has_initial_group(CONVERSATION).unwrap());
    }
}

#[test]
fn forged_or_wrong_sender_rotation_rolls_back_ratchet_and_cursor() {
    use crate::epoch::{EpochError, RotationOutcome};
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let prepared = fixture.alice.store.prepare_rotation(CONVERSATION, [0xa8; 16],
        welcome.group_id, 1, REVISION).unwrap();
    let mut row = rotation_delivery(&prepared, &fixture.alice.member, 5);
    row.sender_id = BOB;
    row.sender_device_id = &fixture.bob.member.device_id;
    assert_eq!(fixture.bob.store.apply_rotation(&row), Err(EpochError::WrongSigner));
    let mut row = rotation_delivery(&prepared, &fixture.alice.member, 5);
    let mut forged = prepared.commit_wire.clone();
    let last = forged.len() - 1;
    forged[last] ^= 0x40;
    row.commit_wire = &forged;
    assert_eq!(fixture.bob.store.apply_rotation(&row), Err(EpochError::InvalidCommit));
    let mut row = rotation_delivery(&prepared, &fixture.alice.member, 5);
    row.to_epoch = 3;
    assert_eq!(fixture.bob.store.apply_rotation(&row), Err(EpochError::InvalidInput));
    let mut row = rotation_delivery(&prepared, &fixture.alice.member, 5);
    row.delivery_order = 0;
    assert_eq!(fixture.bob.store.apply_rotation(&row), Err(EpochError::InvalidInput));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION), Ok(None));
    assert_eq!(MlsGroup::load(fixture.bob.store.storage(),
        &GroupId::from_slice(&welcome.group_id)).unwrap().unwrap().epoch().as_u64(), 1);
    let correct = rotation_delivery(&prepared, &fixture.alice.member, 5);
    assert_eq!(fixture.bob.reopen().apply_rotation(&correct), Ok(RotationOutcome::Applied));
    assert_eq!(fixture.bob.store.apply_rotation(&correct), Ok(RotationOutcome::AlreadyStored));
}

#[test]
fn interrupted_rotation_transaction_never_commits_ratchet_or_ack() {
    use crate::epoch::{EpochError, RotationOutcome};
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let prepared = fixture.alice.store.prepare_rotation(CONVERSATION, [0xb8; 16],
        welcome.group_id, 1, REVISION).unwrap();
    let row = rotation_delivery(&prepared, &fixture.alice.member, 17);
    fixture.bob.store.connection().execute_batch("create trigger deny_rotation
        before insert on mls_rotation_inbox begin select raise(abort, 'simulated interruption'); end;"
    ).unwrap();
    assert_eq!(fixture.bob.store.apply_rotation(&row), Err(EpochError::Storage));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION), Ok(None));
    assert!(fixture.bob.store.unacked_rotations().unwrap().is_empty());
    assert_eq!(MlsGroup::load(fixture.bob.store.storage(),
        &GroupId::from_slice(&welcome.group_id)).unwrap().unwrap().epoch().as_u64(), 1);
    fixture.bob.store.connection().execute_batch("drop trigger deny_rotation").unwrap();
    assert_eq!(fixture.bob.reopen().apply_rotation(&row), Ok(RotationOutcome::Applied));
}

#[test]
fn second_rotation_uses_previous_committed_epoch_and_rejects_skipped_or_conflicting_order() {
    use crate::epoch::{EpochError, RotationOutcome};
    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    fixture.accept(&fixture.tablet, &welcome).unwrap();
    let first = fixture.alice.store.prepare_rotation(CONVERSATION, [0xc1; 16],
        welcome.group_id, 1, REVISION).unwrap();
    let first_row = rotation_delivery(&first, &fixture.alice.member, 4);
    for device in [&fixture.alice, &fixture.bob, &fixture.tablet] {
        assert_eq!(device.store.apply_rotation(&first_row), Ok(RotationOutcome::Applied));
    }
    let second = fixture.bob.store.prepare_rotation(CONVERSATION, [0xc2; 16],
        welcome.group_id, 2, REVISION).unwrap();
    assert_eq!(fixture.bob.reopen().load_rotation([0xc2; 16]), Ok(Some(second.clone())));
    let mut wrong = rotation_delivery(&second, &fixture.bob.member, 6);
    wrong.from_epoch = 1;
    wrong.to_epoch = 2;
    assert_eq!(fixture.tablet.store.apply_rotation(&wrong), Err(EpochError::StaleEpoch));
    let mut wrong = rotation_delivery(&second, &fixture.bob.member, 4);
    assert_eq!(fixture.tablet.store.apply_rotation(&wrong), Err(EpochError::OutOfOrder));
    wrong.delivery_order = 6;
    for device in [&fixture.alice, &fixture.bob, &fixture.tablet] {
        assert_eq!(device.reopen().apply_rotation(&wrong), Ok(RotationOutcome::Applied));
        assert_eq!(device.store.application_cursor(CONVERSATION).unwrap().unwrap().delivery_order, 6);
        assert_eq!(MlsGroup::load(device.store.storage(),
            &GroupId::from_slice(&welcome.group_id)).unwrap().unwrap().epoch().as_u64(), 3);
    }
}

#[test]
fn session_abi_roundtrips_same_roster_commit_and_native_receipt_without_trust_upgrade() {
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    use crate::{ffi::MlsPublicBuffer, session_ffi::{metochat_mls_v2_execute,
        metochat_mls_v2_free_private_buffer}};
    use serde_json::{json, Value};
    use std::ptr;

    fn execute(store: &MlsDeviceStore, owner: [u8; 16], mut operation: Value) -> (i32, Value) {
        operation.as_object_mut().unwrap().insert("owner_id".into(), json!(crate::format_uuid(owner)));
        let bytes = serde_json::to_vec(&operation).unwrap();
        let mut out = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
        let status = unsafe { metochat_mls_v2_execute(store, bytes.as_ptr(), bytes.len(), &mut out) };
        if status != 0 {
            assert!(out.data.is_null());
            return (status, Value::Null);
        }
        let value = serde_json::from_slice(unsafe {
            std::slice::from_raw_parts(out.data, out.length)
        }).unwrap();
        assert_eq!(unsafe { metochat_mls_v2_free_private_buffer(out.data, out.length) }, 0);
        (status, value)
    }

    let fixture = Fixture::new();
    let welcome = fixture.prepare().unwrap();
    fixture.accept(&fixture.bob, &welcome).unwrap();
    let commit_id = crate::format_uuid([0xdc; 16]);
    let prepare = json!({
        "operation":"prepare_rotation", "conversation_id":crate::format_uuid(CONVERSATION),
        "commit_id":commit_id, "enabled":true, "group_id":STANDARD.encode(welcome.group_id),
        "from_epoch":1, "membership_revision":REVISION,
    });
    assert_eq!(execute(&fixture.alice.store, BOB, prepare.clone()).0, 4);
    let (code, attempt) = execute(&fixture.alice.store, ALICE, prepare);
    assert_eq!(code, 0);
    assert_eq!(attempt["prepared"]["welcome_recipients"], json!([]));
    assert_eq!(attempt["prepared"]["welcome_wire"], Value::Null);
    let (code, retry) = execute(&fixture.alice.reopen(), ALICE, json!({
        "operation":"load_rotation", "commit_id":commit_id,
    }));
    assert_eq!(code, 0);
    assert_eq!(attempt, retry);
    let row = json!({
        "conversation_id":crate::format_uuid(CONVERSATION), "commit_id":commit_id,
        "sender_id":crate::format_uuid(ALICE), "sender_device_id":&fixture.alice.member.device_id,
        "group_id":STANDARD.encode(welcome.group_id), "from_epoch":1, "to_epoch":2,
        "from_membership_revision":REVISION, "to_membership_revision":REVISION,
        "from_roster":attempt["prepared"]["roster"].clone(),
        "to_roster":attempt["prepared"]["roster"].clone(),
        "commit_wire":attempt["prepared"]["commit_wire"].clone(),
        "wire_version":1, "delivery_order":10, "created_at":"2026-11-02T12:00:00Z",
    });
    assert_eq!(execute(&fixture.bob.store, BOB, json!({"operation":"apply_rotation","row":row})).0, 0);
    assert_eq!(execute(&fixture.alice.store, ALICE, json!({"operation":"apply_rotation","row":row})).0, 0);
    assert_eq!(execute(&fixture.bob.reopen(), BOB, json!({
        "operation":"cursor", "conversation_id":crate::format_uuid(CONVERSATION),
    })).1, json!({"delivery_order":10,"message_id":commit_id}));
    assert_eq!(execute(&fixture.alice.store, ALICE, json!({"operation":"mark_rotation_activated",
        "conversation_id":crate::format_uuid(CONVERSATION), "commit_id":commit_id,
    })).0, 8, "A relay activation marker without a native-merged recipient ACK fails");
    assert_eq!(execute(&fixture.alice.store, ALICE, json!({"operation":"mark_rotation_acknowledged",
        "conversation_id":crate::format_uuid(CONVERSATION), "commit_id":commit_id,
    })), (0, json!(true)));
    assert_eq!(execute(&fixture.alice.store, ALICE, json!({"operation":"mark_rotation_activated",
        "conversation_id":crate::format_uuid(CONVERSATION), "commit_id":commit_id,
    })), (0, json!(true)));
    assert_eq!(execute(&fixture.alice.store, ALICE, json!({"operation":"pending_rotations"})),
        (0, json!([])));
}

mod epoch_join_tests {
    include!("epoch_join_tests.rs");
}

// Reuse the identical three-owner-bound-device fixture for signed membership transitions.
// These are native tests, not a substitute for Android/iOS/Desktop integration.
#[path = "membership_tests.rs"]
mod membership_tests;

// The same three independent SQLCipher stores verify every MLS signer separately.
#[path = "verification_tests.rs"]
mod verification_tests;
