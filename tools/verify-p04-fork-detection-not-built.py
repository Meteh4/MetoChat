#!/usr/bin/env python3
"""P04-058 / P04-059: measure partial echo integration without claiming completion.

ADR 0078 §2 decides a fork-recovery policy: compare epoch state out of band, then
`readd` for a small known divergent set or `reboot` otherwise, stopping after 2 failed
attempts. OpenMLS's `fork-resolution` feature is enabled.

The native echo primitive publishes a signature after a device applies an exact DS-accepted
Commit. A participant-scoped read RPC and locally pinned-key verifier feed one production
comparison call. Same-epoch authenticated disagreement produces an internal fork result, a
protected local incident record, and a Devices-screen warning; ordered catch-up fails closed.
Recovery is confirmation-gated, but both native recovery plans are unavailable before attempt
reservation: readd lacks durable candidate reconciliation, and reboot also lacks an atomic backend
and generation-aware client. Locally originated Commits are already applied and partial/untrusted
evidence remains inconclusive. The DS commit log remains a catch-up stream.

Figures pinned here:
  NATIVE_AUTHENTICATOR_READS       1  - used by the native fingerprint accessor
  NATIVE_FINGERPRINT_EXPORTS       1
  AUTHENTICATOR_PROBE_READS        2  - debug probe plus publication preflight
  AUTHENTICATOR_ECHO_PUBLISHERS   14  - echo publisher declarations/call sites across inbound and local accepted Commit paths
  COMPARATOR_DEFINITIONS           1  - pure logic; not a production call path
  AUTHENTICATOR_ECHO_COMPARISONS   1  - production call to the comparison helper
  FORK_HELPERS                     2  - readd/reboot call sites (orchestration; native executor wired, P04-059)
  COMMIT_LOG_RPC_CALLS             1  - get_mls_group_commit_events, the catch-up read
  STALE_CURSOR_SKIPS               1  - skips a stale event; does NOT surface divergence
  DIVERGENCE_SURFACED              14  - internal fork result/diagnostic branches, not controlled recovery
  DURABLE_INCIDENT_WRITES          1  - persisted by the protected local status store
  INCIDENT_UI_RENDERERS            1  - Devices security screen
  RETRY_BOUND                      4  - fork-recovery attempt limit constant + comparisons
  FORK_FEATURE_ENABLED            1  - Cargo.toml
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE_AUTHENTICATOR_READS = 1
NATIVE_FINGERPRINT_EXPORTS = 1
AUTHENTICATOR_PROBE_READS = 2
CLIENT_AUTHENTICATOR_LITERALS = 0
AUTHENTICATOR_ECHO_PUBLISHERS = 14
COMPARATOR_DEFINITIONS = 1
AUTHENTICATOR_ECHO_COMPARISONS = 1
LOCAL_ACCEPTED_ECHO_CALLS = 6
FORK_HELPERS = 2
COMMIT_LOG_RPC_CALLS = 1
STALE_CURSOR_SKIPS = 1
DIVERGENCE_SURFACED = 14
DURABLE_INCIDENT_WRITES = 1
INCIDENT_UI_RENDERERS = 1
RETRY_BOUND = 4
FORK_FEATURE_ENABLED = 1
NATIVE_SEND = ROOT / "native/mls-core/src/send.rs"
NATIVE_ECHO = ROOT / "native/mls-core/src/group_state_echo.rs"
COORDINATOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"

# `app/` does not exist in this tree. It was in this tuple from the start, which meant
# the scan skipped shared/, androidApp/, desktopApp/ and iosApp/ - four roots holding
# real UI code - and every "0" below rested on a partial read. Root list now matches
# the tree; a missing root is an error, not a silent skip.
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")
APP_SUFFIXES = (".kt", ".java")
TEST_PATH_PARTS = (
    "/src/test/",
    "/src/commonTest/",
    "/src/androidTest/",
    "/src/androidUnitTest/",
    "/src/jvmTest/",
    "/src/iosTest/",
)
DOC_COMMENT = re.compile(r"^\s*(?:\*|//|/\*)")

failures: list[str] = []


def client_files() -> list[pathlib.Path]:
    out: list[pathlib.Path] = []
    for name in CLIENT_ROOTS:
        base = ROOT / name
        if not base.is_dir():
            failures.append(f"client root {name!r} is missing; the measurement is incomplete")
            continue
        for p in base.rglob("*"):
            normalized = f"/{p.as_posix()}/"
            if (
                p.is_file()
                and p.suffix in APP_SUFFIXES
                and not any(part in normalized for part in TEST_PATH_PARTS)
            ):
                out.append(p)
    return out


files = client_files()
if not files:
    failures.append("no client Kotlin sources found; the measurement has nothing to read")
    print("FAIL: P04-058/059 fork detection")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

sources = {p: p.read_text(encoding="utf-8", errors="ignore") for p in files}
combined = "\n".join(sources.values())


# --- 1. fingerprint access exists, but no production echo/compare -------------

native_send = NATIVE_SEND.read_text(encoding="utf-8", errors="ignore") if NATIVE_SEND.is_file() else ""
coordinator = COORDINATOR.read_text(encoding="utf-8", errors="ignore") if COORDINATOR.is_file() else ""
native_reads = len(re.findall(r"\.epoch_authenticator\(\)", native_send))
native_exports = len(re.findall(r"(?m)^\s*pub fn group_epoch_authenticator_fingerprint\(", native_send))
probe_reads = len(re.findall(r"native\.currentEpochAuthenticatorFingerprint\(", coordinator))
if not NATIVE_ECHO.is_file():
    failures.append("native group-state echo primitive is missing")
else:
    native_echo = NATIVE_ECHO.read_text(encoding="utf-8", errors="ignore")
    if not re.search(
        r"echo\.epoch_authenticator_fingerprint\s*!=\s*expected_epoch_authenticator_fingerprint",
        native_echo,
    ):
        failures.append("native echo verification is not bound to the expected authenticator fingerprint")
if not re.search(
    r"pub fn verify_group_state_echo\([\s\S]*?expected_epoch_authenticator_fingerprint:\s*Vec<u8>",
    native_send,
):
    failures.append("native processor verify_group_state_echo omits the expected authenticator fingerprint")
if native_reads != NATIVE_AUTHENTICATOR_READS:
    failures.append(
        f"native epoch_authenticator reads: measured {native_reads}, pins {NATIVE_AUTHENTICATOR_READS}"
    )
if native_exports != NATIVE_FINGERPRINT_EXPORTS:
    failures.append(
        f"native epoch-authenticator fingerprint exports: measured {native_exports}, pins {NATIVE_FINGERPRINT_EXPORTS}"
    )
if probe_reads != AUTHENTICATOR_PROBE_READS:
    failures.append(
        f"debug-probe authenticator reads: measured {probe_reads}, pins {DEBUG_PROBE_READS}"
    )
client_authenticator_literals = len(re.findall(r"\bepoch_authenticator\b", combined))
if client_authenticator_literals != CLIENT_AUTHENTICATOR_LITERALS:
    failures.append(
        f"raw epoch_authenticator names in client sources: measured {client_authenticator_literals}, "
        f"pins {CLIENT_AUTHENTICATOR_LITERALS}; keep raw authenticator material native-only"
    )

echo_publishers = len(re.findall(r"(?i)publish\w*(?:EpochAuthenticator|GroupStateEcho)", combined))
comparator_definitions = len(
    re.findall(r"(?m)^\s*internal\s+object\s+MlsGroupStateEchoComparator\b", combined)
)
if comparator_definitions != COMPARATOR_DEFINITIONS:
    failures.append(
        f"pure echo comparator definitions: measured {comparator_definitions}, pins {COMPARATOR_DEFINITIONS}"
    )
if echo_publishers != AUTHENTICATOR_ECHO_PUBLISHERS:
    failures.append(
        f"authenticator echo publishers: measured {echo_publishers}, pins {AUTHENTICATOR_ECHO_PUBLISHERS}"
    )
echo_comparisons = len(
    re.findall(r"\bMlsGroupStateEchoComparator\s*\.\s*compare\s*\(", combined)
)
if echo_comparisons != AUTHENTICATOR_ECHO_COMPARISONS:
    failures.append(
        f"production echo-comparator calls: measured {echo_comparisons}, pins {AUTHENTICATOR_ECHO_COMPARISONS}"
    )
coordinator_text = sources.get(COORDINATOR, "")
local_echo_references = len(re.findall(r"\bpublishLocallyAcceptedGroupStateEcho\s*\(", coordinator_text))
local_echo_calls = max(0, local_echo_references - 1)  # exclude the helper definition
if local_echo_calls != LOCAL_ACCEPTED_ECHO_CALLS:
    failures.append(
        f"local accepted-Commit echo call sites: measured {local_echo_calls}, pins {LOCAL_ACCEPTED_ECHO_CALLS}"
    )
durable_incident_writes = len(
    re.findall(r"\bselfUpdateSchedules\.recordForkIncident\s*\(", coordinator_text)
)
if durable_incident_writes != DURABLE_INCIDENT_WRITES:
    failures.append(
        f"durable fork-incident writes: measured {durable_incident_writes}, pins {DURABLE_INCIDENT_WRITES}"
    )
ui_path = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt"
ui_text = ui_path.read_text(encoding="utf-8") if ui_path.is_file() else ""
incident_ui_renderers = len(re.findall(r"state\.mlsForkIncidents\.orEmpty\(\)\.forEach", ui_text))
if incident_ui_renderers != INCIDENT_UI_RENDERERS:
    failures.append(
        f"user-facing fork-incident renderers: measured {incident_ui_renderers}, pins {INCIDENT_UI_RENDERERS}"
    )


# Preparation preflight only: a previous positive verdict or unreadable store must stop before
# acknowledgement retry and directory/native preparation. This does not fence submit or prove that
# the best-effort verdict was durably recorded in a previous call.
ensure = coordinator.partition("override suspend fun ensureConversation(")[2].partition("private fun observeDirectoryKeyHistory(")[0]
preflight = "if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock null"
verdict_refusal = ensure.find(preflight)
ack_retry = ensure.find("retryPendingAcknowledgements()")
if not (0 <= verdict_refusal < ack_retry):
    failures.append("outgoing preparation must refuse suspected or unreadable fork verdict before side effects")


# Only the known/unreadable-verdict preflight for these membership paths; absent or failed
# past writes and a divergence detected later in the call remain outside this source-shape pin.
rejected_recovery = coordinator.partition("override suspend fun recoverRejectedCommitAfterUserConfirmation(")[2].partition("override suspend fun propose(")[0]
propose = coordinator.partition("override suspend fun propose(")[2].partition("override suspend fun synchronizeAcceptedEvents(")[0]
for label, body, result in (("rejected-Commit recovery", rejected_recovery, "MlsRejectedCommitRecoveryResult.Refused"), ("self-update proposal", propose, "MlsSelfUpdateProposalResult.Refused")):
    check = f"if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock {result}"
    if not (0 <= body.find(check) < body.find("retryPendingAcknowledgements()")):
        failures.append(f"{label} must refuse suspected or unreadable fork verdict before side effects")


# Scoped preflights, not an atomic cross-process or network fence: checkpoint revalidation
# and previously issued sender capabilities must re-read the fork verdict before new work.
checkpoint = coordinator.partition("override suspend fun validateCommittedLeafSet(")[2].partition("/** Applies one already accepted DS event")[0]
check = "if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock false"
if not (0 <= checkpoint.find(check) < checkpoint.find("native.currentGroupEpoch(")):
    failures.append("leaf checkpoint revalidation must refuse known or unreadable fork verdict before native work")
submit_preflight = coordinator.partition("override suspend fun maySubmitPreparedMessage(")[2].partition("private suspend fun retryPendingAcknowledgements(")[0]
if not all(part in submit_preflight for part in (
    "owner.userId.value != accountId", "currentDevice != deviceId",
    "forkVerdictIsClear(accountId, deviceId, conversationId)",
)):
    failures.append("submit preflight must bind owner/device and refuse known or unreadable fork verdict")
verdict_helper = coordinator.partition("private suspend fun forkVerdictIsClear(")[2].partition("private suspend fun retryPendingAcknowledgements(")[0]
if not (0 <= verdict_helper.find("observedForks.blocks(accountId, deviceId, conversationId)") < verdict_helper.find("suspendRunCatching { suspicions.read(deviceId, conversationId) }.getOrNull() != MlsForkSuspicionRead.None) return false") < verdict_helper.find("suspendRunCatching { selfUpdateSchedules.forkIncidents(deviceId) }.getOrNull()") < verdict_helper.find("incidents?.none { it.conversationId == conversationId } != false")):
    failures.append("fork verdict helper must check observed fork and refuse unreadable store or a known incident")
incoming = coordinator.partition("private suspend fun synchronizeAcceptedEventsLocked(")[2].partition("private suspend fun replenishOwnKeyPackagesLocked(")[0]
join = coordinator.partition("private suspend fun joinAcceptedEventInternal(")[2].partition("private suspend fun publishAcceptedGroupStateEcho(")[0]
if not (0 <= incoming.find("if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return false") < incoming.find("source.loadOrCreateGroupId(")):
    failures.append("incoming catch-up must refuse suspected or unreadable verdict before remote work")
if not (0 <= join.find("if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withContext MlsAcceptedGroupCommitResult.Refused") < join.find("source.loadOrCreateGroupId(")):
    failures.append("direct incoming join must refuse suspected or unreadable verdict before remote work")
barrier_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsObservedForkBarrier.kt"
barrier = barrier_path.read_text(encoding="utf-8") if barrier_path.is_file() else ""
observed_barrier = barrier.partition("internal class MlsUncertainCommitBarrier")[0]
if not all(p in observed_barrier for p in ("keys.size >= capacity", "overflow = true", "overflow || Triple(accountId, deviceId, conversationId) in keys")):
    failures.append("observed fork memory barrier must be bounded and fail closed on overflow")

sender_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
sender = sender_path.read_text(encoding="utf-8") if sender_path.is_file() else ""
submit = sender.partition("suspend fun submit(")[2].partition("private data class SubmissionAuthorization")[0]
if not (0 <= submit.find("native.confirmCommitted(") < submit.find("lifecycle.maySubmitPreparedMessage(") < submit.find("if (!maySubmit)") < submit.find("remote.confirmMlsMessage(") < submit.find("remote.commitMlsMessage(") < submit.find("remote.sendMlsMessage(")):
    failures.append("sender must require verdict preflight after provider confirmation and before network")


# Once a pending Commit has successfully flushed, echo cancellation must not leave the
# already-applied receipt queued for a second native commit. This does not gate divergence.
for label, body in (("rejected-Commit recovery", rejected_recovery), ("self-update proposal", propose)):
    pending_flush = body.partition("val accepted = acceptedPending")[2].partition("if (!synchronizeAcceptedEventsLocked(conversationId))")[0]
    pattern = r"val flushed = native\.commitGroupChecked\(accepted\.operationId, accepted\.epoch, accepted\.commitHash\.copyOf\(\)\).*?uncertainCommits\.finishKnownReceipt\(accountId, deviceId, conversationId\).*?if \(flushed != MlsGroupCommitFlushResult\.Applied\) return@withLifecycleLock.*?(?:val wasRecovery = accepted\.recovery\s*)?(?:val divergent = )?try \{\s*accepted\.conversationId\?\.let \{.*?publishLocallyAcceptedGroupStateEcho\(.*?\}\s*(?:== true\s*)?\} finally \{\s*accepted\.clear\(\)\s*acceptedPending = null\s*\}"
    if not re.search(pattern, pending_flush, re.S):
        failures.append(f"{label} must clear applied pending receipt in finally after echo")


# Recovery must stop on a pending divergent echo and keep acceptance distinct from convergence.
recovery_pending = rejected_recovery.partition("val accepted = acceptedPending")[2].partition("var rejectedCandidate")[0]
if not (0 <= recovery_pending.find("val wasRecovery = accepted.recovery") < recovery_pending.find("val divergent = try") < recovery_pending.find("acceptedPending = null", recovery_pending.find("val divergent = try")) < recovery_pending.find("if (divergent) return@withLifecycleLock MlsRejectedCommitRecoveryResult.DivergentAfterApply(wasRecovery, pending = true)")):
    failures.append("rejected-Commit recovery must stop after pending divergence while retaining acceptance status")
if not re.search(r"val divergent = try\s*\{\s*publishLocallyAcceptedGroupStateEcho\(.*?\} finally \{\s*localHash\.fill\(0\)\s*\}\s*if \(divergent\) MlsRejectedCommitRecoveryResult\.DivergentAfterApply\(recoveryCommitApplied = true\)", rejected_recovery, re.S):
    failures.append("fresh recovery divergence must report applied recovery without reporting convergence")
cadence_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt"
cadence = cadence_path.read_text(encoding="utf-8") if cadence_path.is_file() else ""
recovery_cadence = cadence.partition("is MlsRejectedCommitRecoveryResult.DivergentAfterApply -> {")[2].partition("MlsRejectedCommitRecoveryResult.NoRejectedCommit")[0]
if not all(x in recovery_cadence for x in ("refused++", "if (result.recoveryCommitApplied)", "if (result.pending) schedules.recordPendingAccepted", "else schedules.recordAccepted")):
    failures.append("fork-suspected recovery must count unresolved and retain applied replacement cadence")
if not all(x in rejected_recovery for x in ("if (recoveredPendingCommit)", "MlsRejectedCommitRecoveryResult.RecoveredPending", "MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved")) or not (0 <= rejected_recovery.find("if (recoveredPendingCommit)") < rejected_recovery.find("val rejected = rejectedCandidate")):
    failures.append("pending recovery acceptance must be reported without another replacement")
if not all(x in cadence for x in ("MlsRejectedCommitRecoveryResult.RecoveredPending,", "MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved ->", "schedules.recordPendingAccepted(deviceId, conversationId, now)")):
    failures.append("pending recovery cadence must preserve immediate security marker")


# The temporary quarantine is same-instance only; it is not a durable receipt journal.
for label, body in (("membership", ensure), ("rejected-Commit recovery", rejected_recovery), ("self-update", propose)):
    accepted = body.find("source.acceptGroupCommit(")
    begin = body.rfind("uncertainCommits.begin(accountId, deviceId, conversationId)", 0, accepted)
    local_hash = body.rfind("val localHash =", 0, accepted)
    commit = body.find("native.commitGroupChecked(", accepted)
    pending = body.find("acceptedPending = AcceptedPending(", commit)
    release = body.find("uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)", pending)
    quarantine = body[accepted:body.find("val divergent = try", release)] if accepted >= 0 and release >= 0 else ""
    if not (0 <= local_hash < begin < accepted < commit < pending < release) or "native.discardGroup(" in quarantine or "receipt.receiptId.is" not in quarantine or "localHash.fill(0)\n" not in quarantine:
        failures.append(f"{label} must quarantine unknown accept outcomes and retain exact pending receipt")
    if not re.search(r"if \(committed == MlsGroupCommitFlushResult\.NotStarted\) \{\s*uncertainCommits\.finishKnownReceipt\(accountId, deviceId, conversationId\)\s*\}", body[pending:release + 100]):
        failures.append(f"{label} must quarantine a fresh unknown native flush")
for label, body in (("membership", ensure), ("rejected-Commit recovery", rejected_recovery), ("self-update", propose)):
    pending = body.partition("val accepted = acceptedPending")[2].partition("val divergent = try")[0]
    begin = pending.find("uncertainCommits.begin(accountId, deviceId, conversationId)")
    flush = pending.find("native.commitGroupChecked(", begin)
    release = pending.find("uncertainCommits.finishKnownReceipt(accountId, deviceId, conversationId)", flush)
    if not (0 <= begin < flush < release) or "catch (" in pending[flush:release]:
        failures.append(f"{label} pending flush must retain quarantine on exception or cancellation")
    if not re.search(r"if \(\w+ != MlsGroupCommitFlushResult\.Unknown\) \{\s*uncertainCommits\.finishKnownReceipt\(accountId, deviceId, conversationId\)\s*\}", pending[flush:]):
        failures.append(f"{label} pending unknown native flush must retain quarantine")
checked = sender.partition("suspend fun commitGroupChecked(")[2].partition("/** Discards an unaccepted")[0]
if not re.search(r"if \(commitGroup\(operationId, acceptedEpoch, acceptedCommitHash\)\) \{\s*MlsGroupCommitFlushResult\.Applied\s*\} else \{\s*MlsGroupCommitFlushResult\.Unknown", checked):
    failures.append("legacy Boolean native flush false must map to unknown")
if re.search(r"override\s+suspend\s+fun\s+commitGroupChecked\(", combined):
    failures.append("production checked flush override requires separate proof of non-mutation")
if "uncertainCommits.blocks(accountId, deviceId, conversationId)" not in verdict_helper:
    failures.append("uncertain commit must fence same-instance lifecycle routes")
for label, start, end in (("count", "override suspend fun selfUpdateCountConversation(", "override suspend fun snapshot("),
                          ("debug snapshot", "override suspend fun inspectSnapshot(", "override suspend fun performSelfUpdate(")):
    body = coordinator.partition(start)[2].partition(end)[0]
    if not (0 <= body.find("uncertainCommits.blocks(accountId, deviceId, conversationId)") < body.find("source.loadOrCreateGroupId(")):
        failures.append(f"uncertain commit must fence {label} before group lookup")
if not all(x in barrier for x in ("class MlsUncertainCommitBarrier", "if (keys.size >= capacity)", "overflow = true", "fun finishKnownReceipt(")):
    failures.append("uncertain commit barrier must be bounded and fail closed on overflow")

# A self-update must not submit a new proposal when its just-flushed pending echo diverges.
proposal_pending = propose.partition("val accepted = acceptedPending")[2].partition("if (!synchronizeAcceptedEventsLocked(conversationId))")[0]
if not (0 <= proposal_pending.find("val divergent = try") < proposal_pending.find("acceptedPending = null") < proposal_pending.find("if (divergent) return@withLifecycleLock MlsSelfUpdateProposalResult.DivergentAfterApply(")):
    failures.append("self-update must stop after pending divergence and receipt cleanup")

# Fresh divergence remains distinct from success after an exact accepted native commit.
if not re.search(r"val divergent = try\s*\{\s*publishLocallyAcceptedGroupStateEcho\(.*?\} finally \{\s*localHash.fill\(0\)\s*\}\s*if \(divergent\) MlsSelfUpdateProposalResult\.DivergentAfterApply\(selfUpdateApplied = true\)", propose, re.S):
    failures.append("fresh self-update divergence must report applied but unresolved")
if "selfUpdateApplied = accepted.selfUpdate || accepted.recovery" not in proposal_pending or "selfUpdate = true" not in propose:
    failures.append("pending self-update divergence must preserve applied commit kind")
if cadence.count("lifecycle.proposeSelfUpdate(conversationId)") != 2 or cadence.count("outcome.selfUpdateApplied") != 3:
    failures.append("scheduled and immediate cadence must account only applied self-updates")
if not all(x in cadence for x in ("if (!outcome.selfUpdateApplied)", "outcome.pending", "recordPendingAccepted(deviceId, conversationId, acceptedAtMillis)")):
    failures.append("pending self-update accounting must preserve immediate security markers")
schedule_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceStore.kt"
schedule_store = schedule_path.read_text(encoding="utf-8") if schedule_path.is_file() else ""
pending_store = schedule_store.partition("override suspend fun recordPendingAccepted(")[2].partition("override suspend fun requestImmediate(")[0]
if "current.copy(lastAcceptedAtMillis = acceptedAtMillis)" not in pending_store or "immediate = false" in pending_store:
    failures.append("pending schedule write must retain immediate security marker")
# Identity lookup must not translate coroutine cancellation into a normal refusal.
if re.search(r"(?<!suspend)runCatching\s*\{\s*identity\.deviceInfo\(\)\.deviceId\s*\}", coordinator):
    failures.append("identity lookup must propagate cancellation")

# Fresh post-commit echo cancellation must clear the local receipt hash in both membership paths.
for label, body in (("rejected-Commit recovery", rejected_recovery), ("self-update proposal", propose)):
    if not re.search(r"try \{\s*publishLocallyAcceptedGroupStateEcho\(\s*conversationId = conversationId,.*?event = receipt\.toEchoEvent\(accountId, deviceId\),\s*\)\s*\} finally \{\s*localHash\.fill\(0\)\s*\}", body, re.S):
        failures.append(f"{label} must clear fresh accepted hash on echo cancellation")


# Same-call local divergence fence only for outgoing preparation. The native Commit is already
# applied: pending receipt/hash cleanup must precede refusal (including cancellation), never discard.
pending = ensure.partition("val accepted = acceptedPending")[2].partition("val entries = when")[0]
fresh = ensure.partition("source.acceptGroupCommit(")[2].partition("private fun observeDirectoryKeyHistory(")[0]
helper = coordinator.partition("private suspend fun publishLocallyAcceptedGroupStateEcho(")[2].partition("private fun MlsGroupCommitReceipt.toEchoEvent(")[0]
refusal = "if (divergent) return@withLifecycleLock null"
if not ("} finally {" in pending and "accepted.clear()" in pending and "acceptedPending = null" in pending
        and pending.rfind("acceptedPending = null") < pending.find(refusal)):
    failures.append("pending accepted Commit divergence must refuse after receipt cleanup")
if not re.search(r"val divergent = try\s*\{\s*publishLocallyAcceptedGroupStateEcho\(.*?\} finally \{\s*localHash.fill\(0\)\s*\}\s*if \(divergent\) return@withLifecycleLock null\s*resolveOutgoingConversationLocked\(", fresh, re.S):
    failures.append("fresh accepted Commit divergence must refuse after hash cleanup")
if "return comparison is MlsGroupStateEchoComparison.Divergent" not in helper:
    failures.append("local echo helper must return authenticated divergence")


# A failed clock must not suppress an already computed comparison or skip the separate verdict;
# cancellation-safe wrapping is source-shape coverage, not proof of persistence or real clocks.
compare_echo = coordinator.partition("private suspend fun compareAcceptedGroupStateEcho(")[2].partition("private suspend fun recordLeafJoin(")[0]
if "selfUpdateSchedules.resolveForkIncidents(" in compare_echo:
    failures.append("matching echo must not automatically erase an unresolved fork warning")
clock = "val now = suspendRunCatching { nowMillis() }.getOrNull()?.takeIf { it >= 0L }"
if not (0 <= compare_echo.find("observedForks.remember(accountId, deviceId, conversationId)") < compare_echo.find(clock) < compare_echo.find("when (comparison)") < compare_echo.find("suspicions.record(")):
    failures.append("clock failure must not suppress comparison or skip fork verdict attempt")


# Narrow source-shape guard, not an integration or durability proof: failure of the UI
# incident write must not skip the later independent verdict attempt or hide comparison.
incident_helper_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkIncidentWrite.kt"
incident_helper = incident_helper_path.read_text(encoding="utf-8") if incident_helper_path.is_file() else ""
divergent = coordinator.partition("is MlsGroupStateEchoComparison.Divergent -> {")[2].partition("is MlsGroupStateEchoComparison.Consistent -> {")[0]
incident_guard = divergent.find("recordForkIncidentSafely {")
incident_write = divergent.find("selfUpdateSchedules.recordForkIncident(")
verdict_write = divergent.find("suspicions.record(")
if not (0 <= incident_guard < incident_write < verdict_write) or "suspendRunCatching { write() }.getOrDefault(false)" not in incident_helper:
    failures.append("incident write failure must not skip the separate fork verdict attempt")


# --- 2. the two recovery helpers -------------------------------------------

helper_sites = 0
for text in sources.values():
    for line in text.splitlines():
        if DOC_COMMENT.match(line):
            continue
        if re.search(r"\.(readd|reboot)\s*\(", line):
            helper_sites += 1
if helper_sites != FORK_HELPERS:
    failures.append(
        f"`readd`/`reboot` call sites: measured {helper_sites}, pins {FORK_HELPERS}. "
        "ADR 0078 §2 names these as the recovery procedure."
    )


# Until the respective recovery protocols ship, neither plan may consume the attempt budget
# or be called directly to stage and submit. Pin the coordinator and both native entry guards.
recovery_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt"
recovery_text = recovery_path.read_text(encoding="utf-8") if recovery_path.is_file() else ""
native_section = recovery_text.partition("internal class NativeMlsForkRecoveryExecutor(")[2].partition("internal sealed interface MlsForkRecoveryResult")[0]
# Each key-history observation must rethrow cancellation before its refusal catch.
history_catches = re.findall(
    r"observeDirectoryKeyHistory\(directory\)\s*\} catch \(cancelled: CancellationException\) \{\s*throw cancelled\s*\} catch \(_:\s*Throwable\)", coordinator
)
if len(history_catches) != 2:
    failures.append("checkpoint key-history cancellation must propagate in both routes")

fork_receipt = native_section.partition("source.acceptGroupCommit(")[2].partition("native.commitGroup(")[0]
if "receipt.receiptId.isBlank()" not in fork_receipt:
    failures.append("disabled fork executor must reject blank receipt before native flush")
coordinator_section = recovery_text.partition("internal class MlsForkRecoveryCoordinator(")[2]
if "suspendRunCatching { identity.deviceInfo().deviceId }" not in coordinator_section:
    failures.append("fork recovery identity cancellation must propagate before reservation")
if not re.search(r"override\s+val\s+available:\s*Boolean\s*=\s*false", native_section):
    failures.append("unready native recovery must not report availability")
if not re.search(r"is\s+MlsForkRecoveryPlan\.Readd\s*->\s*false", native_section):
    failures.append("unready native readd plan must remain unavailable until crash-safe reconciliation is implemented")
direct_readd = native_section.partition("override suspend fun readd(")[2].partition("override suspend fun reboot(")[0]
if not re.search(r"if\s*\(\s*!supports\(MlsForkRecoveryPlan\.Readd\(devices\)\)\s*\)\s*return MlsForkRecoveryOutcome\.Failed[\s\S]*?return recover\(", direct_readd):
    failures.append("direct readd entry lost its pre-staging availability guard")
if not re.search(r"MlsForkRecoveryPlan\.Reboot\s*,\s*MlsForkRecoveryPlan\.Stop\s*->\s*false", native_section):
    failures.append("unready native reboot plan must remain unavailable until the atomic protocol is implemented")
direct_reboot = native_section.partition("override suspend fun reboot(")[2].partition("private suspend fun recover(")[0]
if not re.search(r"if\s*\(\s*!supports\(MlsForkRecoveryPlan\.Reboot\)\s*\)\s*return MlsForkRecoveryOutcome\.Failed[\s\S]*?return recover\(", direct_reboot):
    failures.append("direct reboot entry lost its pre-staging availability guard")
reservation = coordinator_section.find("suspicions.reserveRecoveryAttempt(")
check = re.search(r"if\s*\(\s*!executor\.supports\(plan\)\s*\)\s*return@withLock MlsForkRecoveryResult\.Unavailable", coordinator_section)
if not check or reservation < 0 or check.start() >= reservation:
    failures.append("plan availability must be checked before reserving a recovery attempt")
in_flight = coordinator_section.find("if (suspicion.recoveryInFlight) return@withLock MlsForkRecoveryResult.Unavailable")
if in_flight < 0 or reservation < 0 or in_flight >= reservation:
    failures.append("uncertain recovery must block a new reservation")
store_path = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkSuspicionStore.kt"
store_text = store_path.read_text(encoding="utf-8") if store_path.is_file() else ""
if len(re.findall(r"current\.copy\([^\n]*recoveryInFlight\s*=\s*true", store_text)) != 2:
    failures.append("both suspicion stores must reserve the attempt with its in-flight barrier")
if "recoveryInFlight = recoveryInFlight ?: (recoveryAttemptsStarted > 0)" not in store_text:
    failures.append("legacy started attempts must be treated as uncertain")
receipt = native_section.partition("private suspend fun flushStagedForkCommit(")[2].partition("private const val REBOOT_GROUP_ID_BYTES")[0]
submitted = receipt.partition("source.acceptGroupCommit(")[2]
if not submitted or "native.discardGroup(" in submitted or submitted.count("MlsForkRecoveryOutcome.Uncertain") < 3:
    failures.append("post-submit uncertainty must not discard staged recovery")


# --- 3. does any client read the DS commit log? ----------------------------

# The log IS read - but only to catch up. `get_mls_group_commit_events` is a real
# RPC (MlsDeviceDirectorySource.kt:515) and `loadGroupCommitEventPage` calls it. That
# is P03-049's catch-up path: read the log, apply what you missed, advance the cursor.
#
# P04-058 asks for something else: compare the local epoch/confirmation state against
# that log to notice that two devices merged DIFFERENT commits at the same epoch.
# Reading the log to advance is not comparing it to detect a fork.
log_reads = sum(
    1
    for text in sources.values()
    for line in text.splitlines()
    if line.strip().startswith('"get_mls_group_commit_events"')
)
if log_reads != COMMIT_LOG_RPC_CALLS:
    failures.append(
        f"`get_mls_group_commit_events` RPC call sites: measured {log_reads}, "
        f"pins {COMMIT_LOG_RPC_CALLS} (the catch-up path, P03-049)."
    )

# There is exactly one place that compares the local epoch to a log event's claimed
# prior epoch: MlsDeviceLifecycleCoordinator.kt:948. It is a staleness skip inside the
# catch-up loop - a later event in the same page that claims an epoch behind local is
# stepped over so the cursor can advance. The surrounding comment says plainly that
# "advancing this DS cursor does not advance MLS". It never reports a disagreement.
stale_skips = sum(
    1
    for text in sources.values()
    for line in text.splitlines()
    if re.search(r"claimedPriorEpoch\s*[<>]=?\s*localEpoch", line)
)
if stale_skips != STALE_CURSOR_SKIPS:
    failures.append(
        f"stale-cursor skips: measured {stale_skips}, pins {STALE_CURSOR_SKIPS}. "
        "This is the closest thing in the tree to a divergence check; if it grew a "
        "second site, re-read both before trusting this gate."
    )

# The page quotes this line verbatim to argue that it is a skip and not a report, so
# the exact operator is part of the claim. `<=` would mean "an event claiming the
# epoch I already hold is also stale", which is a different (and wrong) rule.
STALE_EXACT = "claimedPriorEpoch < localEpoch"
exact = sum(1 for text in sources.values() for line in text.splitlines() if STALE_EXACT in line)
if exact != 1:
    failures.append(
        f"`{STALE_EXACT}` appears {exact} times; the page quotes it verbatim as the one "
        "staleness skip. If the operator changed, the page is now misquoting the tree."
    )

# Surfacing means a production call path reporting that the local view and DS disagree.
# The pure comparator's verdict type is an unconsumed primitive, so exclude that definition;
# otherwise merely adding a vocabulary would falsely count as reporting a fork.
surfacing_sources = "\n".join(
    text for path, text in sources.items() if path.name != "MlsGroupStateEchoComparison.kt"
)
surfaced = len(re.findall(r"\b(?:Divergen|ForkDetected|EpochMismatch)\w*", surfacing_sources))
if surfaced != DIVERGENCE_SURFACED:
    failures.append(
        f"divergence-surfacing symbols: measured {surfaced}, pins {DIVERGENCE_SURFACED}. "
        "If one exists, P04-058 may be closer than NOT BUILT - re-measure."
    )


# --- 4. the 2-attempt bound ------------------------------------------------

bound_sites = len(re.findall(r"recoveryAttemptsStarted\s*[<>]=|MlsForkRecoveryAttemptLimit\s*=\s*", combined))
if bound_sites != RETRY_BOUND:
    failures.append(
        f"fork-recovery attempt counters: measured {bound_sites}, pins {RETRY_BOUND}. "
        "ADR 0078 §2 stops after 2 failed attempts and never loops."
    )


# --- 5. the capability itself is present -----------------------------------

cargo = ROOT / "native/mls-core/Cargo.toml"
if not cargo.is_file():
    failures.append("native/mls-core/Cargo.toml is missing; cannot check the fork-resolution feature")
else:
    cargo_text = cargo.read_text(encoding="utf-8")
    enabled = 1 if "fork-resolution" in cargo_text else 0
    if enabled != FORK_FEATURE_ENABLED:
        failures.append(
            f"`fork-resolution` feature enabled: measured {enabled}, pins {FORK_FEATURE_ENABLED}. "
            "This is the one part of the ADR that IS in place, and it is what makes the "
            "gap worth writing down: the capability is available and unused."
        )


# --- 6. the runbook must not schedule this as verification work ------------

runbook = ROOT / "docs/qa/p04-manual-device-runbook.md"
if runbook.is_file():
    text = runbook.read_text(encoding="utf-8")
    for box in ("P04-058", "P04-059"):
        m = re.search(rf"`?{box}`?[^|\n]*\|[^|\n]*\|", text)
        if m and "OPEN" not in m.group(0):
            failures.append(
                f"{box} is not classified OPEN in the runbook; partial implementation is not acceptance"
            )


# --- 7. the page must carry the figures it claims --------------------------

PAGE = ROOT / "docs/security/fork-detection-and-recovery-not-built.md"
if not PAGE.is_file():
    failures.append("docs/security/fork-detection-and-recovery-not-built.md is missing")
else:
    page = PAGE.read_text(encoding="utf-8")
    if "MEASURED:" not in page:
        failures.append("the page carries no MEASURED: block")
    for claim in (
        "native authenticator reads = **1**",
        "fingerprint exports = **1**",
        "native authenticator preflight reads = **2**",
        "pure Kotlin comparator definitions = **1**",
        "production echo-comparator calls = **1**",
        "local accepted-Commit echo call sites = **6**",
        "durable incident-record calls = **1**",
        "Devices-screen incident renderers = **1**",
        "internal divergence result/diagnostic symbols = **14**",
        "`readd`/`reboot` call sites = **2**",
    ):
        if claim not in page:
            failures.append(f"the page omits current partial-measurement claim: {claim}")
    # The one figure the page states that this gate can cross-check from another file.
    commit_hash_count = len(
        re.findall(r"accepted_commit_hash", (ROOT / "native/mls-core/src/lifecycle.rs").read_text(encoding="utf-8"))
    ) if (ROOT / "native/mls-core/src/lifecycle.rs").is_file() else -1
    m = re.search(r"`accepted_commit_hash` appears \*\*(\d+)\*\*", page)
    if m is None:
        failures.append("the page no longer states how often `accepted_commit_hash` appears")
    elif int(m.group(1)) != commit_hash_count:
        failures.append(
            f"the page says `accepted_commit_hash` appears {m.group(1)} times, "
            f"lifecycle.rs has {commit_hash_count}"
        )
    # Every box the page is about must be named in its header, which is what tells a
    # reader which boxes they are looking at. Naming them only in the body would let one
    # be dropped from the header while the page still mentioned it obliquely.
    header = re.search(r"^\*\*Boxes:\*\*(.+)$", page, re.M)
    if header is None:
        failures.append("the page has no **Boxes:** line naming what it is about")
    else:
        for box in ("P04-058", "P04-059"):
            if box not in header.group(1):
                failures.append(f"the page's **Boxes:** line does not name {box}")


if failures:
    print("FAIL: P04-058/059 fork detection")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-058/059 remain OPEN / PARTIAL - "
    f"native fingerprint accessor {NATIVE_FINGERPRINT_EXPORTS}, authenticator preflight reads {AUTHENTICATOR_PROBE_READS}, "
    f"echo publish/production compare {AUTHENTICATOR_ECHO_PUBLISHERS}/{AUTHENTICATOR_ECHO_COMPARISONS}, "
    f"local accepted echoes {LOCAL_ACCEPTED_ECHO_CALLS}, durable incidents/UI {DURABLE_INCIDENT_WRITES}/{INCIDENT_UI_RENDERERS}, "
    f"pure comparator definitions {COMPARATOR_DEFINITIONS}, "
    f"readd/reboot {FORK_HELPERS}, commit-log RPC {COMMIT_LOG_RPC_CALLS} (catch-up), "
    f"stale skips {STALE_CURSOR_SKIPS}, divergence surfaced {DIVERGENCE_SURFACED}, "
    f"retry bound {RETRY_BOUND}"
)
