use super::*;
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

fn encoded_members(roster: &[Member]) -> Vec<Value> {
    roster.iter().map(|member| json!({
        "user_id":crate::format_uuid(member.user_id), "device_id":&member.device_id,
        "signature_key":STANDARD.encode(member.signature_key),
        "credential_identity":String::from_utf8(member.credential()).unwrap(),
        "revision":member.directory_revision,
    })).collect()
}

#[test]
fn session_abi_rejoin_is_owner_bound_and_uses_only_the_exact_exit_boundary() {
    let joined = RejoinFixture::new();
    let welcome = json!({
        "conversation_id":crate::format_uuid(CONVERSATION),
        "commit_id":crate::format_uuid(REJOIN_COMMIT),
        "sender_id":crate::format_uuid(ALICE),
        "sender_device_id":&joined.fixture.alice.member.device_id,
        "group_id":STANDARD.encode(joined.fixture.group), "from_epoch":2, "to_epoch":3,
        "from_membership_revision":REVISION+1, "to_membership_revision":REVISION+2,
        "from_roster":encoded_members(&joined.retained),
        "to_roster":encoded_members(&joined.fixture.members),
        "welcome_wire":STANDARD.encode(&joined.welcome_wire),
        "wire_version":1, "package_ref":STANDARD.encode(joined.recipient_package.reference),
        "delivery_order":16, "created_at":"2026-11-02T12:00:00Z", "acknowledged_at":null,
    });
    let input = json!({"operation":"accept_epoch_welcome", "welcome":welcome.clone()});
    let proof = json!({"from_epoch":1,"from_membership_revision":REVISION});
    assert_eq!(call(&joined.fixture.bob.store, ALICE, input.clone()).0, 4,
        "account A cannot approve account B's old group");
    assert_eq!(call(&joined.fixture.bob.store, BOB, input.clone()).0, 8,
        "a relay Welcome alone cannot replace a prior group");
    let bad = json!({"operation":"accept_epoch_welcome","welcome":welcome.clone(),
        "exit_boundary":{"from_epoch":1,"from_membership_revision":REVISION+1}});
    assert_eq!(call(&joined.fixture.bob.store, BOB, bad).0, 8);
    let authorized = json!({"operation":"accept_epoch_welcome","welcome":welcome,
        "exit_boundary":proof});
    assert_eq!(call(&joined.fixture.bob.store, BOB, authorized),
        (0, json!({"joined":true,"already_stored":false})));
    assert_eq!(call(&joined.fixture.bob.reopen(), BOB, input),
        (0, json!({"joined":true,"already_stored":true})));
    assert_eq!(call(&joined.fixture.bob.reopen(), BOB,
        json!({"operation":"unacked_epoch_welcomes"})),
        (0, json!([{"conversation_id":crate::format_uuid(CONVERSATION),
            "commit_id":crate::format_uuid(REJOIN_COMMIT)}])));
}
