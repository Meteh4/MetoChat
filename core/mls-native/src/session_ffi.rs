//! Bounded version-2 C session ABI over the single SQLCipher/OpenMLS owner-bound handle.
//!
//! This is a *native* transport interface, not a platform vault, reviewed trust policy, DI
//! provider or permission to enable MLS in a shipping app. It accepts/returns canonical JSON with
//! base64 wire and UUID strings (see the C header). It never accepts a plaintext-SQLite handle.

use std::{panic::{catch_unwind, AssertUnwindSafe}, ptr, sync::atomic::{compiler_fence, Ordering}};
use base64::{engine::general_purpose::STANDARD, Engine as _};
use serde::Deserialize;
use serde_json::{json, Value};

use crate::{application::{ApplicationCursor, ApplicationDelivery, ApplicationError,
    OpenedApplication, PreparedApplication}, epoch::{EpochError, PreparedRotation, RotationDelivery,
    RotationOutcome}, epoch_join::{EpochJoinError, EpochWelcomeDelivery},
    membership::{MembershipDelivery, MembershipError, MembershipIntent, MembershipOutcome,
        PreparedMembership}, ffi::MlsPublicBuffer, format_uuid,
    initial::{BootstrapError, ClaimedPackage, Member, PackageTarget, PreparedWelcome},
    rejoin::ExitBoundary, title_intent::{GroupTitleIntent, TitleIntentError}, valid_device_id,
    verification::{DeviceVerification, IdentityCheckError}, MlsDeviceStore};

const OK: i32 = 0;
const INVALID: i32 = 1;
const MISSING: i32 = 2;
const LOCKED: i32 = 3;
const WRONG_OWNER: i32 = 4;
const INTERNAL: i32 = 6;
const UNTRUSTED: i32 = 7;
const CONFLICT: i32 = 8;
const STALE: i32 = 9;
const ORDER: i32 = 10;
const REJECTED: i32 = 11;
const NO_GROUP: i32 = 12;
const MAX_REQUEST: usize = 2 * 1024 * 1024;
const MAX_RESPONSE: usize = 16 * 1024 * 1024;

#[unsafe(no_mangle)]
pub extern "C" fn metochat_mls_v2_abi_version() -> u32 { 2 }

/// The v1 create/open/close/public enrollment functions remain ABI-compatible; this entrypoint
/// adds typed session operations. Each request MUST carry the currently signed-in `owner_id`.
/// An error resets `out` to {NULL,0} and never leaks a partial plaintext result.
///
/// # Safety
/// `handle` must be live and uniquely serialized, `request` readable for exactly `length`
/// bytes, and `out` writable. No inputs/outputs may overlap. An arbitrary handle or invalid
/// pointer is undefined behavior. Free *every* returned buffer once with `v2_free_private_buffer`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v2_execute(
    handle: *const MlsDeviceStore, request: *const u8, length: usize,
    out: *mut MlsPublicBuffer,
) -> i32 {
    if handle.is_null() || out.is_null() { return INVALID; }
    unsafe { *out = MlsPublicBuffer { data: ptr::null_mut(), length: 0 }; }
    match catch_unwind(AssertUnwindSafe(|| -> Result<(), i32> {
        if request.is_null() || length == 0 || length > MAX_REQUEST { return Err(INVALID); }
        let input = unsafe { std::slice::from_raw_parts(request, length) };
        let mut json: Value = serde_json::from_slice(input).map_err(|_| INVALID)?;
        let object = json.as_object_mut().ok_or(INVALID)?;
        let owner = object.remove("owner_id").ok_or(INVALID)?;
        let owner = owner.as_str().ok_or(INVALID)?;
        let store = unsafe { &*handle };
        if owner != format_uuid(store.owner()) { return Err(WRONG_OWNER); }
        let command: SessionOperation = serde_json::from_value(json).map_err(|_| INVALID)?;
        let value = execute(store, command)?;
        let result = serde_json::to_vec(&value).map_err(|_| INTERNAL)?;
        if result.is_empty() || result.len() > MAX_RESPONSE { return Err(INTERNAL); }
        let length = result.len();
        let owned = result.into_boxed_slice();
        unsafe { *out = MlsPublicBuffer { data: Box::into_raw(owned) as *mut u8, length }; }
        Ok(())
    })) {
        Ok(Ok(())) => OK,
        Ok(Err(code)) => code,
        Err(_) => INTERNAL,
    }
}

/// # Safety
/// `data,length` must be the unchanged pair from ONE successful `v2_execute`. NULL+0 is a
/// no-op. Double-free, arbitrary pointers and mismatched lengths are undefined behavior. This
/// clears the returned bytes before freeing; temporary serde buffers are *not* guaranteed wiped.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn metochat_mls_v2_free_private_buffer(data: *mut u8, length: usize) -> i32 {
    if data.is_null() { return if length == 0 { OK } else { INVALID }; }
    if length == 0 || length > MAX_RESPONSE { return INVALID; }
    match catch_unwind(AssertUnwindSafe(|| {
        unsafe {
            let slice = ptr::slice_from_raw_parts_mut(data, length);
            for byte in &mut *slice { ptr::write_volatile(byte, 0); }
            compiler_fence(Ordering::SeqCst);
            drop(Box::from_raw(slice));
        }
    })) {
        Ok(()) => OK,
        Err(_) => INTERNAL,
    }
}

#[derive(Deserialize)]
#[serde(tag = "operation", rename_all = "snake_case", deny_unknown_fields)]
enum SessionOperation {
    VerifyDirectory { roster: Vec<WireMember> },
    OwnDeviceCode,
    GroupDeviceCodes { conversation_id: String },
    LocalComparisonSnapshot { conversation_id: String },
    CompareGroupDeviceCode { conversation_id: String, user_id: String, device_id: String, code: String },
    RevokeGroupDeviceCode { conversation_id: String, user_id: String, device_id: String },
    PrepareInitial { conversation_id: String, bootstrap_id: String, membership_revision: u32,
        roster: Vec<WireMember>, claimed: Vec<ClaimedWire> },
    LoadInitial { conversation_id: String },
    AcceptInitial { welcome: ReceivedWelcome },
    AcceptEpochWelcome { welcome: ReceivedEpochWelcome, exit_boundary: Option<ExitBoundary> },
    UnackedEpochWelcomes,
    MarkEpochWelcomeAcknowledged { conversation_id: String, commit_id: String },
    HasGroup { conversation_id: String },
    ReserveGroupTitle { conversation_id: String, client_id: String, title: String,
        member_ids: Vec<String> },
    PendingGroupTitle,
    PendingGroupTitles,
    CompleteGroupTitle { conversation_id: String },
    RenewRejectedGroupTitle { conversation_id: String, rejected_client_id: String,
        new_client_id: String },
    PrepareRotation { conversation_id: String, commit_id: String, enabled: bool,
        group_id: String, from_epoch: u64, membership_revision: u32 },
    LoadRotation { commit_id: String },
    PendingRotations,
    ApplyRotation { row: WireRotation },
    UnackedRotations,
    MarkRotationAcknowledged { conversation_id: String, commit_id: String },
    MarkRotationActivated { conversation_id: String, commit_id: String },
    ReserveMembership { conversation_id: String, commit_id: String, enabled: bool,
        group_id: String, from_epoch: u64, from_membership_revision: u32,
        to_membership_revision: u32, to_roster: Vec<WireMember> },
    PendingMemberships,
    PrepareMembership { conversation_id: String, claimed: Vec<ClaimedWire> },
    LoadPreparedMembership { conversation_id: String },
    ApplyMembership { row: WireRotation },
    UnackedMemberships,
    MarkMembershipAcknowledged { conversation_id: String, commit_id: String },
    MarkMembershipActivated { conversation_id: String, commit_id: String },
    PrepareContent { conversation_id: String, client_id: String, content: String,
        enabled: bool, group_id: String, epoch: u64, membership_revision: u32,
        roster: Vec<WireMember> },
    PreparedForContent { conversation_id: String, client_id: String, content: String },
    LoadContent { client_id: String },
    Pending,
    Acknowledge { client_id: String, message_id: String, created_at_us: i64,
        delivery_order: i64, sender_was_group_admin: bool },
    Cursor { conversation_id: String },
    Stage { row: WireDelivery },
    Complete { row: WireDelivery },
    History { conversation_id: String, before_created_at_us: Option<i64>,
        before_message_id: Option<String>, limit: u32 },
    HasCompleteOrder { conversation_id: String },
    HistoryByOrder { conversation_id: String, before_order: Option<i64>, limit: u32 },
    SetStarred { conversation_id: String, message_id: String, starred: bool },
    Starred { before_created_at_us: Option<i64>, limit: u32 },
    StarredPage { before_created_at_us: Option<i64>, before_message_id: Option<String>, limit: u32 },
    HistoryRecord { conversation_id: String, message_id: String },
    IndexedGroupTitle { conversation_id: String },
    MediaForClient { conversation_id: String, client_id: String },
    RetainMedia { conversation_id: String, message_id: String, path: String,
        source: Value, downloaded_at_us: i64 },
    RetainedMediaPage { before_downloaded_at_us: Option<i64>, before_path: Option<String>, limit: u32 },
    ForgetRetainedMedia { path: String },
    ForgetAllRetainedMedia,
    MarkRetainedMediaSaved { path: String },
    HideForMe { conversation_id: String, message_ids: Vec<String> },
    SaveDraft { conversation_id: String, content: String },
    ReadDraft { conversation_id: String },
    ClearDraft { conversation_id: String },
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct WireMember {
    user_id: String,
    revision: i64,
    device_id: Option<String>,
    signature_key: Option<String>,
    credential_identity: Option<String>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ClaimedWire {
    package_ref: String, key_package: String, expires_at: String,
    signature_key: String, credential_identity: String, revision: i64,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct WireTarget { user_id: String, device_id: String, package_ref: String }

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ReceivedWelcome {
    conversation_id: String, bootstrap_id: String, sender_id: String, sender_device_id: String,
    group_id: String, epoch: u64, membership_revision: u32, roster: Vec<WireMember>,
    recipients: Vec<WireTarget>, welcome_wire: String, wire_version: u32, package_ref: String,
    // Transport timestamps are untrusted and not cryptographic input to joining a group.
    created_at: String, acknowledged_at: Option<String>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ReceivedEpochWelcome {
    conversation_id: String, commit_id: String, sender_id: String, sender_device_id: String,
    group_id: String, from_epoch: u64, to_epoch: u64,
    from_membership_revision: u32, to_membership_revision: u32,
    from_roster: Vec<WireMember>, to_roster: Vec<WireMember>,
    welcome_wire: String, wire_version: u32, package_ref: String, delivery_order: i64,
    created_at: String, acknowledged_at: Option<String>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct WireRotation {
    conversation_id: String, commit_id: String, sender_id: String, sender_device_id: String,
    group_id: String, from_epoch: u64, to_epoch: u64,
    from_membership_revision: u32, to_membership_revision: u32,
    from_roster: Vec<WireMember>, to_roster: Vec<WireMember>,
    commit_wire: String, wire_version: u32, delivery_order: i64,
    created_at: String,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct WireDelivery {
    id: String, conversation_id: String, sender_id: String, sender_device_id: String,
    client_id: String, group_id: String, epoch: u64, membership_revision: u32,
    wire_version: u32, wire: String, roster: Vec<WireMember>,
    created_at_us: i64, delivery_order: i64, sender_was_group_admin: bool,
}

struct ParsedDelivery {
    message_id: [u8; 16], conversation_id: [u8; 16], client_id: [u8; 16],
    group_id: [u8; 32], epoch: u64, revision: u32, version: u32,
    sender_id: [u8; 16], sender_device_id: String, roster: Vec<Member>, wire: Vec<u8>,
    created_at_us: i64, order: i64, sender_was_group_admin: bool,
}

struct ParsedRotation {
    conversation_id: [u8; 16], commit_id: [u8; 16], sender_id: [u8; 16],
    sender_device_id: String, group_id: [u8; 32], from_epoch: u64, to_epoch: u64,
    from_revision: u32, to_revision: u32, from_roster: Vec<Member>, to_roster: Vec<Member>,
    wire: Vec<u8>, version: u32, order: i64,
}

impl ParsedRotation {
    fn borrow_membership(&self) -> MembershipDelivery<'_> {
        MembershipDelivery {
            conversation_id: self.conversation_id, commit_id: self.commit_id,
            sender_id: self.sender_id, sender_device_id: &self.sender_device_id,
            group_id: self.group_id, from_epoch: self.from_epoch, to_epoch: self.to_epoch,
            from_revision: self.from_revision, to_revision: self.to_revision,
            from_roster: &self.from_roster, to_roster: &self.to_roster,
            commit_wire: &self.wire, wire_version: self.version, delivery_order: self.order,
        }
    }

    fn borrow(&self) -> RotationDelivery<'_> {
        RotationDelivery {
            conversation_id: self.conversation_id, commit_id: self.commit_id,
            sender_id: self.sender_id, sender_device_id: &self.sender_device_id,
            group_id: self.group_id, from_epoch: self.from_epoch, to_epoch: self.to_epoch,
            from_revision: self.from_revision, to_revision: self.to_revision,
            from_roster: &self.from_roster, to_roster: &self.to_roster,
            commit_wire: &self.wire, wire_version: self.version, delivery_order: self.order,
        }
    }
}

impl ParsedDelivery {
    fn borrow(&self) -> ApplicationDelivery<'_> {
        ApplicationDelivery {
            message_id: self.message_id, conversation_id: self.conversation_id,
            client_id: self.client_id, group_id: self.group_id,
            epoch: self.epoch, membership_revision: self.revision, wire_version: self.version,
            sender_id: self.sender_id, sender_device_id: &self.sender_device_id,
            roster: &self.roster, wire: &self.wire,
            delivery_order: self.order, created_at_us: self.created_at_us,
            sender_was_group_admin: self.sender_was_group_admin,
        }
    }
}

fn execute(store: &MlsDeviceStore, operation: SessionOperation) -> Result<Value, i32> {
    match operation {
        SessionOperation::VerifyDirectory { roster } => {
            let roster = parse_roster(roster)?;
            store.check_roster(&roster).map_err(bootstrap_status)?;
            store.own_member(&roster).map_err(bootstrap_status)?;
            // This is merely a match against first-observed pins. No QR/independent label.
            Ok(json!({"matches_first_observed":true,"independently_verified":false}))
        }
        SessionOperation::OwnDeviceCode => Ok(device_verification_value(
            store.own_device_code().map_err(identity_status)?)),
        SessionOperation::GroupDeviceCodes { conversation_id } => Ok(Value::Array(
            store.group_device_codes(uuid(&conversation_id)?).map_err(identity_status)?
                .into_iter().map(device_verification_value).collect(),
        )),
        SessionOperation::LocalComparisonSnapshot { conversation_id } => {
            let snapshot = store.local_comparison_snapshot(uuid(&conversation_id)?)
                .map_err(identity_status)?;
            Ok(json!({"group_id":STANDARD.encode(snapshot.group_id),
                "epoch":snapshot.epoch, "membership_revision":snapshot.membership_revision,
                "own_device_id":store.device_id(), "roster":roster_value(&snapshot.roster),
                "checked":snapshot.checked}))
        }
        SessionOperation::CompareGroupDeviceCode { conversation_id, user_id, device_id, code } => {
            let checked = store.compare_group_device_code(
                uuid(&conversation_id)?, uuid(&user_id)?, &device_id, &code,
            ).map_err(identity_status)?;
            Ok(json!({"matched": checked}))
        }
        SessionOperation::RevokeGroupDeviceCode { conversation_id, user_id, device_id } => {
            store.revoke_group_device_code(uuid(&conversation_id)?, uuid(&user_id)?, &device_id)
                .map_err(identity_status)?;
            Ok(json!(true))
        }
        SessionOperation::PrepareInitial { conversation_id, bootstrap_id,
            membership_revision, roster, claimed } => {
            let roster = parse_roster(roster)?;
            let claimed = parse_claimed(store, &roster, claimed)?;
            let prepared = store.prepare_initial(uuid(&conversation_id)?, uuid(&bootstrap_id)?,
                membership_revision, &roster, &claimed).map_err(bootstrap_status)?;
            Ok(welcome_value(store, &prepared))
        }
        SessionOperation::LoadInitial { conversation_id } => {
            Ok(store.load_prepared_initial(uuid(&conversation_id)?)
                .map_err(bootstrap_status)?.as_ref().map(|p| welcome_value(store, p))
                .unwrap_or(Value::Null))
        }
        SessionOperation::AcceptInitial { welcome } => {
            if welcome.epoch != 1 || welcome.wire_version != 1 ||
                welcome.created_at.is_empty() || welcome.acknowledged_at.as_deref() == Some("")
            { return Err(INVALID); }
            let members = parse_roster(welcome.roster)?;
            let sender_id = uuid(&welcome.sender_id)?;
            let sender = members.iter().find(|member| member.user_id == sender_id &&
                member.device_id == welcome.sender_device_id).ok_or(UNTRUSTED)?;
            if sender_id == store.owner() && sender.device_id == store.device_id() {
                return Err(INVALID);
            }
            let targets = welcome.recipients.into_iter().map(|target| {
                let user = uuid(&target.user_id)?;
                let member = members.iter().find(|member| member.user_id == user &&
                    member.device_id == target.device_id).ok_or(UNTRUSTED)?.clone();
                Ok(PackageTarget { member, package_ref: b64_fixed::<32>(&target.package_ref)? })
            }).collect::<Result<Vec<_>, i32>>()?;
            let own_ref = b64_fixed::<32>(&welcome.package_ref)?;
            let own = members.iter().find(|member| member.user_id == store.owner() &&
                member.device_id == store.device_id()).ok_or(UNTRUSTED)?;
            if targets.iter().find(|target| target.member == *own)
                .is_none_or(|target| target.package_ref != own_ref) { return Err(UNTRUSTED); }
            let applied = store.accept_initial(uuid(&welcome.conversation_id)?,
                uuid(&welcome.bootstrap_id)?, b64_fixed(&welcome.group_id)?,
                welcome.membership_revision, sender, &members, &targets, own_ref,
                &b64(&welcome.welcome_wire, 262_144)?).map_err(bootstrap_status)?;
            Ok(json!({"joined":true,"already_stored":applied == crate::initial::JoinOutcome::AlreadyStored}))
        }
        SessionOperation::AcceptEpochWelcome { welcome, exit_boundary } => {
            if welcome.created_at.is_empty() || welcome.acknowledged_at.as_deref() == Some("") {
                return Err(INVALID);
            }
            let from_roster = parse_roster(welcome.from_roster)?;
            let to_roster = parse_roster(welcome.to_roster)?;
            let wire = b64(&welcome.welcome_wire, 262_144)?;
            let row = EpochWelcomeDelivery {
                conversation_id: uuid(&welcome.conversation_id)?,
                commit_id: uuid(&welcome.commit_id)?, group_id: b64_fixed(&welcome.group_id)?,
                sender_id: uuid(&welcome.sender_id)?,
                sender_device_id: &welcome.sender_device_id,
                from_epoch: welcome.from_epoch, to_epoch: welcome.to_epoch,
                from_revision: welcome.from_membership_revision,
                to_revision: welcome.to_membership_revision,
                from_roster: &from_roster, to_roster: &to_roster,
                own_package_ref: b64_fixed(&welcome.package_ref)?, welcome_wire: &wire,
                wire_version: welcome.wire_version, delivery_order: welcome.delivery_order,
            };
            let joined = store.accept_epoch_welcome_with_exit(&row, exit_boundary)
                .map_err(epoch_join_status)?;
            Ok(json!({"joined":true,"already_stored":joined == crate::initial::JoinOutcome::AlreadyStored}))
        }
        SessionOperation::UnackedEpochWelcomes => Ok(Value::Array(store.unacked_epoch_welcomes()
            .map_err(epoch_join_status)?.iter().map(|(conversation, id)| json!({
                "conversation_id":format_uuid(*conversation), "commit_id":format_uuid(*id)
            })).collect())),
        SessionOperation::MarkEpochWelcomeAcknowledged { conversation_id, commit_id } => {
            store.mark_epoch_welcome_acknowledged(uuid(&conversation_id)?, uuid(&commit_id)?)
                .map_err(epoch_join_status)?;
            Ok(json!(true))
        }
        SessionOperation::HasGroup { conversation_id } =>
            Ok(json!(store.has_initial_group(uuid(&conversation_id)?).map_err(application_status)?)),
        SessionOperation::ReserveGroupTitle { conversation_id, client_id, title, member_ids } => {
            if member_ids.len() > 99 { return Err(INVALID); }
            let title = String::from_utf8(b64(&title, 256)?).map_err(|_| INVALID)?;
            let members = member_ids.iter().map(|id| uuid(id)).collect::<Result<Vec<_>, _>>()?;
            let intent = store.reserve_group_title(uuid(&conversation_id)?, uuid(&client_id)?,
                &title, &members).map_err(title_intent_status)?;
            Ok(group_title_intent_value(&intent))
        }
        SessionOperation::PendingGroupTitle => Ok(store.pending_group_title()
            .map_err(title_intent_status)?.as_ref().map(group_title_intent_value).unwrap_or(Value::Null)),
        SessionOperation::PendingGroupTitles => Ok(Value::Array(store.pending_group_titles()
            .map_err(title_intent_status)?.iter().map(group_title_intent_value).collect())),
        SessionOperation::CompleteGroupTitle { conversation_id } =>
            Ok(json!(store.complete_group_title(uuid(&conversation_id)?)
                .map_err(title_intent_status)?)),
        SessionOperation::RenewRejectedGroupTitle { conversation_id, rejected_client_id,
            new_client_id } => {
            let renewed = store.renew_rejected_group_title(uuid(&conversation_id)?,
                uuid(&rejected_client_id)?, uuid(&new_client_id)?)
                .map_err(title_intent_status)?;
            Ok(group_title_intent_value(&renewed))
        }
        SessionOperation::PrepareRotation { conversation_id, commit_id, enabled, group_id,
            from_epoch, membership_revision } => {
            if !enabled { return Err(STALE); }
            let prepared = store.prepare_rotation(uuid(&conversation_id)?, uuid(&commit_id)?,
                b64_fixed(&group_id)?, from_epoch, membership_revision).map_err(epoch_status)?;
            Ok(rotation_value(store, &prepared))
        }
        SessionOperation::LoadRotation { commit_id } =>
            Ok(store.load_rotation(uuid(&commit_id)?).map_err(epoch_status)?.as_ref()
                .map(|item| rotation_value(store, item)).unwrap_or(Value::Null)),
        SessionOperation::PendingRotations => Ok(Value::Array(store.pending_rotations()
            .map_err(epoch_status)?.iter().map(|item| rotation_value(store, item)).collect())),
        SessionOperation::ApplyRotation { row } => {
            let parsed = parse_rotation(row)?;
            let outcome = store.apply_rotation(&parsed.borrow()).map_err(epoch_status)?;
            Ok(json!({"applied":true,"already_stored":outcome == RotationOutcome::AlreadyStored}))
        }
        SessionOperation::UnackedRotations => Ok(Value::Array(store.unacked_rotations()
            .map_err(epoch_status)?.iter().map(|(conversation, id)| json!({
                "conversation_id":format_uuid(*conversation), "commit_id":format_uuid(*id)
            })).collect())),
        SessionOperation::MarkRotationAcknowledged { conversation_id, commit_id } => {
            store.mark_rotation_acknowledged(uuid(&conversation_id)?, uuid(&commit_id)?)
                .map_err(epoch_status)?;
            Ok(json!(true))
        }
        SessionOperation::MarkRotationActivated { conversation_id, commit_id } => {
            store.mark_rotation_activated(uuid(&conversation_id)?, uuid(&commit_id)?)
                .map_err(epoch_status)?;
            Ok(json!(true))
        }
        SessionOperation::ReserveMembership { conversation_id, commit_id, enabled, group_id,
            from_epoch, from_membership_revision, to_membership_revision, to_roster } => {
            if !enabled { return Err(STALE); }
            let intent = MembershipIntent {
                conversation_id: uuid(&conversation_id)?, commit_id: uuid(&commit_id)?,
                group_id: b64_fixed(&group_id)?, from_epoch,
                from_revision: from_membership_revision, to_revision: to_membership_revision,
                to_roster: parse_roster(to_roster)?,
            };
            Ok(membership_intent_value(store, &store.reserve_membership(&intent)
                .map_err(membership_status)?))
        }
        SessionOperation::PendingMemberships => Ok(Value::Array(store.pending_memberships()
            .map_err(membership_status)?.iter().map(|item| membership_intent_value(store, item))
            .collect())),
        SessionOperation::PrepareMembership { conversation_id, claimed } => {
            let conversation = uuid(&conversation_id)?;
            let intent = store.pending_memberships().map_err(membership_status)?
                .into_iter().find(|item| item.conversation_id == conversation)
                .ok_or(CONFLICT)?;
            let snapshot = store.current_epoch_snapshot(conversation, intent.group_id)
                .map_err(application_status)?;
            if snapshot.epoch != intent.from_epoch { return Err(STALE); }
            let added: Vec<_> = intent.to_roster.iter().filter(|member|
                !snapshot.members.iter().any(|old| old.user_id == member.user_id &&
                    old.device_id == member.device_id)).cloned().collect();
            let packages = parse_claimed(store, &added, claimed)?;
            Ok(membership_value(store, &store.prepare_membership(conversation, &packages)
                .map_err(membership_status)?))
        }
        SessionOperation::LoadPreparedMembership { conversation_id } => {
            Ok(store.load_prepared_membership(uuid(&conversation_id)?)
                .map_err(membership_status)?.as_ref()
                .map(|item| membership_value(store, item)).unwrap_or(Value::Null))
        }
        SessionOperation::ApplyMembership { row } => {
            let parsed = parse_rotation(row)?;
            let applied = store.accept_membership_commit(&parsed.borrow_membership())
                .map_err(membership_status)?;
            Ok(json!({"applied":true,"already_stored":applied == MembershipOutcome::AlreadyStored}))
        }
        SessionOperation::UnackedMemberships => Ok(Value::Array(store.unacknowledged_memberships()
            .map_err(membership_status)?.iter().map(|(conversation, id)| json!({
                "conversation_id":format_uuid(*conversation), "commit_id":format_uuid(*id)
            })).collect())),
        SessionOperation::MarkMembershipAcknowledged { conversation_id, commit_id } => {
            store.mark_membership_acknowledged(uuid(&conversation_id)?, uuid(&commit_id)?)
                .map_err(membership_status)?;
            Ok(json!(true))
        }
        SessionOperation::MarkMembershipActivated { conversation_id, commit_id } => {
            store.mark_membership_activated(uuid(&conversation_id)?, uuid(&commit_id)?)
                .map_err(membership_status)?;
            Ok(json!(true))
        }
        SessionOperation::PrepareContent { conversation_id, client_id, content,
            enabled, group_id, epoch, membership_revision, roster } => {
            if !enabled { return Err(STALE); }
            let expected = parse_roster(roster)?;
            let prepared = store.prepare_application_for_roster(uuid(&conversation_id)?,
                uuid(&client_id)?, &b64(&content, 65_536)?, b64_fixed(&group_id)?, epoch,
                membership_revision, &expected).map_err(application_status)?;
            Ok(application_value(store, &prepared))
        }
        SessionOperation::PreparedForContent { conversation_id, client_id, content } => {
            Ok(store.prepared_for_content(uuid(&conversation_id)?, uuid(&client_id)?,
                &b64(&content, 65_536)?).map_err(application_status)?.as_ref()
                .map(|item| application_value(store, item)).unwrap_or(Value::Null))
        }
        SessionOperation::LoadContent { client_id } =>
            Ok(store.load_application(uuid(&client_id)?).map_err(application_status)?.as_ref()
                .map(|item| application_value(store, item)).unwrap_or(Value::Null)),
        SessionOperation::Pending => Ok(Value::Array(store.pending_applications()
            .map_err(application_status)?.iter().map(|item| application_value(store, item)).collect())),
        SessionOperation::Acknowledge { client_id, message_id, created_at_us,
            delivery_order, sender_was_group_admin } => {
            store.acknowledge_application_ordered(uuid(&client_id)?, uuid(&message_id)?,
                created_at_us, delivery_order, sender_was_group_admin)
                .map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::Cursor { conversation_id } => {
            Ok(store.application_cursor(uuid(&conversation_id)?).map_err(application_status)?
                .map(cursor_value).unwrap_or(Value::Null))
        }
        SessionOperation::Stage { row } => {
            let parsed = parse_delivery(row)?;
            Ok(opened_value(store.stage_application(&parsed.borrow()).map_err(application_status)?))
        }
        SessionOperation::Complete { row } => {
            let parsed = parse_delivery(row)?;
            Ok(opened_value(store.complete_application(&parsed.borrow()).map_err(application_status)?))
        }
        SessionOperation::History { conversation_id, before_created_at_us,
            before_message_id, limit } => {
            let before = match (before_created_at_us, before_message_id) {
                (None, None) => None,
                (Some(time), Some(id)) => Some((time, uuid(&id)?)),
                _ => return Err(INVALID),
            };
            Ok(Value::Array(store.application_history(uuid(&conversation_id)?, before, limit)
                .map_err(application_status)?.into_iter().map(opened_value).collect()))
        }
        SessionOperation::HasCompleteOrder { conversation_id } => Ok(json!(
            store.has_complete_application_order(uuid(&conversation_id)?)
                .map_err(application_status)?)),
        SessionOperation::HistoryByOrder { conversation_id, before_order, limit } =>
            Ok(Value::Array(store.application_history_by_order(
                uuid(&conversation_id)?, before_order, limit)
                .map_err(application_status)?.into_iter().map(opened_value).collect())),
        SessionOperation::SetStarred { conversation_id, message_id, starred } => {
            store.set_application_starred(uuid(&conversation_id)?, uuid(&message_id)?, starred)
                .map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::Starred { before_created_at_us, limit } =>
            Ok(Value::Array(store.starred_applications(before_created_at_us, limit)
                .map_err(application_status)?.into_iter().map(opened_value).collect())),
        SessionOperation::StarredPage { before_created_at_us, before_message_id, limit } => {
            let before = match (before_created_at_us, before_message_id) {
                (None, None) => None,
                (Some(time), Some(id)) => {
                    let id = uuid(&id)?;
                    if id == [0; 16] { return Err(INVALID); }
                    Some((time, id))
                }
                _ => return Err(INVALID),
            };
            Ok(Value::Array(store.starred_applications_page(before, limit)
                .map_err(application_status)?.into_iter().map(opened_value).collect()))
        }
        SessionOperation::HistoryRecord { conversation_id, message_id } =>
            Ok(store.application_record(uuid(&conversation_id)?, uuid(&message_id)?)
                .map_err(application_status)?.map(opened_value).unwrap_or(Value::Null)),
        SessionOperation::IndexedGroupTitle { conversation_id } =>
            Ok(store.indexed_group_title(uuid(&conversation_id)?)
                .map_err(application_status)?.map(opened_value).unwrap_or(Value::Null)),
        SessionOperation::MediaForClient { conversation_id, client_id } =>
            Ok(store.media_message_for_client(uuid(&conversation_id)?, uuid(&client_id)?)
                .map_err(application_status)?.map(opened_value).unwrap_or(Value::Null)),
        SessionOperation::RetainMedia { conversation_id, message_id, path, source, downloaded_at_us } => {
            store.retain_media(uuid(&conversation_id)?, uuid(&message_id)?, &path, &source, downloaded_at_us)
                .map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::RetainedMediaPage { before_downloaded_at_us, before_path, limit } => {
            let before = match (before_downloaded_at_us, before_path.as_deref()) {
                (None, None) => None,
                (Some(time), Some(path)) => Some((time, path)),
                _ => return Err(INVALID),
            };
            Ok(Value::Array(store.retained_media_page(before, limit).map_err(application_status)?
                .into_iter().map(|row| json!({
                    "path":row.path, "conversation_id":format_uuid(row.conversation_id),
                    "message_id":format_uuid(row.message_id),
                    "downloaded_at_us":row.downloaded_at_us,"saved_to_device":row.saved_to_device,
                })).collect()))
        }
        SessionOperation::ForgetRetainedMedia { path } => {
            store.forget_retained_media(&path).map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::ForgetAllRetainedMedia => {
            store.forget_all_retained_media().map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::MarkRetainedMediaSaved { path } => {
            store.mark_retained_media_saved(&path).map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::HideForMe { conversation_id, message_ids } => {
            if message_ids.is_empty() || message_ids.len() > 100 { return Err(INVALID); }
            let ids = message_ids.iter().map(|id| uuid(id)).collect::<Result<Vec<_>, _>>()?;
            store.hide_applications_for_me(uuid(&conversation_id)?, &ids)
                .map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::SaveDraft { conversation_id, content } => {
            store.save_application_draft(uuid(&conversation_id)?, &b64(&content, 65_536)?)
                .map_err(application_status)?;
            Ok(json!(true))
        }
        SessionOperation::ReadDraft { conversation_id } =>
            Ok(store.read_application_draft(uuid(&conversation_id)?)
                .map_err(application_status)?.map(|bytes| json!(STANDARD.encode(bytes)))
                .unwrap_or(Value::Null)),
        SessionOperation::ClearDraft { conversation_id } => {
            store.clear_application_draft(uuid(&conversation_id)?).map_err(application_status)?;
            Ok(json!(true))
        }
    }
}

fn parse_rotation(row: WireRotation) -> Result<ParsedRotation, i32> {
    if row.created_at.is_empty() { return Err(INVALID); }
    Ok(ParsedRotation {
        conversation_id: uuid(&row.conversation_id)?, commit_id: uuid(&row.commit_id)?,
        sender_id: uuid(&row.sender_id)?, sender_device_id: row.sender_device_id,
        group_id: b64_fixed(&row.group_id)?, from_epoch: row.from_epoch, to_epoch: row.to_epoch,
        from_revision: row.from_membership_revision, to_revision: row.to_membership_revision,
        from_roster: parse_roster(row.from_roster)?, to_roster: parse_roster(row.to_roster)?,
        wire: b64(&row.commit_wire, 262_144)?, version: row.wire_version,
        order: row.delivery_order,
    })
}

fn parse_delivery(row: WireDelivery) -> Result<ParsedDelivery, i32> {
    Ok(ParsedDelivery {
        message_id: uuid(&row.id)?, conversation_id: uuid(&row.conversation_id)?,
        client_id: uuid(&row.client_id)?, group_id: b64_fixed(&row.group_id)?,
        epoch: row.epoch, revision: row.membership_revision, version: row.wire_version,
        sender_id: uuid(&row.sender_id)?, sender_device_id: row.sender_device_id,
        roster: parse_roster(row.roster)?, wire: b64(&row.wire, 262_144)?,
        created_at_us: row.created_at_us, order: row.delivery_order,
        sender_was_group_admin: row.sender_was_group_admin,
    })
}

fn parse_roster(rows: Vec<WireMember>) -> Result<Vec<Member>, i32> {
    // Commit successors may have a single remaining leaf; initial Welcome validates targets.
    if !(1..=256).contains(&rows.len()) { return Err(UNTRUSTED); }
    rows.into_iter().map(|row| {
        let user_id = uuid(&row.user_id)?;
        let device_id = row.device_id.ok_or(UNTRUSTED)?;
        if !valid_device_id(&device_id) || row.revision <= 0 { return Err(UNTRUSTED); }
        let signature_key = b64_fixed::<32>(&row.signature_key.ok_or(UNTRUSTED)?)?;
        let member = Member { user_id, device_id, signature_key,
            directory_revision: row.revision };
        let credential = member.credential();
        if row.credential_identity.as_deref() !=
            Some(std::str::from_utf8(&credential).map_err(|_| INVALID)?)
        { return Err(UNTRUSTED); }
        Ok(member)
    }).collect()
}

fn parse_claimed(store: &MlsDeviceStore, members: &[Member], claimed: Vec<ClaimedWire>)
    -> Result<Vec<ClaimedPackage>, i32> {
    let others: Vec<_> = members.iter().filter(|member| member.user_id != store.owner() ||
        member.device_id != store.device_id()).collect();
    if others.len() != claimed.len() { return Err(UNTRUSTED); }
    others.into_iter().zip(claimed).map(|(member, input)| {
        if input.revision != member.directory_revision ||
            b64_fixed::<32>(&input.signature_key)? != member.signature_key ||
            input.credential_identity.as_bytes() != member.credential().as_slice() ||
            input.expires_at.is_empty()
        { return Err(UNTRUSTED); }
        Ok(ClaimedPackage {
            target: PackageTarget { member: member.clone(), package_ref: b64_fixed(&input.package_ref)? },
            wire: b64(&input.key_package, 262_144)?,
        })
    }).collect()
}

fn roster_value(members: &[Member]) -> Value {
    Value::Array(members.iter().map(|member| json!({
        "user_id": format_uuid(member.user_id), "revision": member.directory_revision,
        "device_id": &member.device_id, "signature_key": STANDARD.encode(member.signature_key),
        "credential_identity": std::str::from_utf8(&member.credential()).unwrap_or(""),
    })).collect())
}

fn welcome_value(store: &MlsDeviceStore, value: &PreparedWelcome) -> Value {
    json!({
        "ownerId": format_uuid(store.owner()),
        "prepared": {
            "conversation_id": format_uuid(value.conversation_id),
            "bootstrap_id": format_uuid(value.bootstrap_id),
            "sender_device_id": store.device_id(),
            "group_id": STANDARD.encode(value.group_id),
            "membership_revision": value.membership_revision,
            "roster": roster_value(&value.roster),
            "recipients": value.recipients.iter().map(|item| json!({
                "user_id": format_uuid(item.member.user_id),
                "device_id": &item.member.device_id,
                "package_ref": STANDARD.encode(item.package_ref),
            })).collect::<Vec<_>>(),
            "welcome_wire": STANDARD.encode(&value.wire), "wire_version": 1,
        }
    })
}

fn rotation_value(store: &MlsDeviceStore, item: &PreparedRotation) -> Value {
    json!({
        "ownerId": format_uuid(store.owner()),
        "prepared": {
            "conversation_id": format_uuid(item.conversation_id),
            "commit_id": format_uuid(item.commit_id),
            "sender_device_id": store.device_id(),
            "group_id": STANDARD.encode(item.group_id),
            "from_epoch": item.from_epoch,
            "membership_revision": item.membership_revision,
            "roster": roster_value(&item.roster), "commit_wire": STANDARD.encode(&item.commit_wire),
            "welcome_recipients": [], "welcome_wire": null, "wire_version": 1,
        }
    })
}

fn membership_intent_value(store: &MlsDeviceStore, item: &MembershipIntent) -> Value {
    json!({"ownerId": format_uuid(store.owner()), "intent": {
        "conversation_id": format_uuid(item.conversation_id),
        "commit_id": format_uuid(item.commit_id), "group_id": STANDARD.encode(item.group_id),
        "from_epoch": item.from_epoch, "from_membership_revision": item.from_revision,
        "to_membership_revision": item.to_revision, "to_roster": roster_value(&item.to_roster),
    }})
}

fn membership_value(store: &MlsDeviceStore, item: &PreparedMembership) -> Value {
    json!({"ownerId": format_uuid(store.owner()), "prepared": {
        "conversation_id": format_uuid(item.intent.conversation_id),
        "commit_id": format_uuid(item.intent.commit_id),
        "sender_device_id": store.device_id(),
        "from_epoch": item.intent.from_epoch,
        "group_id": STANDARD.encode(item.intent.group_id),
        "from_membership_revision": item.intent.from_revision,
        "from_roster": roster_value(&item.from_roster),
        "membership_revision": item.intent.to_revision,
        "roster": roster_value(&item.intent.to_roster),
        "commit_wire": STANDARD.encode(&item.commit_wire),
        "welcome_recipients": item.recipients.iter().map(|item| json!({
            "user_id": format_uuid(item.member.user_id),
            "device_id": &item.member.device_id,
            "package_ref": STANDARD.encode(item.package_ref),
        })).collect::<Vec<_>>(),
        "welcome_wire": item.welcome_wire.as_ref().map(|wire| STANDARD.encode(wire)),
        "wire_version": 1,
    }})
}

fn application_value(store: &MlsDeviceStore, item: &PreparedApplication) -> Value {
    json!({
        "ownerId": format_uuid(store.owner()),
        "prepared": {
            "conversation_id": format_uuid(item.conversation_id),
            "client_id": format_uuid(item.client_id),
            "sender_device_id": &item.sender_device_id,
            "group_id": STANDARD.encode(item.group_id),
            "epoch": item.epoch, "membership_revision": item.membership_revision,
            "wire_version": item.wire_version, "roster": roster_value(&item.roster),
            "wire": STANDARD.encode(&item.wire),
        }
    })
}

fn opened_value(opened: OpenedApplication) -> Value {
    json!({
        "message_id": format_uuid(opened.message_id),
        "conversation_id": format_uuid(opened.conversation_id),
        "client_id": format_uuid(opened.client_id),
        "sender_id": format_uuid(opened.sender_id),
        "sender_device_id": opened.sender_device_id,
        "group_id": STANDARD.encode(opened.group_id), "epoch": opened.epoch,
        "created_at_us": opened.created_at_us, "delivery_order": opened.delivery_order,
        "content": STANDARD.encode(opened.content),
        "is_starred": opened.is_starred, "is_hidden": opened.is_hidden,
        "sender_was_group_admin": opened.sender_was_group_admin,
    })
}

fn group_title_intent_value(intent: &GroupTitleIntent) -> Value {
    json!({"conversation_id":format_uuid(intent.conversation_id),
        "client_id":format_uuid(intent.client_id),
        "title":STANDARD.encode(intent.title.as_bytes()),
        "member_ids":intent.members.iter().map(|id| format_uuid(*id)).collect::<Vec<_>>()})
}

fn cursor_value(cursor: ApplicationCursor) -> Value {
    json!({"delivery_order":cursor.delivery_order,"message_id":format_uuid(cursor.message_id)})
}

fn device_verification_value(item: DeviceVerification) -> Value {
    json!({"user_id":format_uuid(item.user_id), "device_id":item.device_id,
        "comparison_code":item.comparison_code,
        "independently_checked":item.independently_checked,
        "is_current_installation":item.is_current_installation})
}

fn uuid(value: &str) -> Result<[u8; 16], i32> {
    if value.len() != 36 || ![8, 13, 18, 23].iter().all(|index| value.as_bytes()[*index] == b'-') {
        return Err(INVALID);
    }
    let mut bytes = [0u8; 16];
    let compact: Vec<_> = value.bytes().filter(|byte| *byte != b'-').collect();
    if compact.len() != 32 { return Err(INVALID); }
    for (index, pair) in compact.chunks_exact(2).enumerate() {
        fn hex(byte: u8) -> Option<u8> {
            match byte { b'0'..=b'9' => Some(byte - b'0'),
                b'a'..=b'f' => Some(byte - b'a' + 10), _ => None }
        }
        bytes[index] = (hex(pair[0]).ok_or(INVALID)? << 4) | hex(pair[1]).ok_or(INVALID)?;
    }
    if format_uuid(bytes) != value { return Err(INVALID); }
    Ok(bytes)
}

fn b64(value: &str, limit: usize) -> Result<Vec<u8>, i32> {
    if value.is_empty() || value.len() > ((limit + 2) / 3) * 4 { return Err(INVALID); }
    let bytes = STANDARD.decode(value).map_err(|_| INVALID)?;
    if bytes.len() > limit || STANDARD.encode(&bytes) != value { return Err(INVALID); }
    Ok(bytes)
}

fn b64_fixed<const N: usize>(value: &str) -> Result<[u8; N], i32> {
    b64(value, N)?.try_into().map_err(|_| INVALID)
}

fn bootstrap_status(error: BootstrapError) -> i32 {
    match error {
        BootstrapError::InvalidInput => INVALID,
        BootstrapError::IncompleteRoster | BootstrapError::MissingPin => UNTRUSTED,
        BootstrapError::WrongSigner => WRONG_OWNER,
        BootstrapError::InvalidKeyPackage | BootstrapError::PackageRefMismatch |
            BootstrapError::WrongWelcome | BootstrapError::Protocol => REJECTED,
        BootstrapError::Conflict => CONFLICT,
        BootstrapError::Storage => INTERNAL,
    }
}

fn epoch_join_status(error: EpochJoinError) -> i32 {
    match error {
        EpochJoinError::InvalidInput => INVALID,
        EpochJoinError::IncompleteRoster | EpochJoinError::UntrustedRoster => UNTRUSTED,
        EpochJoinError::WrongSigner => WRONG_OWNER,
        EpochJoinError::InvalidKeyPackage | EpochJoinError::WrongWelcome |
            EpochJoinError::Protocol => REJECTED,
        EpochJoinError::Conflict => CONFLICT,
        EpochJoinError::CorruptState => LOCKED,
        EpochJoinError::Storage => INTERNAL,
    }
}

fn epoch_status(error: EpochError) -> i32 {
    match error {
        EpochError::InvalidInput => INVALID,
        EpochError::MissingGroup => NO_GROUP,
        EpochError::StaleEpoch => STALE,
        EpochError::UntrustedRoster => UNTRUSTED,
        EpochError::WrongSigner => WRONG_OWNER,
        EpochError::PendingApplication | EpochError::Conflict => CONFLICT,
        EpochError::OutOfOrder => ORDER,
        EpochError::InvalidCommit | EpochError::Protocol => REJECTED,
        EpochError::CorruptState => LOCKED,
        EpochError::Storage => INTERNAL,
    }
}

fn membership_status(error: MembershipError) -> i32 {
    match error {
        MembershipError::InvalidInput => INVALID,
        MembershipError::IncompleteRoster | MembershipError::UntrustedRoster => UNTRUSTED,
        MembershipError::WrongSigner => WRONG_OWNER,
        MembershipError::InvalidKeyPackage | MembershipError::InvalidCommit |
            MembershipError::Protocol => REJECTED,
        MembershipError::Conflict | MembershipError::PendingApplication => CONFLICT,
        MembershipError::OutOfOrder => ORDER,
        MembershipError::StaleEpoch => STALE,
        MembershipError::CorruptState => LOCKED,
        MembershipError::Storage => INTERNAL,
    }
}

fn identity_status(error: IdentityCheckError) -> i32 {
    match error {
        IdentityCheckError::InvalidInput => INVALID,
        IdentityCheckError::MissingGroup => NO_GROUP,
        IdentityCheckError::UntrustedRoster => UNTRUSTED,
        IdentityCheckError::WrongSigner => WRONG_OWNER,
        IdentityCheckError::Conflict => CONFLICT,
        IdentityCheckError::Storage => LOCKED,
    }
}

fn title_intent_status(error: TitleIntentError) -> i32 {
    match error {
        TitleIntentError::InvalidInput => INVALID,
        TitleIntentError::Conflict => CONFLICT,
        TitleIntentError::CorruptState => LOCKED,
        TitleIntentError::Storage => INTERNAL,
    }
}

fn application_status(error: ApplicationError) -> i32 {
    match error {
        ApplicationError::InvalidInput => INVALID,
        ApplicationError::MissingGroup => NO_GROUP,
        ApplicationError::InactiveGroup | ApplicationError::StaleEpoch => STALE,
        ApplicationError::UntrustedRoster => UNTRUSTED,
        ApplicationError::WrongSigner => WRONG_OWNER,
        ApplicationError::WrongSender => REJECTED,
        ApplicationError::PendingAttempt | ApplicationError::DuplicateClientId |
            ApplicationError::ReplayConflict => CONFLICT,
        ApplicationError::OutOfOrder => ORDER,
        ApplicationError::MissingOutbox => MISSING,
        ApplicationError::CorruptState => LOCKED,
        ApplicationError::Storage => INTERNAL,
        ApplicationError::InvalidWire | ApplicationError::EnvelopeMismatch |
            ApplicationError::UnsupportedMessage | ApplicationError::Protocol => REJECTED,
    }
}
