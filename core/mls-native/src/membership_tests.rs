use super::*;
use crate::{application::ApplicationError,
    epoch_join::EpochWelcomeDelivery,
    membership::{MembershipDelivery, MembershipError, MembershipIntent, MembershipOutcome}};

const REMOVE: [u8; 16] = [0xa1; 16];
const ADD: [u8; 16] = [0xa2; 16];

fn initial_group(fixture: &Fixture) -> PreparedWelcome {
    let welcome = fixture.prepare().unwrap();
    assert_eq!(fixture.accept(&fixture.bob, &welcome), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.accept(&fixture.tablet, &welcome), Ok(JoinOutcome::Applied));
    welcome
}

// The ordinary fixture has TWO Bob installations. Removing Alice there must retain both,
// so use a genuine two-person, one-installation-per-account group for singleton regressions.
struct TwoPersonGroup {
    _directory: tempfile::TempDir,
    alice: Device,
    bob: Device,
    members: Vec<Member>,
    group: [u8; 32],
}

fn two_person_group() -> TwoPersonGroup {
    let directory = tempfile::tempdir().unwrap();
    let alice = Device::new(directory.path(), "alice", ALICE, 0x91, "alice-phone-01", 4);
    let bob = Device::new(directory.path(), "bob", BOB, 0x92, "bob-phone-01", 7);
    let members = vec![alice.member.clone(), bob.member.clone()];
    for device in [&alice, &bob] {
        for (user_id, member) in [(ALICE, &alice.member), (BOB, &bob.member)] {
            assert_eq!(device.store.observe_directory(user_id, member.directory_revision, &[
                crate::ObservedDevice { device_id: member.device_id.clone(),
                    signature_key: member.signature_key },
            ]), Ok(crate::DirectoryObservation::FirstObservedUnverified));
        }
    }
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let package = bob.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
    let claimed = ClaimedPackage { target: PackageTarget {
        member: bob.member.clone(), package_ref: package.reference,
    }, wire: package.wire.clone() };
    let welcome = alice.store.prepare_initial(CONVERSATION, BOOTSTRAP, REVISION,
        &members, &[claimed]).unwrap();
    assert_eq!(bob.store.accept_initial(CONVERSATION, BOOTSTRAP, welcome.group_id,
        REVISION, &alice.member, &members, &welcome.recipients,
        package.reference, &welcome.wire), Ok(JoinOutcome::Applied));
    TwoPersonGroup { _directory: directory, alice, bob, members, group: welcome.group_id }
}

fn remove_intent(fixture: &Fixture, group: [u8; 32]) -> MembershipIntent {
    MembershipIntent { conversation_id: CONVERSATION, commit_id: REMOVE, group_id: group,
        from_epoch: 1, from_revision: REVISION, to_revision: REVISION,
        to_roster: fixture.members[..2].to_vec() }
}

fn removal<'a>(fixture: &'a Fixture, group: [u8; 32], commit: &'a [u8],
    target: &'a [Member]) -> MembershipDelivery<'a> {
    MembershipDelivery { conversation_id: CONVERSATION, commit_id: REMOVE, group_id: group,
        sender_id: ALICE, sender_device_id: &fixture.alice.member.device_id,
        from_epoch: 1, to_epoch: 2, from_revision: REVISION, to_revision: REVISION,
        from_roster: &fixture.members, to_roster: target, commit_wire: commit,
        wire_version: 1, delivery_order: 15 }
}

#[test]
fn durable_reservation_precedes_claim_and_removal_preserves_history_and_ack() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let tablet_code = fixture.tablet.store.own_device_code().unwrap().comparison_code;
    assert_eq!(fixture.bob.store.compare_group_device_code(CONVERSATION, BOB,
        &fixture.tablet.member.device_id, &tablet_code), Ok(true));
    let intent = remove_intent(&fixture, group);
    assert_eq!(fixture.alice.store.reserve_membership(&intent), Ok(intent.clone()));
    // A crash before any package claim cannot produce a different Commit ID.
    let reopened = fixture.alice.reopen();
    assert_eq!(reopened.pending_memberships(), Ok(vec![intent.clone()]));
    assert_eq!(reopened.local_comparison_snapshot(CONVERSATION),
        Err(crate::verification::IdentityCheckError::Conflict),
        "even a reserved-but-unstaged group mutation hides the active lock after restart");
    assert_eq!(reopened.group_device_codes(CONVERSATION),
        Err(crate::verification::IdentityCheckError::Conflict),
        "the old roster cannot be presented for approval during a pending mutation");
    let mut different = intent.clone();
    different.commit_id = [0xb1; 16];
    assert_eq!(reopened.reserve_membership(&different), Err(MembershipError::Conflict));
    assert_eq!(reopened.reserve_membership(&intent), Ok(intent.clone()));
    let prepared = reopened.prepare_membership(CONVERSATION, &[]).unwrap();
    assert_eq!(prepared.intent, intent);
    assert!(prepared.recipients.is_empty());
    assert!(prepared.welcome_wire.is_none());
    assert_eq!(reopened.load_prepared_membership(CONVERSATION).unwrap(), Some(prepared.clone()));
    assert_eq!(reopened.prepare_membership(CONVERSATION, &[]), Ok(prepared.clone()));
    assert_eq!(reopened.local_comparison_snapshot(CONVERSATION),
        Err(crate::verification::IdentityCheckError::Conflict),
        "a pending changed-roster Commit cannot look like a stable current tree");

    let row = removal(&fixture, group, &prepared.commit_wire, &intent.to_roster);
    let mut tampered = prepared.commit_wire.clone();
    *tampered.last_mut().unwrap() ^= 1;
    let bad = removal(&fixture, group, &tampered, &intent.to_roster);
    assert_eq!(fixture.bob.store.accept_membership_commit(&bad),
        Err(MembershipError::InvalidCommit));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION), Ok(None));
    assert_eq!(fixture.bob.store.current_epoch_snapshot(CONVERSATION, group).unwrap().epoch, 1);
    assert_eq!(fixture.bob.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    let old_approval: i64 = fixture.bob.store.connection().query_row(
        "select count(*) from mls_device_verification where user_id=?1 and device_id=?2",
        rusqlite::params![BOB.as_slice(), &fixture.tablet.member.device_id], |r| r.get(0),
    ).unwrap();
    assert_eq!(old_approval, 0, "a removed installation cannot regain its old local approval");
    assert_eq!(reopened.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    assert_eq!(reopened.accept_membership_commit(&row), Ok(MembershipOutcome::AlreadyStored));
    assert_eq!(fixture.bob.store.unacknowledged_memberships(), Ok(vec![(CONVERSATION, REMOVE)]));
    assert_eq!(reopened.unacknowledged_memberships(), Ok(vec![(CONVERSATION, REMOVE)]));
    assert_eq!(fixture.bob.store.mark_membership_acknowledged(CONVERSATION, REMOVE), Ok(()));
    assert_eq!(reopened.mark_membership_acknowledged(CONVERSATION, REMOVE), Ok(()));
    assert_eq!(reopened.mark_membership_activated(CONVERSATION, REMOVE), Ok(()));
    assert_eq!(reopened.pending_memberships(), Ok(vec![]));
    assert_eq!(reopened.mark_membership_activated(CONVERSATION, REMOVE), Ok(()));
    assert_eq!(reopened.epoch_snapshot(CONVERSATION, group, 1).unwrap().members.len(), 3);
    assert_eq!(reopened.epoch_snapshot(CONVERSATION, group, 2).unwrap().members.len(), 2);
    let current = reopened.local_comparison_snapshot(CONVERSATION).unwrap();
    assert_eq!(current.epoch, 2);
    assert_eq!(current.roster.len(), 2);
    assert_eq!(current.checked, vec![false, false],
        "a removed tablet's approval cannot remain in the successor roster");
    assert_eq!(reopened.application_cursor(CONVERSATION).unwrap().unwrap().message_id, REMOVE);
    // A removed member retains only the old epoch group and never receives successor secrets.
    assert_eq!(fixture.tablet.store.current_epoch_snapshot(CONVERSATION, group).unwrap().epoch, 1);
}

#[test]
fn a_two_account_group_can_commit_to_one_retained_signed_leaf() {
    let fixture = two_person_group();
    let group = fixture.group;
    // The remaining member authors the Commit: OpenMLS cannot commit its own removal.
    let intent = MembershipIntent { conversation_id: CONVERSATION, commit_id: REMOVE,
        group_id: group, from_epoch: 1, from_revision: REVISION,
        to_revision: REVISION + 1, to_roster: vec![fixture.bob.member.clone()] };
    fixture.bob.store.reserve_membership(&intent).unwrap();
    let prepared = fixture.bob.store.prepare_membership(CONVERSATION, &[]).unwrap();
    assert!(prepared.welcome_wire.is_none());
    let row = MembershipDelivery { conversation_id: CONVERSATION, commit_id: REMOVE,
        group_id: group, sender_id: BOB, sender_device_id: &fixture.bob.member.device_id,
        from_epoch: 1, to_epoch: 2, from_revision: REVISION,
        to_revision: REVISION + 1, from_roster: &fixture.members,
        to_roster: &intent.to_roster, commit_wire: &prepared.commit_wire,
        wire_version: 1, delivery_order: 15 };
    assert_eq!(fixture.bob.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    assert_eq!(fixture.bob.store.mark_membership_acknowledged(CONVERSATION, REMOVE), Ok(()));
    let reopened = fixture.bob.reopen();
    assert_eq!(reopened.mark_membership_activated(CONVERSATION, REMOVE), Ok(()));
    let current = reopened.local_comparison_snapshot(CONVERSATION).unwrap();
    assert_eq!(current.epoch, 2);
    assert_eq!(current.roster, intent.to_roster);
    assert_eq!(current.checked, vec![false]);
    let next_client = [0xb3; 16];
    let content = bound_content(CONVERSATION, next_client, "future singleton MLS message");
    let next = reopened.prepare_application(CONVERSATION, next_client,
        &content, group, 2, REVISION + 1).unwrap();
    assert_eq!(next.roster, intent.to_roster);
    assert!(!next.wire.is_empty(), "single-leaf successor can still encrypt");
    assert_eq!(fixture.alice.store.current_epoch_snapshot(CONVERSATION, group).unwrap().epoch, 1);
}

#[test]
fn a_single_retained_leaf_can_add_a_new_member_with_a_verified_successor_welcome() {
    let fixture = two_person_group();
    let group = fixture.group;
    let retained = vec![fixture.bob.member.clone()];
    let remove = MembershipIntent { conversation_id: CONVERSATION, commit_id: REMOVE,
        group_id: group, from_epoch: 1, from_revision: REVISION,
        to_revision: REVISION + 1, to_roster: retained.clone() };
    fixture.bob.store.reserve_membership(&remove).unwrap();
    let prepared = fixture.bob.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let row = MembershipDelivery { conversation_id: CONVERSATION, commit_id: REMOVE,
        group_id: group, sender_id: BOB, sender_device_id: &fixture.bob.member.device_id,
        from_epoch: 1, to_epoch: 2, from_revision: REVISION,
        to_revision: REVISION + 1, from_roster: &fixture.members, to_roster: &retained,
        commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 15 };
    fixture.bob.store.accept_membership_commit(&row).unwrap();
    fixture.bob.store.mark_membership_acknowledged(CONVERSATION, REMOVE).unwrap();
    fixture.bob.store.mark_membership_activated(CONVERSATION, REMOVE).unwrap();

    let carol_id = [0x55; 16];
    let carol = Device::new(fixture._directory.path(), "carol", carol_id,
        0x95, "carol-phone-01", 1);
    for device in [&fixture.bob, &carol] {
        assert_eq!(device.store.observe_directory(carol_id, 1, &[
            crate::ObservedDevice { device_id: carol.member.device_id.clone(),
                signature_key: carol.member.signature_key },
        ]), Ok(crate::DirectoryObservation::FirstObservedUnverified));
    }
    assert_eq!(carol.store.observe_directory(BOB, fixture.bob.member.directory_revision, &[
        crate::ObservedDevice { device_id: fixture.bob.member.device_id.clone(),
            signature_key: fixture.bob.member.signature_key },
    ]), Ok(crate::DirectoryObservation::FirstObservedUnverified));
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let package = carol.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
    let target = vec![fixture.bob.member.clone(), carol.member.clone()];
    let add = MembershipIntent { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, from_epoch: 2, from_revision: REVISION + 1,
        to_revision: REVISION + 2, to_roster: target.clone() };
    fixture.bob.store.reserve_membership(&add).unwrap();
    let claimed = ClaimedPackage { target: PackageTarget {
        member: carol.member.clone(), package_ref: package.reference,
    }, wire: package.wire.clone() };
    let prepared = fixture.bob.store.prepare_membership(CONVERSATION, &[claimed]).unwrap();
    let commit = MembershipDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, sender_id: BOB, sender_device_id: &fixture.bob.member.device_id,
        from_epoch: 2, to_epoch: 3, from_revision: REVISION + 1,
        to_revision: REVISION + 2, from_roster: &retained, to_roster: &target,
        commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 16 };
    assert_eq!(fixture.bob.store.accept_membership_commit(&commit), Ok(MembershipOutcome::Applied));
    let welcome = EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, sender_id: BOB, sender_device_id: &fixture.bob.member.device_id,
        from_epoch: 2, to_epoch: 3, from_revision: REVISION + 1,
        to_revision: REVISION + 2, from_roster: &retained, to_roster: &target,
        own_package_ref: package.reference, welcome_wire: prepared.welcome_wire.as_ref().unwrap(),
        wire_version: 1, delivery_order: 16 };
    assert_eq!(carol.store.accept_epoch_welcome(&welcome), Ok(JoinOutcome::Applied));
    assert_eq!(carol.store.epoch_snapshot(CONVERSATION, group, 2).err(),
        Some(ApplicationError::StaleEpoch), "new member cannot import singleton-era keys");
    assert_eq!(carol.store.epoch_snapshot(CONVERSATION, group, 3).unwrap().members, target);
}

#[test]
fn failed_inbox_insert_rolls_back_mls_merge_pins_and_cursor() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let tablet_code = fixture.tablet.store.own_device_code().unwrap().comparison_code;
    assert_eq!(fixture.bob.store.compare_group_device_code(CONVERSATION, BOB,
        &fixture.tablet.member.device_id, &tablet_code), Ok(true));
    let intent = remove_intent(&fixture, group);
    fixture.alice.store.reserve_membership(&intent).unwrap();
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let row = removal(&fixture, group, &prepared.commit_wire, &intent.to_roster);
    fixture.bob.store.connection().execute_batch("create trigger fail_membership
        before insert on mls_membership_inbox
        begin select raise(abort, 'simulated interrupted membership'); end;").unwrap();
    assert_eq!(fixture.bob.store.accept_membership_commit(&row), Err(MembershipError::Storage));
    let retained_approval: i64 = fixture.bob.store.connection().query_row(
        "select count(*) from mls_device_verification where user_id=?1 and device_id=?2",
        rusqlite::params![BOB.as_slice(), &fixture.tablet.member.device_id], |r| r.get(0),
    ).unwrap();
    assert_eq!(retained_approval, 1, "a failed Commit must not revoke an earlier comparison");
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION), Ok(None));
    assert_eq!(fixture.bob.store.current_epoch_snapshot(CONVERSATION, group).unwrap().epoch, 1);
    assert_eq!(fixture.bob.store.check_roster(&fixture.members).unwrap(),
        serde_json::to_vec(&fixture.members).unwrap());
    fixture.bob.store.connection().execute_batch("drop trigger fail_membership").unwrap();
    assert_eq!(fixture.bob.reopen().accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
}

#[test]
fn second_epoch_transition_adds_new_device_and_welcome_cannot_import_old_keys() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let first = remove_intent(&fixture, group);
    fixture.alice.store.reserve_membership(&first).unwrap();
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let row = removal(&fixture, group, &prepared.commit_wire, &first.to_roster);
    assert_eq!(fixture.bob.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    assert_eq!(fixture.alice.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    fixture.alice.store.mark_membership_activated(CONVERSATION, REMOVE).unwrap();

    let new_device = Device::new(fixture._directory.path(), "bob-desktop", BOB,
        0x94, "bob-desktop-03", 8);
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let package = new_device.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
    let mut target = first.to_roster.clone();
    target[1].directory_revision = 8;
    target.push(new_device.member.clone());
    let intent = MembershipIntent { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, from_epoch: 2, from_revision: REVISION, to_revision: REVISION,
        to_roster: target.clone() };
    assert_eq!(fixture.alice.store.reserve_membership(&intent), Ok(intent.clone()));
    let claimed = ClaimedPackage { target: PackageTarget {
        member: new_device.member.clone(), package_ref: package.reference,
    }, wire: package.wire.clone() };
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[claimed]).unwrap();
    assert_eq!(prepared.recipients.len(), 1);
    assert!(prepared.welcome_wire.is_some());
    let commit = MembershipDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, sender_id: ALICE, sender_device_id: &fixture.alice.member.device_id,
        from_epoch: 2, to_epoch: 3, from_revision: REVISION, to_revision: REVISION,
        from_roster: &first.to_roster, to_roster: &target,
        commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 16 };
    assert_eq!(fixture.bob.store.accept_membership_commit(&commit), Ok(MembershipOutcome::Applied));
    assert_eq!(fixture.alice.store.accept_membership_commit(&commit), Ok(MembershipOutcome::Applied));
    let welcome = EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id,
        from_epoch: 2, to_epoch: 3, from_revision: REVISION, to_revision: REVISION,
        from_roster: &first.to_roster, to_roster: &target,
        own_package_ref: package.reference,
        welcome_wire: prepared.welcome_wire.as_ref().unwrap(),
        wire_version: 1, delivery_order: 16 };
    assert_eq!(new_device.store.accept_epoch_welcome(&welcome), Ok(JoinOutcome::Applied));
    assert_eq!(new_device.store.epoch_snapshot(CONVERSATION, group, 2).err(),
        Some(ApplicationError::StaleEpoch));
    assert_eq!(fixture.alice.store.epoch_snapshot(CONVERSATION, group, 1).unwrap().members.len(), 3);
    assert_eq!(fixture.alice.store.epoch_snapshot(CONVERSATION, group, 2).unwrap().members.len(), 2);
    assert_eq!(fixture.alice.store.epoch_snapshot(CONVERSATION, group, 3).unwrap().members.len(), 3);
    assert_eq!(fixture.alice.store.pending_memberships(), Ok(vec![intent]));
    fixture.alice.store.mark_membership_activated(CONVERSATION, ADD).unwrap();
    assert!(fixture.alice.store.pending_memberships().unwrap().is_empty());
}

#[test]
fn one_native_commit_adds_two_accounts_and_three_installations_with_one_welcome() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let carol = [0x55; 16];
    let dave = [0x66; 16];
    let newcomers = [
        Device::new(fixture._directory.path(), "carol-phone", carol, 0x95, "carol-phone-01", 3),
        Device::new(fixture._directory.path(), "carol-tablet", carol, 0x96, "carol-tablet-02", 3),
        Device::new(fixture._directory.path(), "dave-phone", dave, 0x97, "dave-phone-01", 6),
    ];
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let packages: Vec<_> = newcomers.iter().map(|device|
        device.store.generate_packages(1, now + 3600, now).unwrap().remove(0)).collect();
    let mut roster = fixture.members.clone();
    roster.extend(newcomers.iter().map(|device| device.member.clone()));
    let intent = MembershipIntent { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, from_epoch: 1, from_revision: REVISION, to_revision: REVISION + 2,
        to_roster: roster.clone() };
    assert_eq!(fixture.alice.store.reserve_membership(&intent), Ok(intent.clone()));
    let reopened = fixture.alice.reopen();
    assert_eq!(reopened.pending_memberships(), Ok(vec![intent.clone()]));
    let mut changed = intent.clone();
    changed.to_roster.pop();
    assert_eq!(reopened.reserve_membership(&changed), Err(MembershipError::Conflict),
        "a lost reply cannot replace the reserved account set or Commit");
    let claimed: Vec<_> = newcomers.iter().zip(packages.iter()).map(|(device, package)|
        ClaimedPackage { target: PackageTarget {
            member: device.member.clone(), package_ref: package.reference,
        }, wire: package.wire.clone() }).collect();
    let prepared = reopened.prepare_membership(CONVERSATION, &claimed).unwrap();
    assert_eq!(prepared.intent, intent);
    assert_eq!(prepared.recipients.len(), 3);
    assert!(prepared.welcome_wire.is_some(), "one Commit carries one Welcome for all new leaves");
    assert_eq!(reopened.prepare_membership(CONVERSATION, &claimed), Ok(prepared.clone()),
        "recovery reuses the same native Commit and Welcome bytes");

    let row = MembershipDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: group, sender_id: ALICE, sender_device_id: &fixture.alice.member.device_id,
        from_epoch: 1, to_epoch: 2, from_revision: REVISION, to_revision: REVISION + 2,
        from_roster: &fixture.members, to_roster: &roster,
        commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 15 };
    for old in [&fixture.bob, &fixture.tablet] {
        assert_eq!(old.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
        assert_eq!(old.store.epoch_snapshot(CONVERSATION, group, 2).unwrap().members.len(), 6);
    }
    assert_eq!(reopened.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    for (device, package) in newcomers.iter().zip(packages.iter()) {
        let welcome = EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: ADD,
            group_id: group, sender_id: ALICE,
            sender_device_id: &fixture.alice.member.device_id,
            from_epoch: 1, to_epoch: 2, from_revision: REVISION, to_revision: REVISION + 2,
            from_roster: &fixture.members, to_roster: &roster,
            own_package_ref: package.reference, welcome_wire: prepared.welcome_wire.as_ref().unwrap(),
            wire_version: 1, delivery_order: 15 };
        assert_eq!(device.store.accept_epoch_welcome(&welcome), Ok(JoinOutcome::Applied));
        let signed = device.store.epoch_snapshot(CONVERSATION, group, 2).unwrap();
        assert_eq!(signed.members.len(), 6);
        assert_eq!(signed.revision, REVISION + 2);
    }
    assert_eq!(reopened.mark_membership_activated(CONVERSATION, ADD), Ok(()));
    assert!(reopened.pending_memberships().unwrap().is_empty());
    let comparison = reopened.local_comparison_snapshot(CONVERSATION).unwrap();
    assert_eq!(comparison.roster, roster);
    assert!(comparison.checked.iter().all(|checked| !checked),
        "a signed batch Commit must never independently approve new identities");
}

#[test]
fn historical_ciphertext_remains_bound_to_old_signed_roster_after_device_removal() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let old_client = [0xc1; 16];
    let old_content = bound_content(CONVERSATION, old_client, "old member era");
    let old = fixture.alice.store.prepare_application(CONVERSATION, old_client,
        &old_content, group, 1, REVISION).unwrap();
    let old_row = delivery(&old, &fixture.alice.member, [0xc2; 16], 1);
    fixture.alice.store.acknowledge_application(old_client, old_row.message_id,
        old_row.created_at_us, false).unwrap();
    for device in [&fixture.alice, &fixture.bob] {
        device.store.stage_application(&old_row).unwrap();
        device.store.complete_application(&old_row).unwrap();
    }
    let intent = remove_intent(&fixture, group);
    fixture.alice.store.reserve_membership(&intent).unwrap();
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let row = removal(&fixture, group, &prepared.commit_wire, &intent.to_roster);
    let row = MembershipDelivery { delivery_order: 2, ..row };
    fixture.bob.store.accept_membership_commit(&row).unwrap();
    fixture.alice.store.accept_membership_commit(&row).unwrap();
    fixture.alice.store.mark_membership_activated(CONVERSATION, REMOVE).unwrap();
    for device in [&fixture.alice, &fixture.bob] {
        let history = device.store.application_history(CONVERSATION, None, 10).unwrap();
        assert_eq!(history.len(), 1);
        assert_eq!(history[0].content, old_content);
        assert_eq!(history[0].epoch, 1);
    }
    let new_client = [0xc3; 16];
    let new_content = bound_content(CONVERSATION, new_client, "removed member has no key");
    let new = fixture.alice.store.prepare_application(CONVERSATION, new_client,
        &new_content, group, 2, REVISION).unwrap();
    let fresh = delivery(&new, &fixture.alice.member, [0xc4; 16], 3);
    fixture.alice.store.acknowledge_application(new_client, fresh.message_id,
        fresh.created_at_us, false).unwrap();
    for device in [&fixture.alice, &fixture.bob] {
        device.store.stage_application(&fresh).unwrap();
        device.store.complete_application(&fresh).unwrap();
        let history = device.store.application_history(CONVERSATION, None, 10).unwrap();
        assert_eq!(history.iter().map(|item| item.epoch).collect::<Vec<_>>(), vec![2, 1]);
        assert_eq!(history[1].content, old_content);
    }
    assert_eq!(fixture.tablet.store.epoch_snapshot(CONVERSATION, group, 2).err(),
        Some(ApplicationError::StaleEpoch));
}

mod rejoin_tests {
    include!("rejoin_tests.rs");
}

#[test]
fn changed_sender_key_or_delivery_order_cannot_replay_the_signed_transition() {
    let fixture = Fixture::new();
    let group = initial_group(&fixture).group_id;
    let intent = remove_intent(&fixture, group);
    fixture.alice.store.reserve_membership(&intent).unwrap();
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let row = removal(&fixture, group, &prepared.commit_wire, &intent.to_roster);
    let mut swapped = intent.to_roster.clone();
    swapped[1].signature_key = [0x52; 32];
    assert_eq!(fixture.bob.store.accept_membership_commit(&removal(&fixture, group,
        &prepared.commit_wire, &swapped)), Err(MembershipError::UntrustedRoster));
    let wrong_sender = MembershipDelivery {
        sender_id: BOB, sender_device_id: &fixture.bob.member.device_id, ..row
    };
    assert_eq!(fixture.bob.store.accept_membership_commit(&wrong_sender),
        Err(MembershipError::WrongSigner));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION), Ok(None));
    assert_eq!(fixture.bob.store.accept_membership_commit(&row), Ok(MembershipOutcome::Applied));
    let reordered = MembershipDelivery { delivery_order: 16, ..row };
    assert_eq!(fixture.bob.store.accept_membership_commit(&reordered),
        Err(MembershipError::Conflict));
    assert_eq!(fixture.bob.store.application_cursor(CONVERSATION).unwrap().unwrap().message_id,
        REMOVE);
}

/// Two independently signed chats can lag the same account-wide installation directory.
/// The first was authored by Alice; the second was authored by Bob and joined by Alice. Both
/// must use distinct single-use packages and keep their own immutable Commit reservations.
#[test]
fn retained_signer_adds_new_installation_in_two_chats_after_global_pins_advance() {
    use crate::{epoch::EpochError, epoch_join::EpochWelcomeDelivery,
        verification::IdentityCheckError};

    fn ordered_message<'a>(prepared: &'a PreparedApplication, sender: &'a Member,
        message_id: [u8; 16], delivery_order: i64) -> ApplicationDelivery<'a> {
        ApplicationDelivery { message_id, conversation_id: prepared.conversation_id,
            client_id: prepared.client_id, group_id: prepared.group_id, epoch: prepared.epoch,
            membership_revision: prepared.membership_revision, wire_version: prepared.wire_version,
            sender_id: sender.user_id, sender_device_id: &sender.device_id,
            roster: &prepared.roster, wire: &prepared.wire, delivery_order,
            created_at_us: 1_700_000_000_000_000 + delivery_order,
            sender_was_group_admin: false }
    }

    const SECOND_CONVERSATION: [u8; 16] = [0xb4; 16];
    const SECOND_BOOTSTRAP: [u8; 16] = [0xb5; 16];
    const SECOND_ADD: [u8; 16] = [0xb6; 16];
    let fixture = two_person_group();
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;

    // Bob is the author of this group, but the unchanged Alice installation is also a member.
    let alice_package = fixture.alice.store.generate_packages(1, now + 3600, now)
        .unwrap().remove(0);
    let second_initial = fixture.bob.store.prepare_initial(SECOND_CONVERSATION,
        SECOND_BOOTSTRAP, REVISION, &fixture.members, &[ClaimedPackage {
            target: PackageTarget { member: fixture.alice.member.clone(),
                package_ref: alice_package.reference },
            wire: alice_package.wire.clone(),
        }]).unwrap();
    assert_eq!(fixture.alice.store.accept_initial(SECOND_CONVERSATION, SECOND_BOOTSTRAP,
        second_initial.group_id, REVISION, &fixture.bob.member, &fixture.members,
        &second_initial.recipients, alice_package.reference, &second_initial.wire),
        Ok(JoinOutcome::Applied));

    let replacement = Device::new(fixture._directory.path(), "bob-reset", BOB,
        0x94, "bob-phone-02", 8);
    let packages = replacement.store.generate_packages(2, now + 3600, now).unwrap();
    let mut target = fixture.members.clone();
    target[1].directory_revision = 8;
    target.push(replacement.member.clone());
    let first = MembershipIntent { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: fixture.group, from_epoch: 1, from_revision: REVISION,
        to_revision: REVISION, to_roster: target.clone() };
    assert_eq!(fixture.alice.store.reserve_membership(&first), Ok(first.clone()));
    let claimed_first = ClaimedPackage {
        target: PackageTarget { member: replacement.member.clone(),
            package_ref: packages[0].reference }, wire: packages[0].wire.clone(),
    };
    let prepared_first = fixture.alice.store.prepare_membership(CONVERSATION,
        &[claimed_first.clone()]).unwrap();
    assert_eq!(prepared_first.from_roster, fixture.members);
    assert_eq!(prepared_first.recipients.len(), 1);
    assert!(prepared_first.welcome_wire.is_some(),
        "OpenMLS must include the explicit Add, not filter it out with the proposal policy");
    assert_eq!(fixture.alice.store.prepare_membership(CONVERSATION, &[claimed_first]),
        Ok(prepared_first.clone()), "recovery may load only the same protected wire");
    assert_eq!(fixture.alice.store.local_comparison_snapshot(CONVERSATION),
        Err(IdentityCheckError::Conflict), "an unactivated Commit must hide the send lock");
    let first_row = MembershipDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: fixture.group, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
        from_revision: REVISION, to_revision: REVISION, from_roster: &fixture.members,
        to_roster: &target, commit_wire: &prepared_first.commit_wire,
        wire_version: 1, delivery_order: 15 };
    assert_eq!(fixture.bob.store.accept_membership_commit(&first_row), Ok(MembershipOutcome::Applied));
    assert_eq!(fixture.alice.store.accept_membership_commit(&first_row), Ok(MembershipOutcome::Applied));
    fixture.alice.store.mark_membership_acknowledged(CONVERSATION, ADD).unwrap();
    fixture.alice.store.mark_membership_activated(CONVERSATION, ADD).unwrap();
    let first_welcome = EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: fixture.group, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
        from_revision: REVISION, to_revision: REVISION, from_roster: &fixture.members,
        to_roster: &target, own_package_ref: packages[0].reference,
        welcome_wire: prepared_first.welcome_wire.as_ref().unwrap(), wire_version: 1,
        delivery_order: 15 };
    assert_eq!(replacement.store.accept_epoch_welcome(&first_welcome), Ok(JoinOutcome::Applied));

    // The second signed tree is still at the old epoch, but is not corrupt or allowed to send.
    assert!(fixture.alice.store.has_initial_group(SECOND_CONVERSATION).unwrap());
    assert_eq!(fixture.alice.store.local_comparison_snapshot(SECOND_CONVERSATION),
        Err(IdentityCheckError::UntrustedRoster));
    let client = [0xc0; 16];
    assert_eq!(fixture.alice.store.prepare_application_for_roster(SECOND_CONVERSATION,
        client, &bound_content(SECOND_CONVERSATION, client, "old pin cannot send"),
        second_initial.group_id, 1, REVISION, &fixture.members),
        Err(ApplicationError::UntrustedRoster));
    assert_eq!(fixture.alice.store.prepare_rotation(SECOND_CONVERSATION, [0xc1; 16],
        second_initial.group_id, 1, REVISION), Err(EpochError::UntrustedRoster));

    // The same current signer can finish this distinct transition without resetting its
    // account-wide pins back to the old revision, or claiming another package on retry.
    let second = MembershipIntent { conversation_id: SECOND_CONVERSATION,
        commit_id: SECOND_ADD, group_id: second_initial.group_id, from_epoch: 1,
        from_revision: REVISION, to_revision: REVISION, to_roster: target.clone() };
    assert_eq!(fixture.alice.store.reserve_membership(&second), Ok(second.clone()));
    let claimed_second = ClaimedPackage {
        target: PackageTarget { member: replacement.member.clone(),
            package_ref: packages[1].reference }, wire: packages[1].wire.clone(),
    };
    let prepared_second = fixture.alice.store.prepare_membership(SECOND_CONVERSATION,
        &[claimed_second]).unwrap();
    assert_ne!(prepared_first.commit_wire, prepared_second.commit_wire);
    assert_eq!(prepared_second.recipients.len(), 1);
    assert!(prepared_second.welcome_wire.is_some());
    let second_row = MembershipDelivery { conversation_id: SECOND_CONVERSATION,
        commit_id: SECOND_ADD, group_id: second_initial.group_id, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
        from_revision: REVISION, to_revision: REVISION, from_roster: &fixture.members,
        to_roster: &target, commit_wire: &prepared_second.commit_wire, wire_version: 1,
        delivery_order: 16 };
    assert_eq!(fixture.bob.store.accept_membership_commit(&second_row), Ok(MembershipOutcome::Applied));
    assert_eq!(fixture.alice.store.accept_membership_commit(&second_row), Ok(MembershipOutcome::Applied));
    fixture.alice.store.mark_membership_acknowledged(SECOND_CONVERSATION, SECOND_ADD).unwrap();
    fixture.alice.store.mark_membership_activated(SECOND_CONVERSATION, SECOND_ADD).unwrap();
    let second_welcome = EpochWelcomeDelivery { conversation_id: SECOND_CONVERSATION,
        commit_id: SECOND_ADD, group_id: second_initial.group_id, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
        from_revision: REVISION, to_revision: REVISION, from_roster: &fixture.members,
        to_roster: &target, own_package_ref: packages[1].reference,
        welcome_wire: prepared_second.welcome_wire.as_ref().unwrap(), wire_version: 1,
        delivery_order: 16 };
    assert_eq!(replacement.store.accept_epoch_welcome(&second_welcome), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.alice.store.local_comparison_snapshot(SECOND_CONVERSATION).unwrap().roster,
        target);
    assert_eq!(replacement.store.local_comparison_snapshot(SECOND_CONVERSATION).unwrap().epoch, 2);
    assert_eq!(replacement.store.epoch_snapshot(SECOND_CONVERSATION,
        second_initial.group_id, 1).err(), Some(ApplicationError::StaleEpoch));

    // Native-only two-way MLS ciphertext proof for BOTH chats. This synthetic ordered feed
    // does not replace the product's live relay, Android/iOS bridges or activation checks.
    for (conversation, group, order, id) in [
        (CONVERSATION, fixture.group, 16_i64, 0xd0_u8),
        (SECOND_CONVERSATION, second_initial.group_id, 17_i64, 0xd2_u8),
    ] {
        let client = [id; 16];
        let content = bound_content(conversation, client, "new installation sends");
        let prepared = replacement.store.prepare_application(conversation, client,
            &content, group, 2, REVISION).unwrap();
        let message = ordered_message(&prepared, &replacement.member, [id + 0x10; 16], order);
        replacement.store.acknowledge_application_ordered(client, message.message_id,
            message.created_at_us, order, false).unwrap();
        assert_eq!(fixture.alice.store.stage_application(&message).unwrap().content, content);
        fixture.alice.store.complete_application(&message).unwrap();
        replacement.store.stage_application(&message).unwrap();
        replacement.store.complete_application(&message).unwrap();

        let reply_client = [id + 1; 16];
        let reply = bound_content(conversation, reply_client, "retained signer replies");
        let prepared_reply = fixture.alice.store.prepare_application(conversation,
            reply_client, &reply, group, 2, REVISION).unwrap();
        let response = ordered_message(&prepared_reply, &fixture.alice.member,
            [id + 0x11; 16], order + 1);
        fixture.alice.store.acknowledge_application_ordered(reply_client,
            response.message_id, response.created_at_us, order + 1, false).unwrap();
        assert_eq!(replacement.store.stage_application(&response).unwrap().content, reply);
        replacement.store.complete_application(&response).unwrap();
        fixture.alice.store.stage_application(&response).unwrap();
        fixture.alice.store.complete_application(&response).unwrap();
    }
}

#[test]
fn another_chats_different_successor_pin_rejects_commit_without_losing_its_reservation() {
    let fixture = two_person_group();
    let replacement = Device::new(fixture._directory.path(), "bob-other-reset", BOB,
        0x95, "bob-phone-03", 8);
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let package = replacement.store.generate_packages(1, now + 3600, now).unwrap().remove(0);
    let mut target = fixture.members.clone();
    target[1].directory_revision = 8;
    target.push(replacement.member.clone());
    let intent = MembershipIntent { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: fixture.group, from_epoch: 1, from_revision: REVISION,
        to_revision: REVISION, to_roster: target.clone() };
    fixture.alice.store.reserve_membership(&intent).unwrap();
    let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[ClaimedPackage {
        target: PackageTarget { member: replacement.member.clone(), package_ref: package.reference },
        wire: package.wire.clone(),
    }]).unwrap();
    let row = MembershipDelivery { conversation_id: CONVERSATION, commit_id: ADD,
        group_id: fixture.group, sender_id: ALICE,
        sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
        from_revision: REVISION, to_revision: REVISION, from_roster: &fixture.members,
        to_roster: &target, commit_wire: &prepared.commit_wire, wire_version: 1,
        delivery_order: 15 };
    // Simulate another conversation having pinned a *different* device at revision 8.
    // This fixture-only write never reaches a user database or changes the saved Commit.
    fixture.alice.store.connection().execute(
        "update observed_directory_revision set revision=8 where user_id=?1",
        rusqlite::params![BOB.as_slice()],
    ).unwrap();
    fixture.alice.store.connection().execute(
        "insert into observed_device_identity(user_id,device_id,signature_key,assurance)
         values(?1,?2,?3,0)",
        rusqlite::params![BOB.as_slice(), &replacement.member.device_id, [0xdd; 32].as_slice()],
    ).unwrap();
    assert!(fixture.alice.store.has_initial_group(CONVERSATION).unwrap(),
        "a valid signed predecessor remains readable");
    assert_eq!(fixture.alice.store.accept_membership_commit(&row),
        Err(MembershipError::UntrustedRoster),
        "signed Commit alone must not replace a different global successor signer");
    assert_eq!(fixture.alice.store.application_cursor(CONVERSATION), Ok(None));
    assert_eq!(fixture.alice.store.pending_memberships(), Ok(vec![intent]));
    assert_eq!(fixture.alice.store.load_prepared_membership(CONVERSATION), Ok(Some(prepared)),
        "a rejected pin transition must keep its exact protected attempt");
}
