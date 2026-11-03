use super::*;
use crate::epoch_join::{EpochJoinError, EpochWelcomeDelivery};
use openmls::prelude::tls_codec::Deserialize as _;
use std::time::{SystemTime, UNIX_EPOCH};

const JOIN_COMMIT: [u8; 16] = [0x99; 16];

struct Successor {
    fixture: Fixture,
    desktop: Device,
    package: crate::PendingPackage,
    welcome: Vec<u8>,
    previous: Vec<Member>,
    next: Vec<Member>,
    group_id: [u8; 32],
}

impl Successor {
    fn new() -> Self {
        let fixture = Fixture::new();
        let initial = fixture.prepare().unwrap();
        let desktop = Device::new(fixture._directory.path(), "bob-desktop", BOB,
            0x94, "bob-desktop-03", 8);
        // This recipient is a fresh installation: it has no prior MLS group or directory pins.
        let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
        let package = desktop.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
        let verified = KeyPackageIn::tls_deserialize_exact(&package.wire).unwrap()
            .validate(fixture.alice.store.crypto(), ProtocolVersion::Mls10).unwrap();
        let group_id = initial.group_id;
        let mut group = MlsGroup::load(fixture.alice.store.storage(), &GroupId::from_slice(&group_id))
            .unwrap().unwrap();
        let signer = fixture.alice.store.signer().unwrap();
        let (_commit, successor, _) = group.add_members(&fixture.alice.store, &signer,
            &[verified]).unwrap();
        let welcome = successor.to_bytes().unwrap();
        group.merge_pending_commit(&fixture.alice.store).unwrap();
        assert_eq!(group.epoch().as_u64(), 2);
        let previous = fixture.members.clone();
        let mut next = previous.clone();
        for member in &mut next {
            if member.user_id == BOB { member.directory_revision = 8; }
        }
        next.push(desktop.member.clone());
        Self { fixture, desktop, package, welcome, previous, next, group_id }
    }

    fn row(&self) -> EpochWelcomeDelivery<'_> {
        EpochWelcomeDelivery {
            conversation_id: CONVERSATION, commit_id: JOIN_COMMIT, group_id: self.group_id,
            sender_id: ALICE, sender_device_id: &self.fixture.alice.member.device_id,
            from_epoch: 1, to_epoch: 2, from_revision: REVISION, to_revision: REVISION + 1,
            from_roster: &self.previous, to_roster: &self.next,
            own_package_ref: self.package.reference, welcome_wire: &self.welcome,
            wire_version: 1, delivery_order: 9,
        }
    }
}

#[test]
fn fresh_installation_joins_successor_with_first_observed_pins_and_no_old_epoch() {
    let successor = Successor::new();
    assert!(!successor.desktop.store.has_initial_group(CONVERSATION).unwrap());
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&successor.row()),
        Ok(JoinOutcome::Applied));
    let reopened = successor.desktop.reopen();
    assert_eq!(reopened.application_cursor(CONVERSATION).unwrap(),
        Some(crate::application::ApplicationCursor {
            delivery_order: 9, message_id: JOIN_COMMIT,
        }));
    assert!(reopened.has_initial_group(CONVERSATION).unwrap());
    assert_eq!(reopened.epoch_snapshot(CONVERSATION, successor.group_id, 1).err(),
        Some(crate::application::ApplicationError::StaleEpoch));
    let snapshot = reopened.current_epoch_snapshot(CONVERSATION, successor.group_id).unwrap();
    assert_eq!((snapshot.epoch, snapshot.revision, snapshot.members.len()), (2, REVISION + 1, 4));
    assert_eq!(reopened.unacked_epoch_welcomes(), Ok(vec![(CONVERSATION, JOIN_COMMIT)]));
    assert_eq!(reopened.accept_epoch_welcome(&successor.row()), Ok(JoinOutcome::AlreadyStored));
    reopened.mark_epoch_welcome_acknowledged(CONVERSATION, JOIN_COMMIT).unwrap();
    assert_eq!(successor.desktop.reopen().unacked_epoch_welcomes(), Ok(Vec::new()));
    assert_eq!(successor.desktop.reopen().accept_epoch_welcome(&successor.row()),
        Ok(JoinOutcome::AlreadyStored));
    // Native-only interop fixture: this does not exercise the product's live-relay/owner
    // send gate or authenticate first-contact identity. The joined device can form an epoch-2
    // ciphertext that the existing MLS sender can authenticate.
    let client = [0xa6; 16];
    let content = bound_content(CONVERSATION, client, "successor epoch");
    let outbound = reopened.prepare_application(CONVERSATION, client, &content,
        successor.group_id, 2, REVISION + 1).unwrap();
    let mut author = MlsGroup::load(successor.fixture.alice.store.storage(),
        &GroupId::from_slice(&successor.group_id)).unwrap().unwrap();
    let input = MlsMessageIn::tls_deserialize_exact(&outbound.wire).unwrap()
        .try_into_protocol_message().unwrap();
    let processed = author.process_message(&successor.fixture.alice.store, input).unwrap();
    assert_eq!(processed.credential().serialized_content(),
        successor.desktop.member.credential().as_slice());
    assert!(matches!(processed.into_content(),
        ProcessedMessageContent::ApplicationMessage(message)
            if message.into_bytes().ends_with(&content)));
    reopened.acknowledge_application(client, [0xa7; 16], 1_700_000_000_000_007, false).unwrap();
    assert_eq!(reopened.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
    let mut changed = successor.row();
    changed.delivery_order = 10;
    assert_eq!(reopened.accept_epoch_welcome(&changed), Err(EpochJoinError::Conflict));
}

#[test]
fn forged_welcome_or_interrupted_inbox_never_consumes_private_package_or_pins() {
    let successor = Successor::new();
    let mut corrupted = successor.welcome.clone();
    let last = corrupted.len() - 1;
    corrupted[last] ^= 1;
    let mut forged = successor.row();
    forged.welcome_wire = &corrupted;
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&forged),
        Err(EpochJoinError::WrongWelcome));
    let count: i64 = successor.desktop.store.connection().query_row(
        "select count(*) from observed_directory_revision", [], |r| r.get(0),
    ).unwrap();
    assert_eq!(count, 0);
    assert_eq!(successor.desktop.store.application_cursor(CONVERSATION), Ok(None));
    let mut wrong_epoch = successor.row();
    wrong_epoch.from_epoch = 2;
    wrong_epoch.to_epoch = 3;
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&wrong_epoch),
        Err(EpochJoinError::WrongWelcome));
    let mut wrong_ref = successor.row();
    wrong_ref.own_package_ref = [0x77; 32];
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&wrong_ref),
        Err(EpochJoinError::InvalidKeyPackage));
    successor.desktop.store.connection().execute_batch("create trigger fail_join
        before insert on mls_epoch_welcome_inbox begin select raise(abort, 'simulated crash'); end;")
        .unwrap();
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&successor.row()),
        Err(EpochJoinError::Storage));
    assert!(MlsGroup::load(successor.desktop.store.storage(),
        &GroupId::from_slice(&successor.group_id)).unwrap().is_none());
    let count: i64 = successor.desktop.store.connection().query_row(
        "select count(*) from observed_directory_revision", [], |r| r.get(0),
    ).unwrap();
    assert_eq!(count, 0);
    successor.desktop.store.connection().execute_batch("drop trigger fail_join").unwrap();
    assert_eq!(successor.desktop.reopen().accept_epoch_welcome(&successor.row()),
        Ok(JoinOutcome::Applied));
}

#[test]
fn session_abi_accepts_only_owner_bound_successor_and_retries_exact_native_receipt() {
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    use crate::{ffi::MlsPublicBuffer, session_ffi::{metochat_mls_v2_execute,
        metochat_mls_v2_free_private_buffer}};
    use serde_json::{json, Value};
    use std::ptr;

    fn call(store: &MlsDeviceStore, owner: [u8; 16], mut input: Value) -> (i32, Value) {
        input.as_object_mut().unwrap().insert("owner_id".into(), json!(crate::format_uuid(owner)));
        let bytes = serde_json::to_vec(&input).unwrap();
        let mut out = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
        let code = unsafe { metochat_mls_v2_execute(store, bytes.as_ptr(), bytes.len(), &mut out) };
        if code != 0 { assert!(out.data.is_null()); return (code, Value::Null); }
        let result = serde_json::from_slice(unsafe {
            std::slice::from_raw_parts(out.data, out.length)
        }).unwrap();
        assert_eq!(unsafe { metochat_mls_v2_free_private_buffer(out.data, out.length) }, 0);
        (code, result)
    }
    let members = |roster: &[Member]| roster.iter().map(|member| json!({
        "user_id":crate::format_uuid(member.user_id), "device_id":&member.device_id,
        "signature_key":STANDARD.encode(member.signature_key),
        "credential_identity":String::from_utf8(member.credential()).unwrap(),
        "revision":member.directory_revision,
    })).collect::<Vec<_>>();
    let successor = Successor::new();
    let welcome = json!({
        "conversation_id":crate::format_uuid(CONVERSATION),
        "commit_id":crate::format_uuid(JOIN_COMMIT),
        "sender_id":crate::format_uuid(ALICE),
        "sender_device_id":&successor.fixture.alice.member.device_id,
        "group_id":STANDARD.encode(successor.group_id), "from_epoch":1, "to_epoch":2,
        "from_membership_revision":REVISION, "to_membership_revision":REVISION+1,
        "from_roster":members(&successor.previous), "to_roster":members(&successor.next),
        "welcome_wire":STANDARD.encode(&successor.welcome),
        "wire_version":1, "package_ref":STANDARD.encode(successor.package.reference),
        "delivery_order":9, "created_at":"2026-11-02T12:00:00Z", "acknowledged_at":null,
    });
    let input = json!({"operation":"accept_epoch_welcome","welcome":welcome});
    assert_eq!(call(&successor.desktop.store, ALICE, input.clone()).0, 4);
    assert_eq!(call(&successor.desktop.store, BOB, input.clone()),
        (0, json!({"joined":true,"already_stored":false})));
    assert_eq!(call(&successor.desktop.reopen(), BOB, input),
        (0, json!({"joined":true,"already_stored":true})));
    let pending = json!({"operation":"unacked_epoch_welcomes"});
    assert_eq!(call(&successor.desktop.reopen(), BOB, pending.clone()),
        (0, json!([{"conversation_id":crate::format_uuid(CONVERSATION),
            "commit_id":crate::format_uuid(JOIN_COMMIT)}])));
    let ack = json!({"operation":"mark_epoch_welcome_acknowledged",
        "conversation_id":crate::format_uuid(CONVERSATION),
        "commit_id":crate::format_uuid(JOIN_COMMIT)});
    assert_eq!(call(&successor.desktop.reopen(), BOB, ack), (0, json!(true)));
    assert_eq!(call(&successor.desktop.reopen(), BOB, pending), (0, json!([])));
}

#[test]
fn already_pinned_different_signer_or_missing_new_leaf_refuses_successor_join() {
    let successor = Successor::new();
    // Previously observed peer keys must not be overwritten just because a Welcome arrived.
    let wrong = crate::ObservedDevice {
        device_id: successor.fixture.alice.member.device_id.clone(), signature_key: [0x77; 32],
    };
    successor.desktop.store.observe_directory(ALICE, 4, &[wrong]).unwrap();
    assert_eq!(successor.desktop.store.accept_epoch_welcome(&successor.row()),
        Err(EpochJoinError::UntrustedRoster));
    let accepted: i64 = successor.desktop.store.connection().query_row(
        "select count(*) from mls_accepted_refs", [], |r| r.get(0),
    ).unwrap();
    assert_eq!(accepted, 0);
    assert_eq!(successor.desktop.store.application_cursor(CONVERSATION), Ok(None));
    // A changed server target roster is not a signed MLS tree, even with a valid Welcome.
    let other = Successor::new();
    let mut missing = other.next.clone();
    missing.retain(|member| member.device_id != other.fixture.tablet.member.device_id);
    let mut row = other.row();
    row.to_roster = &missing;
    assert_eq!(other.desktop.store.accept_epoch_welcome(&row), Err(EpochJoinError::IncompleteRoster));
    assert!(other.desktop.store.unacked_epoch_welcomes().unwrap().is_empty());
}
