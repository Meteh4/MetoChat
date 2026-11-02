use super::*;
use crate::verification::IdentityCheckError;

#[test]
fn codes_bind_each_real_signer_and_check_each_installation_separately() {
    let fixture = Fixture::new();
    let alice_code = fixture.alice.store.own_device_code().unwrap().comparison_code;
    let bob_code = fixture.bob.store.own_device_code().unwrap().comparison_code;
    let tablet_code = fixture.tablet.store.own_device_code().unwrap().comparison_code;
    assert_eq!(alice_code.len(), 47);
    assert!(alice_code.split(' ').all(|group| group.len() == 5 &&
        group.bytes().all(|byte| byte.is_ascii_digit())));
    assert_ne!(alice_code, bob_code);
    assert_ne!(bob_code, tablet_code);
    assert_eq!(fixture.alice.store.group_device_codes(CONVERSATION),
        Err(IdentityCheckError::MissingGroup));
    assert_eq!(fixture.alice.store.local_comparison_snapshot(CONVERSATION),
        Err(IdentityCheckError::MissingGroup));
    let welcome = fixture.prepare().unwrap();
    assert_eq!(fixture.accept(&fixture.bob, &welcome), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.accept(&fixture.tablet, &welcome), Ok(JoinOutcome::Applied));

    let snapshot = fixture.alice.store.local_comparison_snapshot(CONVERSATION).unwrap();
    assert_eq!(snapshot.epoch, 1);
    assert_eq!(snapshot.membership_revision, REVISION);
    assert_eq!(snapshot.roster, fixture.members);
    assert_eq!(snapshot.checked, vec![false; 3]);
    let roster = fixture.alice.store.group_device_codes(CONVERSATION).unwrap();
    assert_eq!(roster.len(), 3);
    assert!(roster.iter().all(|row| !row.independently_checked));
    assert_eq!(roster.iter().filter(|row| row.is_current_installation).count(), 1);
    assert_eq!(roster.iter().find(|row| row.device_id == fixture.bob.member.device_id)
        .unwrap().comparison_code, bob_code);
    assert_eq!(roster.iter().find(|row| row.device_id == fixture.tablet.member.device_id)
        .unwrap().comparison_code, tablet_code);
    let checked = fixture.alice.store.compare_group_device_code(
        CONVERSATION, BOB, &fixture.bob.member.device_id, &bob_code,
    );
    assert_eq!(checked, Ok(true));
    let after = fixture.alice.reopen().group_device_codes(CONVERSATION).unwrap();
    assert!(after.iter().find(|row| row.device_id == fixture.bob.member.device_id)
        .unwrap().independently_checked);
    let snapshot = fixture.alice.reopen().local_comparison_snapshot(CONVERSATION).unwrap();
    assert_eq!(snapshot.checked.iter().filter(|checked| **checked).count(), 1);
    assert!(snapshot.roster.iter().zip(&snapshot.checked).any(|(member, checked)|
        member.device_id == fixture.bob.member.device_id && *checked));
    assert!(!after.iter().find(|row| row.device_id == fixture.tablet.member.device_id)
        .unwrap().independently_checked, "one compared phone cannot approve its sibling");
    assert_eq!(fixture.alice.store.compare_group_device_code(
        CONVERSATION, BOB, &fixture.tablet.member.device_id, &bob_code,
    ), Ok(false), "the other installation's code is not transferable");
    assert_eq!(fixture.alice.store.compare_group_device_code(
        CONVERSATION, BOB, &fixture.tablet.member.device_id, &tablet_code,
    ), Ok(true));
    assert_eq!(fixture.alice.store.group_device_codes(CONVERSATION).unwrap()
        .iter().filter(|row| row.independently_checked).count(), 2);
    assert_eq!(fixture.alice.store.compare_group_device_code(
        CONVERSATION, ALICE, &fixture.alice.member.device_id, &alice_code,
    ), Err(IdentityCheckError::InvalidInput), "the current device cannot self-certify");
}

#[test]
fn wrong_code_revokes_an_earlier_receipt_and_revoke_does_not_change_the_signed_pin() {
    let fixture = Fixture::new();
    fixture.prepare().unwrap();
    let bob_code = fixture.bob.store.own_device_code().unwrap().comparison_code;
    let bob_id = &fixture.bob.member.device_id;
    assert_eq!(fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, bob_id, &bob_code), Ok(true));
    assert_eq!(fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, bob_id,
        "00000 00000 00000 00000 00000 00000 00000 00000"), Ok(false));
    assert!(!fixture.alice.reopen().group_device_codes(CONVERSATION).unwrap()
        .iter().find(|row| &row.device_id == bob_id).unwrap().independently_checked);
    assert_eq!(fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, bob_id, &bob_code), Ok(true));
    fixture.alice.store.revoke_group_device_code(CONVERSATION, BOB, bob_id).unwrap();
    assert!(!fixture.alice.reopen().group_device_codes(CONVERSATION).unwrap()
        .iter().find(|row| &row.device_id == bob_id).unwrap().independently_checked);
    assert!(fixture.alice.store.check_roster(&fixture.members).is_ok());
    assert_eq!(fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, bob_id, "not digits"),
        Err(IdentityCheckError::InvalidInput));
}

#[test]
fn code_from_an_old_signed_tree_cannot_approve_a_different_observed_signer() {
    let fixture = Fixture::new();
    fixture.prepare().unwrap();
    let bob_id = &fixture.bob.member.device_id;
    let old_tree_code = fixture.bob.store.own_device_code().unwrap().comparison_code;
    // Model an account-wide signer replacement that has not yet joined THIS MLS tree.
    // The two device IDs match, but the signed tree key and directory key differ.
    fixture.alice.store.connection().execute(
        "update observed_device_identity set signature_key=?1
         where user_id=?2 and device_id=?3 and assurance=0",
        rusqlite::params![[0x97; 32].as_slice(), BOB.as_slice(), bob_id],
    ).unwrap();
    assert_eq!(fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, bob_id,
        &old_tree_code), Err(IdentityCheckError::UntrustedRoster));
    let saved: i64 = fixture.alice.store.connection().query_row(
        "select count(*) from mls_device_verification where user_id=?1 and device_id=?2",
        rusqlite::params![BOB.as_slice(), bob_id], |row| row.get(0),
    ).unwrap();
    assert_eq!(saved, 0, "a future group with the new signer must not inherit this approval");
    assert!(!fixture.alice.reopen().group_device_codes(CONVERSATION).unwrap()
        .iter().find(|row| &row.device_id == bob_id).unwrap().independently_checked);
}

#[test]
fn checked_record_cannot_authorize_a_changed_signer_or_an_unjoined_conversation() {
    let fixture = Fixture::new();
    fixture.prepare().unwrap();
    let bob_code = fixture.bob.store.own_device_code().unwrap().comparison_code;
    fixture.alice.store.compare_group_device_code(CONVERSATION, BOB, &fixture.bob.member.device_id,
        &bob_code).unwrap();
    let wrong_device = [crate::ObservedDevice {
        device_id: fixture.bob.member.device_id.clone(), signature_key: [0x97; 32],
    }, crate::ObservedDevice {
        device_id: fixture.tablet.member.device_id.clone(),
        signature_key: fixture.tablet.member.signature_key,
    }];
    assert_eq!(fixture.alice.store.observe_directory(BOB, 8, &wrong_device),
        Ok(crate::DirectoryObservation::Changed));
    fixture.alice.store.connection().execute(
        "update mls_device_verification set signature_key=?1 where user_id=?2 and device_id=?3",
        rusqlite::params![[0x97; 32].as_slice(), BOB.as_slice(), &fixture.bob.member.device_id],
    ).unwrap();
    assert!(!fixture.alice.store.group_device_codes(CONVERSATION).unwrap()
        .iter().find(|row| row.device_id == fixture.bob.member.device_id)
        .unwrap().independently_checked, "the receipt is for an exact signer, not an account alias");
    assert_eq!(fixture.alice.store.compare_group_device_code(
        CONVERSATION, BOB, &fixture.bob.member.device_id, &bob_code,
    ), Err(IdentityCheckError::Conflict), "a different checked key requires explicit revocation");
    assert_eq!(fixture.bob.store.group_device_codes(CONVERSATION), Err(IdentityCheckError::MissingGroup));
    assert!(matches!(fixture.alice.store.group_device_codes([0; 16]),
        Err(IdentityCheckError::InvalidInput)));
}

#[test]
fn version_two_abi_exposes_only_owner_bound_codes_and_exact_local_comparisons() {
    use crate::{ffi::MlsPublicBuffer, session_ffi::{metochat_mls_v2_execute,
        metochat_mls_v2_free_private_buffer}};
    use serde_json::{json, Value};
    use std::ptr;

    fn request(store: &MlsDeviceStore, owner: [u8; 16], mut command: Value) -> (i32, Value) {
        command.as_object_mut().unwrap().insert("owner_id".into(), json!(crate::format_uuid(owner)));
        let bytes = serde_json::to_vec(&command).unwrap();
        let mut result = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
        let status = unsafe { metochat_mls_v2_execute(store, bytes.as_ptr(), bytes.len(), &mut result) };
        if status != 0 {
            assert!(result.data.is_null());
            return (status, Value::Null);
        }
        let response: Value = serde_json::from_slice(unsafe {
            std::slice::from_raw_parts(result.data, result.length)
        }).unwrap();
        assert_eq!(unsafe { metochat_mls_v2_free_private_buffer(result.data, result.length) }, 0);
        (status, response)
    }

    let fixture = Fixture::new();
    fixture.prepare().unwrap();
    let chat = crate::format_uuid(CONVERSATION);
    let user = crate::format_uuid(BOB);
    let (_, own) = request(&fixture.alice.store, ALICE, json!({"operation":"own_device_code"}));
    assert_eq!(own["is_current_installation"], json!(true));
    assert_eq!(own["independently_checked"], json!(false));
    assert_eq!(request(&fixture.alice.store, BOB, json!({"operation":"group_device_codes",
        "conversation_id":&chat})).0, 4, "another account cannot query this native handle");
    let (_, group) = request(&fixture.alice.store, ALICE, json!({"operation":"group_device_codes",
        "conversation_id":&chat}));
    assert_eq!(group.as_array().unwrap().len(), 3);
    assert!(group.as_array().unwrap().iter().all(|device| device["independently_checked"] == false));
    let (_, snapshot) = request(&fixture.alice.store, ALICE, json!({
        "operation":"local_comparison_snapshot", "conversation_id":&chat,
    }));
    assert_eq!(snapshot["epoch"], json!(1));
    assert_eq!(snapshot["membership_revision"], json!(REVISION));
    assert_eq!(snapshot["own_device_id"], json!(&fixture.alice.member.device_id));
    assert_eq!(snapshot["checked"], json!([false,false,false]));
    assert_eq!(snapshot["roster"].as_array().unwrap().len(), 3);
    assert!(snapshot["roster"].as_array().unwrap().iter().all(|member|
        member["signature_key"].as_str().is_some_and(|key| !key.is_empty())));
    let (_, actual) = request(&fixture.bob.store, BOB, json!({"operation":"own_device_code"}));
    let (_, matched) = request(&fixture.alice.store, ALICE, json!({
        "operation":"compare_group_device_code", "conversation_id":&chat,
        "user_id":&user, "device_id":&fixture.bob.member.device_id,
        "code":actual["comparison_code"],
    }));
    assert_eq!(matched, json!({"matched":true}));
    let (_, after) = request(&fixture.alice.reopen(), ALICE, json!({
        "operation":"group_device_codes", "conversation_id":&chat,
    }));
    assert_eq!(after.as_array().unwrap().iter()
        .filter(|device| device["independently_checked"] == true).count(), 1);
    let (_, after_snapshot) = request(&fixture.alice.reopen(), ALICE, json!({
        "operation":"local_comparison_snapshot", "conversation_id":&chat,
    }));
    assert_eq!(after_snapshot["roster"], snapshot["roster"]);
    assert_eq!(after_snapshot["checked"].as_array().unwrap().iter()
        .filter(|checked| checked.as_bool() == Some(true)).count(), 1);
}
