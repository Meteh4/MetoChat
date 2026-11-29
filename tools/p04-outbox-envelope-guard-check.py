#!/usr/bin/env python3
"""Structural checks for the same-writer stored MLS envelope preservation guard.

This cannot prove generated Room SQL, authenticated ownership, or ABA protection.
"""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
WRITER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OutboxWriter.kt"
DAO = "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/dao/OutboxDao.kt"
REPOSITORY = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"


def check(root: Path) -> list[str]:
    code = (root / WRITER).read_text()
    code = re.sub(r"/\*.*?\*/|//[^\n]*", "", code, flags=re.S)
    problems = []
    worker = code.split("scope.launch", 1)[-1].split("fun save(", 1)[0]
    if not re.search(r"atomicWriteMutex\.withLock\s*\{.*?is Operation\.Save -> persist\(", worker, re.S):
        problems.append("queued saves are not under the shared writer mutex")
    if not re.search(r"atomicWriteMutex\.withLock\s*\{\s*if \(owner\.userId\.value != operation\.userId \|\| owner\.generation\.value != operation\.generation\)\s*\{\s*return@withLock false\s*\}\s*when \(operation\)", worker):
        problems.append("queued ownership must be checked again after acquiring the writer mutex")
    if not re.search(r"is Operation\.Remove -> removeObserved\(operation\).*?\}\s*true\s*\}", worker, re.S) or "operation.confirmed.complete(result.getOrDefault(false))" not in worker:
        problems.append("confirmed queued save must acknowledge only successful admitted work")
    atomic = code.split("override suspend fun <T> withPreparedAtomicCommit(", 1)[-1].split("override suspend fun writePreparedWithinTransaction(", 1)[0]
    if not re.search(r"atomicWriteMutex\.withLock\s*\{.*?val expected = outbox\.get\(record\.message\.clientId\.value\).*?!preservesStoredMlsEnvelope\(userId, record\.message\.conversationId\.value, record\.delivery, expected\).*?return@withLock null.*?expectedEntity = expected", atomic, re.S):
        problems.append("atomic write admission must guard and carry the inspected row")
    persist = code.split("private suspend fun persist(", 1)[-1].split("private suspend fun replaceObserved(", 1)[0]
    if not re.search(r"val expected = outbox\.get\(record\.message\.clientId\.value\).*?check\(preservesStoredMlsEnvelope\(userId, record\.message\.conversationId\.value, record\.delivery, expected\)\).*?check\(replaceObserved\(record\.toEntity\(userId\), expected\)\)", persist, re.S):
        problems.append("queued persist must guard and compare the inspected row")
    prepared = code.split("override suspend fun writePreparedWithinTransaction(", 1)[-1].split("fun remove(", 1)[0]
    if not re.search(r"replaceObserved\(prepared\.entity, prepared\.expectedEntity\)", prepared):
        problems.append("atomic transaction must compare its inspected row")
    cas = code.split("private suspend fun replaceObserved(", 1)[-1].split("private suspend fun preservesStoredMlsEnvelope(", 1)[0]
    if not re.search(r"expected == null\) return outbox\.insertIfAbsent\(replacement\) >= 0L", cas) or not re.search(r"outbox\.replaceIfUnchanged\(.*?\) == 1", cas, re.S):
        problems.append("conditional insert/update must acknowledge exactly one winner")
    for field in ("ConversationId", "CreatedAtMicros", "ContentJson", "FailureJson", "DeliveryJson"):
        if not re.search(r"expected" + field + r"\s*=\s*expected\.", cas):
            problems.append("missing old-row compare field " + field)
    dao = (root / DAO).read_text()
    if not re.search(r"@Insert\(onConflict = OnConflictStrategy\.IGNORE\)\s*public suspend fun insertIfAbsent", dao):
        problems.append("insert-if-absent is missing")
    if not re.search(r"atomicWriteMutex\.withLock\s*\{.*?is Operation\.Remove -> removeObserved\(operation\)", worker, re.S):
        problems.append("queued removes must use observed-row removal under the writer mutex")
    removal = code.split("private suspend fun removeObserved(", 1)[-1].split("private suspend fun replaceObserved(", 1)[0]
    if not re.search(r"outbox\.get\(operation\.clientId\) \?: return", removal):
        problems.append("remove must inspect the current row")
    if not re.search(r"expected\.conversationId == operation\.conversationId", removal):
        problems.append("remove must match its conversation")
    if not re.search(r"preservesStoredMlsEnvelope\(operation\.userId, operation\.conversationId, operation\.delivery, expected, removing = true\)", removal):
        problems.append("remove must check the captured delivery against the row")
    if not re.search(r"outbox\.deleteIfUnchanged\(.*?\) == 1", removal, re.S):
        problems.append("remove must conditionally delete exactly the inspected row")
    for name in ("clientId", "conversationId", "createdAtMicros", "contentJson", "failureJson", "deliveryJson"):
        if not re.search(r"\b" + name + r"\s*=\s*expected\." + name, removal):
            problems.append("remove does not carry observed field " + name)
    delete_query = dao.split("public suspend fun deleteIfUnchanged(", 1)[0].rsplit("@Query(", 1)[-1]
    for predicate in ("client_id = :clientId", "conversation_id = :conversationId", "created_at_micros = :createdAtMicros", "content_json = :contentJson", "failure_json IS :failureJson", "delivery_json = :deliveryJson"):
        if predicate not in delete_query:
            problems.append("missing delete compare predicate " + predicate)
    query = dao.split("public suspend fun replaceIfUnchanged(", 1)[0].rsplit("@Query(", 1)[-1]
    for predicate in ("client_id = :clientId", "conversation_id = :expectedConversationId", "created_at_micros = :expectedCreatedAtMicros", "content_json = :expectedContentJson", "failure_json IS :expectedFailureJson", "delivery_json = :expectedDeliveryJson"):
        if predicate not in query:
            problems.append("missing SQL compare predicate " + predicate)
    guard = code.split("private suspend fun preservesStoredMlsEnvelope(", 1)[-1].split("private suspend fun read(", 1)[0]
    for pattern, message in (
        (r"if \(existing == null\) return true", "absent-row admission missing"),
        (r"protector\.open\(userId, existing\.clientId, existing\.contentJson\)", "stored payload not opened"),
        (r"is OutboxOpen\.Refused -> return false", "unreadable row not refused"),
        (r"catch \(_: Exception\)\s*\{\s*return false", "undecodable row not refused"),
        (r"existing\.conversationId != conversationId\) return false", "conversation mismatch not refused"),
        (r"delivery\.mlsEnvelope \?: return false", "missing incoming envelope not refused"),
    ):
        if not re.search(pattern, guard):
            problems.append(message)
    if "storedDelivery.mlsEnvelope ?: return !removing || delivery.mlsEnvelope == null" not in guard:
        problems.append("MLS removal must not delete an observed non-MLS row")
    for name in ("expectedGroupId", "expectedEpoch", "expectedMessage", "expectedAuthenticatedData", "expectedTransport", "expectedSerializedGroupState", "expectedClientMessageId", "expectedMessageDigest"):
        if not re.search(r"\b" + name + r"\s*=", guard):
            problems.append("missing exact envelope field " + name)
    if "stored.matches(" not in guard:
        problems.append("missing stored envelope comparison")
    read_all = code.split("suspend fun readAll():", 1)[-1].split("private suspend fun persist(", 1)[0]
    reader = code.split("private suspend fun read(", 1)[-1].split("private suspend fun OutboxStoredPayload.toRecord(", 1)[0]
    if not re.search(r"OutboxOpen\.Legacy -> entity\.toRecord\(\) \?: run\s*\{.*?null\s*\}", reader, re.S):
        problems.append("unreadable legacy rows must be skipped")
    if re.search(r"\boutbox\s*\.\s*(?:delete|deleteConversation|upsert|replaceIfUnchanged)\s*\(", reader + read_all):
        problems.append("read paths must not mutate outbox rows")
    if not re.search(r"suspend fun contains\(clientId: ClientMessageId\): Boolean = outbox\.get\(clientId\.value\) != null", code):
        problems.append("outbox presence must use raw client-id lookup")
    repository = (root / REPOSITORY).read_text()
    if "outbox.remove(store.userId, store.conversationId, clientId, delivery)" not in repository or "outbox.remove(store.userId, store.conversationId, clientId, confirmation)" not in repository:
        problems.append("discard and confirmation must pass their captured deliveries to removal")
    edit_gate = repository.split("private suspend fun isAwaitingDurableDelivery(", 1)[-1].split("private suspend fun resumeOutbox(", 1)[0]
    if not re.search(r"outbox\.contains\(message\.clientId\)", edit_gate) or "readAll(" in edit_gate:
        problems.append("edit gate must count unreadable outbox rows as present")
    return problems


if __name__ == "__main__":
    failures = check(ROOT)
    for failure in failures:
        print("FAIL:", failure)
    print("FAIL" if failures else "PASS", "outbox envelope preservation (structural only)")
    sys.exit(bool(failures))
