#!/usr/bin/env python3
"""P04-068 source-shape gate for the staged self-update path.

The gate checks that a self-update is built through OpenMLS's ungated commit_builder API, staged
until an exact Delivery Service receipt, and accompanied by a protected accepted-update counter.
It deliberately does not close P04-068: the 7-day/recovery cadence scheduler, generic crypto-port
intent caller, and two-device epoch_authenticator proof remain explicit acceptance requirements.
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
CODEC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeLifecycle.kt"
BINDINGS = ROOT / "native/mls-core/bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt"
KOTLIN_TEST = ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinatorCatchUpTest.kt"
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
codec = read(CODEC)
bindings = read(BINDINGS)
kotlin_test = read(KOTLIN_TEST)
page = read(PAGE)
roadmap = read(ROADMAP)

checks = (
    ("Rust lifecycle uses public commit_builder", ".commit_builder()" in lifecycle),
    ("self-update forces a path", ".force_self_update(true)" in lifecycle),
    ("queued proposals are not consumed accidentally", ".consume_proposal_store(false)" in lifecycle),
    ("counter is staged with the protected provider", "SELF_UPDATE_CADENCE_LABEL" in lifecycle and "counter.to_be_bytes()" in lifecycle),
    ("processor exposes self_update_group", "pub fn self_update_group(" in send and "prepare_self_update(" in send),
    ("processor exposes accepted cadence count", "pub fn self_update_count(" in send),
    ("Rust test verifies count advances only after exact receipt", "self_update_is_staged_and_cadence_advances_only_after_exact_ds_receipt" in send),
    ("the native operation retains pending commits", "pending_group_commits" in send and "commit_group_pending(" in send),
    ("Android calls the native self-update", ".selfUpdateGroup(accountId, deviceId, nativeGroupId)" in adapter),
    ("Android exposes accepted count", ".selfUpdateCount(accountId, deviceId, nativeGroupId)" in adapter),
    ("codec decodes SelfUpdated kind 4", "4 -> MlsNativeGroupLifecycle.Kind.SelfUpdated" in codec),
    ("coordinator submits welcomeless DS commit", "override suspend fun selfUpdateConversation" in coordinator and 'welcome = ""' in coordinator),
    ("coordinator checks hash receipt before native flush", "receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)" in coordinator and "native.commitGroup(prepared.operationId" in coordinator),
    ("checked-in UniFFI surface has both new methods", "fun `selfUpdateGroup`" in bindings and "fun `selfUpdateCount`" in bindings),
    ("Kotlin test covers the DS-gated lifecycle and count", "selfUpdateUsesWelcomelessDsReceiptAndAdvancesCadenceOnlyAfterNativeCommit" in kotlin_test),
)
for label, passed in checks:
    if not passed:
        errors.append(label)

if "P04-068 remains **OPEN**" not in page:
    errors.append("evidence page must keep P04-068 open")
if "two-device" not in page or "not wired" not in page:
    errors.append("evidence page must disclose outstanding cadence/caller requirements")
if (
    "UPDATED;epoch=2;accepted_updates=1" not in page
    or "SYNCED;epoch=2;accepted_updates=0" not in page
    or "4842d953afaed3c464472d021ed0da417db96e0bf5cb243911b45da34459e135" not in page
):
    errors.append("evidence page must retain the user-supplied two-device changed-authenticator result")
if not re.search(r"^- \[ \] \*\*P04-068", roadmap, re.M):
    errors.append("roadmap must keep P04-068 unchecked")
if not ("zero errors" in page or "no errors" in page) or "dead_code" not in page:
    errors.append("evidence page must distinguish the earlier successful check's warnings from errors")

if errors:
    print("FAIL: P04-068 staged self-update source gate")
    for error in errors:
        print(f"  - {error}")
    sys.exit(1)

print(
    "PASS: staged self-update and user-supplied two-device epoch-2 fingerprint proof recorded; "
    "P04-068 stays open for cadence/recovery scheduling and a production generic-intent caller"
)
