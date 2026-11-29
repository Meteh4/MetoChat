#!/usr/bin/env python3
"""P04-068 source-shape gate for staged self-update, cadence scheduling, and recorded round-trip evidence.

The gate checks the native forced-update commit, exact Delivery Service receipt boundary, protected cadence counter,
foreground seven-day scheduler, immediate join/incident trigger, typed Kotlin intent caller, and the user-supplied
 two-device authenticator proof. It also keeps the roadmap checkbox and evidence page in agreement.
"""
from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LIFECYCLE = ROOT / "native/mls-core/src/lifecycle.rs"
SEND = ROOT / "native/mls-core/src/send.rs"
KOTLIN_ADAPTER = ROOT / "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsNativeOutgoingAdapter.kt"
COORDINATOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
SCHEDULER = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt"
SCHEDULE_STORE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceStore.kt"
MAINTENANCE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsPastEpochSecretCleanup.kt"
CODEC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeLifecycle.kt"
BINDINGS = ROOT / "native/mls-core/bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt"
KOTLIN_TEST = ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinatorCatchUpTest.kt"
PROFILE_DEVICE_SECURITY = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenter.kt"
PROFILE_DEVICES_VIEWMODEL = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModel.kt"
PROFILE_DEVICES_SCREEN = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt"
PROFILE_DEVICES_CONTRACT = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesContract.kt"
PROFILE_DEVICES_TEST = ROOT / "feature/profile/impl/src/commonTest/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModelTest.kt"
SECURITY_CENTER_TEST = ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenterTest.kt"
PAGE = ROOT / "docs/security/mls-self-update-round-trip.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

errors: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        errors.append(f"missing required file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8", errors="replace")


lifecycle = read(LIFECYCLE)
send = read(SEND)
adapter = read(KOTLIN_ADAPTER)
coordinator = read(COORDINATOR)
scheduler = read(SCHEDULER)
schedule_store = read(SCHEDULE_STORE)
maintenance = read(MAINTENANCE)
codec = read(CODEC)
bindings = read(BINDINGS)
kotlin_test = read(KOTLIN_TEST)
profile_security = read(PROFILE_DEVICE_SECURITY)
profile_viewmodel = read(PROFILE_DEVICES_VIEWMODEL)
profile_screen = read(PROFILE_DEVICES_SCREEN)
profile_contract = read(PROFILE_DEVICES_CONTRACT)
profile_test = read(PROFILE_DEVICES_TEST)
security_center_test = read(SECURITY_CENTER_TEST)
data_module = read(ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/di/DataModule.kt")
page = read(PAGE)
roadmap = read(ROADMAP)

checks = (
    ("Rust lifecycle uses public commit_builder", ".commit_builder()" in lifecycle),
    ("self-update forces a path", ".force_self_update(true)" in lifecycle),
    ("queued proposals are not consumed accidentally", ".consume_proposal_store(false)" in lifecycle),
    ("counter is staged with the protected provider", "SELF_UPDATE_CADENCE_LABEL" in lifecycle and "counter.to_be_bytes()" in lifecycle),
    ("processor exposes self_update_group", "pub fn self_update_group(" in send and "propose_intent(" in send),
    ("processor exposes accepted cadence count", "pub fn self_update_count(" in send),
    ("Rust test verifies count advances only after exact receipt", "self_update_is_staged_and_cadence_advances_only_after_exact_ds_receipt" in send),
    ("the native operation retains pending commits", "pending_group_commits" in send and "commit_group_pending(" in send),
    ("Android calls the native self-update", ".selfUpdateGroup(accountId, deviceId, nativeGroupId)" in adapter),
    ("Android exposes accepted count", ".selfUpdateCount(accountId, deviceId, nativeGroupId)" in adapter),
    ("codec decodes SelfUpdated kind 4", "4 -> MlsNativeGroupLifecycle.Kind.SelfUpdated" in codec),
    ("native dispatcher consumes SelfUpdate intent", "pub(crate) fn propose_intent(" in lifecycle and "MlsProposalIntent::SelfUpdate" in send),
    ("coordinator dispatches typed Kotlin SelfUpdate intent", "override suspend fun propose(" in coordinator and "intent != MlsProposalIntent.SelfUpdate" in coordinator),
    ("coordinator submits welcomeless DS commit", "welcome = \"\"" in coordinator),
    ("coordinator checks hash receipt before native flush", "receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)" in coordinator and "native.commitGroupChecked(prepared.operationId" in coordinator),
    ("checked-in UniFFI surface has both new methods", "fun `selfUpdateGroup`" in bindings and "fun `selfUpdateCount`" in bindings),
    ("Kotlin test covers the DS-gated lifecycle and count", "selfUpdateUsesWelcomelessDsReceiptAndAdvancesCadenceOnlyAfterNativeCommit" in kotlin_test),
    ("seven-day scheduler is measured from accepted timestamps", "CADENCE_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L" in scheduler and "isDue(state.lastAcceptedAtMillis, now)" in scheduler),
    ("scheduler is triggered on recovered foreground", "selfUpdateDue()" in maintenance and "selfUpdateDue = { get<MlsSelfUpdateCadenceCoordinator>().runDue() }" in data_module),
    ("accepted schedule timestamp is durable, vault-protected, owner-bound, and recorded for erasure", "ProtectedMlsSelfUpdateCadenceStore" in schedule_store and "lastAcceptedAtMillis" in schedule_store and "ownerId" in schedule_store and "recordName(owner, name)" in schedule_store and "ProtectedSecretVault" in schedule_store),
    ("accepted Welcome schedules and immediately attempts rotation after releasing the lifecycle lock", "selfUpdateSchedules.requestImmediate(entry.deviceId, entry.conversationId)" in coordinator and "result.joinedWelcome" in coordinator and "propose(conversationId, MlsProposalIntent.SelfUpdate)" in coordinator and "selfUpdateSchedules.recordSelfUpdateOutcome(" in coordinator),
    ("Kotlin production caller routes the typed intent", "lifecycle.proposeSelfUpdate(" in scheduler and "propose(conversationId, MlsProposalIntent.SelfUpdate)" in coordinator),
    ("user-reported compromise action is wired from Devices UI to durable all-joined-group requests", "RequestImmediateMlsSelfUpdate -> requestImmediateMlsSelfUpdate()" in profile_viewmodel and "center.requestImmediateMlsSelfUpdateForJoinedGroups()" in profile_viewmodel and "selfUpdateRequest?.requestImmediateForJoinedGroups()" in profile_security and "requestImmediateForJoinedGroups(): Boolean" in scheduler and "single<MlsSelfUpdateRequest> { get<MlsSelfUpdateCadenceCoordinator>() }" in data_module and "DevicesAction.RequestImmediateMlsSelfUpdate" in profile_screen and "requestImmediateMlsSelfUpdateForJoinedGroups" in security_center_test),
    ("cadence test covers seven-day edge and immediate trigger", "suspectedCompromiseQueuesAndAttemptsEveryLocallyJoinedGroup" in read(ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceTest.kt") and "suspected compromise requests joined group self-updates" in profile_test.lower() and "foregroundPassSelfUpdatesNeverUpdatedAndSevenDayDueConversationsOnly" in read(ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceTest.kt") and "immediateSecurityTriggerBypassesSevenDayWindowAndKeepsUnlistedGroupsRetryable" in read(ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceTest.kt")),
)
for label, passed in checks:
    if not passed:
        errors.append(label)

if "P04-068 is **CLOSED**" not in page:
    errors.append("evidence page must record closure after acceptance")
if (
    ":core:data:testAndroidHostTest" not in page
    or ":feature:profile:impl:jvmTest" not in page
    or "BUILD SUCCESSFUL in 50s" not in page
    or "139 actionable tasks" not in page
):
    errors.append("evidence page must preserve the owner-supplied Kotlin host-test result without inventing test counts")
if (
    "UPDATED;epoch=2;accepted_updates=1" not in page
    or "SYNCED;epoch=2;accepted_updates=0" not in page
    or "4842d953afaed3c464472d021ed0da417db96e0bf5cb243911b45da34459e135" not in page
):
    errors.append("evidence page must retain the user-supplied two-device changed-authenticator result")
if not re.search(r"^- \[x\] \*\*P04-068", roadmap, re.M):
    errors.append("roadmap must check P04-068 after the recorded acceptance validation")
if not ("zero errors" in page or "no errors" in page) or "dead_code" not in page:
    errors.append("evidence page must distinguish the earlier successful check's warnings from errors")

if errors:
    print("FAIL: P04-068 staged self-update source gate")
    for error in errors:
        print(f"  - {error}")
    sys.exit(1)

print(
    "PASS: staged self-update, foreground cadence, typed native/Kotlin intent callers, and user-supplied "
    "two-device epoch-2 fingerprint proof and owner-supplied Kotlin host-test rerun recorded; P04-068 closed, PCS unclaimed"
)
