use super::*;
use crate::{application::ApplicationError, epoch_join::{EpochJoinError, EpochWelcomeDelivery},
    membership::{MembershipDelivery, MembershipIntent, MembershipOutcome},
    rejoin::ExitBoundary};
use openmls::prelude::tls_codec::Deserialize as _;
use std::time::{SystemTime, UNIX_EPOCH};

mod ffi_tests {
    include!("rejoin_ffi_tests.rs");
}

const EXIT_COMMIT: [u8; 16] = [0xe1; 16];
const REJOIN_COMMIT: [u8; 16] = [0xe2; 16];
const OLD_MESSAGE: [u8; 16] = [0xe3; 16];

struct RejoinFixture {
    fixture: TwoPersonGroup,
    recipient_package: crate::PendingPackage,
    welcome_wire: Vec<u8>,
    retained: Vec<Member>,
}

impl RejoinFixture {
    fn new() -> Self {
        let fixture = two_person_group();
        let old_content = bound_content(CONVERSATION, OLD_MESSAGE, "protected pre-exit message");
        fixture.bob.store.prepare_application(CONVERSATION, OLD_MESSAGE, &old_content,
            fixture.group, 1, REVISION).unwrap();
        fixture.bob.store.acknowledge_application(OLD_MESSAGE, [0xe4; 16],
            1_700_000_000_000_011, false).unwrap();
        let retained = vec![fixture.alice.member.clone()];
        let removal = MembershipIntent { conversation_id: CONVERSATION, commit_id: EXIT_COMMIT,
            group_id: fixture.group, from_epoch: 1, from_revision: REVISION,
            to_revision: REVISION + 1, to_roster: retained.clone() };
        fixture.alice.store.reserve_membership(&removal).unwrap();
        let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
        let removed = MembershipDelivery { conversation_id: CONVERSATION, commit_id: EXIT_COMMIT,
            group_id: fixture.group, sender_id: ALICE,
            sender_device_id: &fixture.alice.member.device_id, from_epoch: 1, to_epoch: 2,
            from_revision: REVISION, to_revision: REVISION + 1,
            from_roster: &fixture.members, to_roster: &retained,
            commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 15 };
        assert_eq!(fixture.alice.store.accept_membership_commit(&removed),
            Ok(MembershipOutcome::Applied));
        fixture.alice.store.mark_membership_activated(CONVERSATION, EXIT_COMMIT).unwrap();
        // This installation was immediately revoked SERVER-SIDE. It cannot fetch or process
        // the Remove Commit; its native group remains at the earlier epoch in SQLCipher.
        assert_eq!(fixture.bob.store.current_epoch_snapshot(CONVERSATION, fixture.group)
            .unwrap().epoch, 1);
        let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
        let recipient_package = fixture.bob.store.generate_packages(1, now + 3600, now)
            .unwrap().remove(0);
        let intent = MembershipIntent { conversation_id: CONVERSATION, commit_id: REJOIN_COMMIT,
            group_id: fixture.group, from_epoch: 2, from_revision: REVISION + 1,
            to_revision: REVISION + 2, to_roster: fixture.members.clone() };
        fixture.alice.store.reserve_membership(&intent).unwrap();
        let claimed = ClaimedPackage { target: PackageTarget {
            member: fixture.bob.member.clone(), package_ref: recipient_package.reference,
        }, wire: recipient_package.wire.clone() };
        let prepared = fixture.alice.store.prepare_membership(CONVERSATION, &[claimed]).unwrap();
        let welcome_wire = prepared.welcome_wire.clone().unwrap();
        let added = MembershipDelivery { conversation_id: CONVERSATION, commit_id: REJOIN_COMMIT,
            group_id: fixture.group, sender_id: ALICE,
            sender_device_id: &fixture.alice.member.device_id, from_epoch: 2, to_epoch: 3,
            from_revision: REVISION + 1, to_revision: REVISION + 2,
            from_roster: &retained, to_roster: &fixture.members,
            commit_wire: &prepared.commit_wire, wire_version: 1, delivery_order: 16 };
        assert_eq!(fixture.alice.store.accept_membership_commit(&added),
            Ok(MembershipOutcome::Applied));
        fixture.alice.store.mark_membership_activated(CONVERSATION, REJOIN_COMMIT).unwrap();
        Self { fixture, recipient_package, welcome_wire, retained }
    }

    fn row(&self) -> EpochWelcomeDelivery<'_> {
        EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: REJOIN_COMMIT,
            group_id: self.fixture.group, sender_id: ALICE,
            sender_device_id: &self.fixture.alice.member.device_id,
            from_epoch: 2, to_epoch: 3, from_revision: REVISION + 1,
            to_revision: REVISION + 2, from_roster: &self.retained,
            to_roster: &self.fixture.members, own_package_ref: self.recipient_package.reference,
            welcome_wire: &self.welcome_wire, wire_version: 1, delivery_order: 16 }
    }
}

#[test]
fn upgrading_an_existing_v13_vault_keeps_its_native_group_and_protected_history() {
    let joined = RejoinFixture::new();
    joined.fixture.bob.store.connection().execute_batch(
        "drop table mls_rejoin_welcome_inbox;
         drop table mls_archived_openmls_group_data;
         drop table mls_archived_openmls_epoch_keys;
         drop table mls_archived_openmls_leaf_nodes;
         drop table mls_archived_openmls_proposals;
         pragma user_version=13;"
    ).unwrap();
    let upgraded = joined.fixture.bob.reopen();
    assert_eq!(upgraded.current_epoch_snapshot(CONVERSATION, joined.fixture.group)
        .unwrap().epoch, 1);
    assert_eq!(upgraded.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
    assert_eq!(upgraded.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 1, from_revision: REVISION })),
        Ok(JoinOutcome::Applied));
    assert_eq!(joined.fixture.bob.reopen().application_history(CONVERSATION, None, 10)
        .unwrap().len(), 1);
}

#[test]
fn same_installation_rejoins_without_erasing_old_protected_history_or_importing_gap_keys() {
    let joined = RejoinFixture::new();
    // A ciphertext prepared while this account was already gone cannot be replayed after
    // the real new Welcome, even if an old offline outbox still holds it.
    let old_pending = [0xe5; 16];
    let pending_content = bound_content(CONVERSATION, old_pending, "abandoned old wire");
    joined.fixture.bob.store.prepare_application(CONVERSATION, old_pending, &pending_content,
        joined.fixture.group, 1, REVISION).unwrap();
    assert_eq!(joined.fixture.bob.store.pending_applications().unwrap().len(), 1);
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome(&joined.row()),
        Err(EpochJoinError::Conflict), "a relay Welcome alone cannot overwrite an old group");
    let old = joined.fixture.bob.store.current_epoch_snapshot(CONVERSATION,
        joined.fixture.group).unwrap();
    assert_eq!((old.epoch, old.revision), (1, REVISION));
    assert_eq!(joined.fixture.bob.store.application_history(CONVERSATION, None, 10)
        .unwrap().len(), 1);
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 0, from_revision: REVISION })),
        Err(EpochJoinError::Conflict));
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 2, from_revision: REVISION })),
        Err(EpochJoinError::Conflict));
    let proof = ExitBoundary { from_epoch: 1, from_revision: REVISION };
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(proof)), Ok(JoinOutcome::Applied));
    let reopened = joined.fixture.bob.reopen();
    assert_eq!(reopened.current_epoch_snapshot(CONVERSATION, joined.fixture.group)
        .unwrap().epoch, 3);
    assert_eq!(reopened.epoch_snapshot(CONVERSATION, joined.fixture.group, 1)
        .unwrap().members, joined.fixture.members);
    assert_eq!(reopened.epoch_snapshot(CONVERSATION, joined.fixture.group, 2).err(),
        Some(ApplicationError::StaleEpoch), "excluded epoch must never become decryptable");
    assert_eq!(reopened.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
    assert!(reopened.pending_applications().unwrap().is_empty(),
        "old-epoch offline sends are not retried under the new membership");
    assert!(matches!(reopened.load_application(old_pending), Err(ApplicationError::StaleEpoch)));
    let archived: i64 = reopened.connection().query_row(
        "select count(*) from mls_archived_openmls_group_data
         where conversation_id=?1 and prior_epoch=1",
        rusqlite::params![CONVERSATION.as_slice()], |r| r.get(0),
    ).unwrap();
    assert!(archived > 0, "the old signed tree stays encrypted in the owner's SQLCipher file");
    assert_eq!(reopened.unacked_epoch_welcomes(), Ok(vec![(CONVERSATION, REJOIN_COMMIT)]));
    assert_eq!(reopened.accept_epoch_welcome_with_exit(&joined.row(), None),
        Ok(JoinOutcome::AlreadyStored), "exact retry does not require a second exit or KeyPackage");
    reopened.mark_epoch_welcome_acknowledged(CONVERSATION, REJOIN_COMMIT).unwrap();
    assert_eq!(joined.fixture.bob.reopen().unacked_epoch_welcomes(), Ok(Vec::new()));
    let next_client = [0xe7; 16];
    let next_content = bound_content(CONVERSATION, next_client, "new protected epoch");
    let outgoing = reopened.prepare_application(CONVERSATION, next_client, &next_content,
        joined.fixture.group, 3, REVISION + 2).unwrap();
    let mut author = MlsGroup::load(joined.fixture.alice.store.storage(),
        &GroupId::from_slice(&joined.fixture.group)).unwrap().unwrap();
    let input = MlsMessageIn::tls_deserialize_exact(&outgoing.wire).unwrap()
        .try_into_protocol_message().unwrap();
    let processed = author.process_message(&joined.fixture.alice.store, input).unwrap();
    assert_eq!(processed.credential().serialized_content(),
        joined.fixture.bob.member.credential().as_slice());
}

#[test]
fn abandoned_pre_exit_membership_intent_cannot_block_or_mutate_the_rejoined_segment() {
    let joined = RejoinFixture::new();
    let stale = MembershipIntent { conversation_id: CONVERSATION,
        commit_id: [0xe8; 16], group_id: joined.fixture.group, from_epoch: 1,
        from_revision: REVISION, to_revision: REVISION + 1,
        to_roster: vec![joined.fixture.bob.member.clone()] };
    joined.fixture.bob.store.reserve_membership(&stale).unwrap();
    assert_eq!(joined.fixture.bob.store.pending_memberships().unwrap(), vec![stale]);
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 1, from_revision: REVISION })), Ok(JoinOutcome::Applied));
    let reopened = joined.fixture.bob.reopen();
    assert!(reopened.pending_memberships().unwrap().is_empty());
    let next_client = [0xe9; 16];
    reopened.prepare_application(CONVERSATION, next_client,
        &bound_content(CONVERSATION, next_client, "new epoch after old intent"),
        joined.fixture.group, 3, REVISION + 2).unwrap();
}

#[test]
fn old_pending_rotation_is_archived_instead_of_replayed_after_rejoin() {
    let joined = RejoinFixture::new();
    joined.fixture.bob.store.prepare_rotation(CONVERSATION, [0xea; 16],
        joined.fixture.group, 1, REVISION).unwrap();
    assert_eq!(joined.fixture.bob.store.pending_rotations().unwrap().len(), 1);
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 1, from_revision: REVISION })), Ok(JoinOutcome::Applied));
    let reopened = joined.fixture.bob.reopen();
    assert!(reopened.pending_rotations().unwrap().is_empty());
    let next_client = [0xeb; 16];
    reopened.prepare_application(CONVERSATION, next_client,
        &bound_content(CONVERSATION, next_client, "new epoch after old rotation"),
        joined.fixture.group, 3, REVISION + 2).unwrap();
}

#[test]
fn repeated_real_reinvitations_archive_each_prior_tree_and_never_fill_either_gap() {
    let joined = RejoinFixture::new();
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(),
        Some(ExitBoundary { from_epoch: 1, from_revision: REVISION })), Ok(JoinOutcome::Applied));
    let later_exit = [0xec; 16];
    let later_add = [0xed; 16];
    let removal = MembershipIntent { conversation_id: CONVERSATION, commit_id: later_exit,
        group_id: joined.fixture.group, from_epoch: 3, from_revision: REVISION + 2,
        to_revision: REVISION + 3, to_roster: joined.retained.clone() };
    joined.fixture.alice.store.reserve_membership(&removal).unwrap();
    let prepared = joined.fixture.alice.store.prepare_membership(CONVERSATION, &[]).unwrap();
    let removed = MembershipDelivery { conversation_id: CONVERSATION, commit_id: later_exit,
        group_id: joined.fixture.group, sender_id: ALICE,
        sender_device_id: &joined.fixture.alice.member.device_id,
        from_epoch: 3, to_epoch: 4, from_revision: REVISION + 2,
        to_revision: REVISION + 3, from_roster: &joined.fixture.members,
        to_roster: &joined.retained, commit_wire: &prepared.commit_wire,
        wire_version: 1, delivery_order: 17 };
    assert_eq!(joined.fixture.alice.store.accept_membership_commit(&removed),
        Ok(MembershipOutcome::Applied));
    joined.fixture.alice.store.mark_membership_activated(CONVERSATION, later_exit).unwrap();
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    let package = joined.fixture.bob.store.generate_packages(1, now + 3600, now)
        .unwrap().remove(0);
    let addition = MembershipIntent { conversation_id: CONVERSATION, commit_id: later_add,
        group_id: joined.fixture.group, from_epoch: 4, from_revision: REVISION + 3,
        to_revision: REVISION + 4, to_roster: joined.fixture.members.clone() };
    joined.fixture.alice.store.reserve_membership(&addition).unwrap();
    let claimed = ClaimedPackage { target: PackageTarget {
        member: joined.fixture.bob.member.clone(), package_ref: package.reference,
    }, wire: package.wire.clone() };
    let prepared = joined.fixture.alice.store.prepare_membership(CONVERSATION, &[claimed]).unwrap();
    let added = MembershipDelivery { conversation_id: CONVERSATION, commit_id: later_add,
        group_id: joined.fixture.group, sender_id: ALICE,
        sender_device_id: &joined.fixture.alice.member.device_id,
        from_epoch: 4, to_epoch: 5, from_revision: REVISION + 3,
        to_revision: REVISION + 4, from_roster: &joined.retained,
        to_roster: &joined.fixture.members, commit_wire: &prepared.commit_wire,
        wire_version: 1, delivery_order: 18 };
    assert_eq!(joined.fixture.alice.store.accept_membership_commit(&added),
        Ok(MembershipOutcome::Applied));
    let row = EpochWelcomeDelivery { conversation_id: CONVERSATION, commit_id: later_add,
        group_id: joined.fixture.group, sender_id: ALICE,
        sender_device_id: &joined.fixture.alice.member.device_id,
        from_epoch: 4, to_epoch: 5, from_revision: REVISION + 3,
        to_revision: REVISION + 4, from_roster: &joined.retained,
        to_roster: &joined.fixture.members, own_package_ref: package.reference,
        welcome_wire: prepared.welcome_wire.as_ref().unwrap(),
        wire_version: 1, delivery_order: 18 };
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&row,
        Some(ExitBoundary { from_epoch: 3, from_revision: REVISION + 2 })),
        Ok(JoinOutcome::Applied));
    let reopened = joined.fixture.bob.reopen();
    assert_eq!(reopened.current_epoch_snapshot(CONVERSATION, joined.fixture.group)
        .unwrap().epoch, 5);
    for old_epoch in [1, 3] {
        assert_eq!(reopened.epoch_snapshot(CONVERSATION, joined.fixture.group, old_epoch)
            .unwrap().epoch, old_epoch);
    }
    for inaccessible in [2, 4] {
        assert_eq!(reopened.epoch_snapshot(CONVERSATION, joined.fixture.group, inaccessible)
            .err(), Some(ApplicationError::StaleEpoch));
    }
    let archives: i64 = reopened.connection().query_row(
        "select count(distinct prior_epoch) from mls_archived_openmls_group_data
         where conversation_id=?1", rusqlite::params![CONVERSATION.as_slice()],
        |r| r.get(0),
    ).unwrap();
    assert_eq!(archives, 2);
    assert_eq!(reopened.application_history(CONVERSATION, None, 10).unwrap().len(), 1);
}

#[test]
fn invalid_or_interrupted_rejoin_restores_original_mls_state_and_package() {
    let joined = RejoinFixture::new();
    let proof = ExitBoundary { from_epoch: 1, from_revision: REVISION };
    let mut invalid = joined.welcome_wire.clone();
    *invalid.last_mut().unwrap() ^= 1;
    let mut forged = joined.row();
    forged.welcome_wire = &invalid;
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&forged, Some(proof)),
        Err(EpochJoinError::WrongWelcome));
    let old = joined.fixture.bob.reopen();
    assert_eq!(old.current_epoch_snapshot(CONVERSATION, joined.fixture.group)
        .unwrap().epoch, 1);
    assert!(old.unacked_epoch_welcomes().unwrap().is_empty());
    joined.fixture.bob.store.connection().execute_batch(
        "create trigger fail_rejoin before insert on mls_rejoin_welcome_inbox
         begin select raise(abort, 'simulated crash after archive and MLS join'); end;"
    ).unwrap();
    assert_eq!(joined.fixture.bob.store.accept_epoch_welcome_with_exit(&joined.row(), Some(proof)),
        Err(EpochJoinError::Storage));
    assert_eq!(joined.fixture.bob.reopen().current_epoch_snapshot(CONVERSATION,
        joined.fixture.group).unwrap().epoch, 1);
    let archived: i64 = joined.fixture.bob.store.connection().query_row(
        "select count(*) from mls_archived_openmls_group_data where conversation_id=?1",
        rusqlite::params![CONVERSATION.as_slice()], |r| r.get(0),
    ).unwrap();
    assert_eq!(archived, 0, "an interrupted join cannot delete the historical native group");
    joined.fixture.bob.store.connection().execute_batch("drop trigger fail_rejoin").unwrap();
    assert_eq!(joined.fixture.bob.reopen().accept_epoch_welcome_with_exit(&joined.row(), Some(proof)),
        Ok(JoinOutcome::Applied), "the KeyPackage is still usable after rollback");
}
