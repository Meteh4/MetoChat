#!/usr/bin/env python3
"""Structural checks for the same-writer stored MLS envelope preservation guard.

This cannot prove Room transactions, authenticated storage, or cross-writer exclusion.
"""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
WRITER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OutboxWriter.kt"


def check(root: Path) -> list[str]:
    code = (root / WRITER).read_text()
    code = re.sub(r"/\*.*?\*/|//[^\n]*", "", code, flags=re.S)
    problems = []
    worker = code.split("scope.launch", 1)[-1].split("fun save(", 1)[0]
    if not re.search(r"atomicWriteMutex\.withLock\s*\{.*?is Operation\.Save -> persist\(", worker, re.S):
        problems.append("queued saves are not under the shared writer mutex")
    atomic = code.split("override suspend fun <T> withPreparedAtomicCommit(", 1)[-1].split("override suspend fun writePreparedWithinTransaction(", 1)[0]
    if not re.search(r"atomicWriteMutex\.withLock\s*\{.*?!preservesStoredMlsEnvelope\(userId, record\).*?return@withLock null.*?block\(", atomic, re.S):
        problems.append("atomic write admission is missing the stored-envelope guard")
    persist = code.split("private suspend fun persist(", 1)[-1].split("private suspend fun preservesStoredMlsEnvelope(", 1)[0]
    if not re.search(r"check\(preservesStoredMlsEnvelope\(userId, record\)\).*?outbox\.upsert\(", persist, re.S):
        problems.append("queued persist is missing the stored-envelope guard")
    guard = code.split("private suspend fun preservesStoredMlsEnvelope(", 1)[-1].split("private suspend fun read(", 1)[0]
    for pattern, message in (
        (r"outbox\.get\(record\.message\.clientId\.value\)\s*\?:\s*return true", "stored row lookup missing"),
        (r"protector\.open\(userId, existing\.clientId, existing\.contentJson\)", "stored payload not opened"),
        (r"is OutboxOpen\.Refused -> return false", "unreadable row not refused"),
        (r"catch \(_: Exception\)\s*\{\s*return false", "undecodable row not refused"),
        (r"existing\.conversationId != record\.message\.conversationId\.value\) return false", "conversation mismatch not refused"),
        (r"record\.delivery\.mlsEnvelope \?: return false", "missing incoming envelope not refused"),
    ):
        if not re.search(pattern, guard):
            problems.append(message)
    for name in ("expectedGroupId", "expectedEpoch", "expectedMessage", "expectedAuthenticatedData", "expectedTransport", "expectedSerializedGroupState", "expectedClientMessageId", "expectedMessageDigest"):
        if not re.search(r"\b" + name + r"\s*=", guard):
            problems.append("missing exact envelope field " + name)
    if "stored.matches(" not in guard:
        problems.append("missing stored envelope comparison")
    return problems


if __name__ == "__main__":
    failures = check(ROOT)
    for failure in failures:
        print("FAIL:", failure)
    print("FAIL" if failures else "PASS", "outbox envelope preservation (structural only)")
    sys.exit(bool(failures))
