#!/usr/bin/env python3
"""Structural guard for the volatile outgoing local-commit uncertainty barrier.

This checks source shapes only, not Room rollback, durable ownership or cross-process exclusion.
"""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
SENDER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
REPOSITORY = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"


def check(root: Path) -> list[str]:
    sender = (root / SENDER).read_text()
    repo = (root / REPOSITORY).read_text()
    findings = []
    # Strip comments so prose cannot satisfy a code guard.
    sender = re.sub(r"/\*.*?\*/|//[^\n]*", "", sender, flags=re.S)
    repo = re.sub(r"/\*.*?\*/|//[^\n]*", "", repo, flags=re.S)
    if not re.search(r"private var uncertainOutgoingCommit = false", sender):
        findings.append("missing instance-local quarantine")
    prepare = sender.split("suspend fun prepareAndCommit(", 1)[-1].split("private fun hasValidPostFence(", 1)[0]
    if not re.search(r"if \(uncertainOutgoingCommit\)\s*\{\s*return@withLock MlsOutgoingCommitResult.LocalCommitUnknown", prepare):
        findings.append("prepare does not block uncertain instance")
    if not re.search(r"uncertainOutgoingCommit = true\s+candidateNeedsDiscard = false\s+val commitResult = try.*?atomicCommit\.commitOutgoing\(", prepare, re.S):
        findings.append("local boundary not armed before entry or candidate can be discarded")
    if not re.search(r"MlsAtomicCommitResult\.Applied\s*->\s*\{.*?pending\[clientMessageId\] = waiting\s+uncertainOutgoingCommit = false", prepare, re.S):
        findings.append("quarantine not released only after pending handoff")
    armed = prepare.split("uncertainOutgoingCommit = true", 1)[-1].split("currentCoroutineContext().ensureActive()", 1)[0]
    if prepare.count("uncertainOutgoingCommit = false") != 1 or "discardCandidate(" in armed:
        findings.append("local quarantine can clear or discard outside the acknowledged handoff")
    outcome = prepare.split("is MlsAtomicCommitResult.Refused ->", 1)[-1].split("currentCoroutineContext().ensureActive()", 1)[0]
    if outcome.count("MlsOutgoingCommitResult.LocalCommitUnknown") != 2 or "discardCandidate(" in outcome or "uncertainOutgoingCommit = false" in outcome:
        findings.append("non-applied local outcome may discard or unblock")
    submit = sender.split("suspend fun submit(", 1)[-1]
    if not re.search(r"if \(uncertainOutgoingCommit\)\s*\{\s*throw MessagePreparationException\(MessageError\.ConfirmationUnknown\)", submit):
        findings.append("submit does not block uncertain instance")
    if not re.search(r"suspend fun isLocalCommitUncertain\(\): Boolean = mutex\.withLock \{ uncertainOutgoingCommit \}", sender):
        findings.append("repository admission must read quarantine under sender mutex")
    if not re.search(r"private suspend fun runDelivery\(.*?\{\s*if \(mlsOutgoing\?\.isLocalCommitUncertain\(\) == true\) return\s*val initial", repo, re.S):
        findings.append("delivery must check quarantine before its initial writes")
    if not re.search(r"if \(!e2eeState\.isE2ee && attemptedSeal == null\) \{.*?if \(!useMls\) persist\(store, clientId\)", repo, re.S):
        findings.append("MLS must not enqueue the pre-commit stale delivery write")
    arm = re.search(r"MlsOutgoingCommitResult\.LocalCommitUnknown\s*->\s*\{(.*?)\}", repo, re.S)
    if not arm or arm.group(1).strip() != "return":
        findings.append("unknown local result must not persist a stale repository view")
    return findings


if __name__ == "__main__":
    errors = check(ROOT)
    for finding in errors:
        print("FAIL:", finding)
    print("FAIL" if errors else "PASS", "outgoing local commit uncertainty barrier (structural only)")
    sys.exit(bool(errors))
