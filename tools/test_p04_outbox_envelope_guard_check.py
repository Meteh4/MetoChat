"""Mutation witnesses for the same-writer MLS outbox guard."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("guard", ROOT / "tools/p04-outbox-envelope-guard-check.py")
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)


class OutboxGuardTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        for source in (guard.WRITER, guard.DAO, guard.REPOSITORY):
            path = self.root / source
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text((ROOT / source).read_text())

    def mutate(self, old, new):
        path = self.root / guard.WRITER
        text = path.read_text()
        self.assertEqual(1, text.count(old))
        path.write_text(text.replace(old, new))
        self.assertTrue(guard.check(self.root))

    def test_live(self):
        self.assertEqual([], guard.check(self.root))

    def test_queue_guard(self):
        self.mutate("check(preservesStoredMlsEnvelope(userId, record, expected))", "check(true)")

    def test_atomic_guard(self):
        self.mutate("if (!preservesStoredMlsEnvelope(userId, record, expected)) return@withLock null", "if (false) return@withLock null")

    def test_unreadable(self):
        self.mutate("is OutboxOpen.Refused -> return false", "is OutboxOpen.Refused -> return true")

    def test_incoming_absent(self):
        self.mutate("val incoming = record.delivery.mlsEnvelope ?: return false", "val incoming = record.delivery.mlsEnvelope ?: return true")

    def test_route(self):
        self.mutate("existing.conversationId != record.message.conversationId.value", "existing.conversationId == record.message.conversationId.value")

    def test_prepared_snapshot(self):
        self.mutate("replaceObserved(prepared.entity, prepared.expectedEntity)", "replaceObserved(prepared.entity, null)")

    def test_zero_rowid_is_not_treated_as_conflict(self):
        self.mutate("insertIfAbsent(replacement) >= 0L", "insertIfAbsent(replacement) > 0L")

    def test_update_count(self):
        self.mutate(") == 1\n    }", ") > 0\n    }")

    def test_legacy_delete_regression(self):
        self.mutate('log.w { "Keeping a legacy outbox entry this version cannot read" }',
                    'outbox.delete(entity.clientId)')

    def test_presence_must_not_decode(self):
        self.mutate('outbox.get(clientId.value) != null',
                    'readAll().any { it.message.clientId == clientId }')

    def test_edit_gate_must_use_presence(self):
        path = self.root / guard.REPOSITORY
        original = path.read_text()
        old = 'outbox.contains(message.clientId)'
        self.assertEqual(1, original.count(old))
        path.write_text(original.replace(old, 'outbox.readAll().any { it.message.clientId == message.clientId }'))
        self.assertTrue(guard.check(self.root))

    def test_query_predicates(self):
        path = self.root / guard.DAO
        for predicate in ("client_id = :clientId", "conversation_id = :expectedConversationId", "created_at_micros = :expectedCreatedAtMicros", "content_json = :expectedContentJson", "failure_json IS :expectedFailureJson", "delivery_json = :expectedDeliveryJson"):
            with self.subTest(predicate=predicate):
                old = path.read_text()
                # Some simple predicates occur in other queries; mutate only the update annotation.
                marker = "public suspend fun replaceIfUnchanged("
                before, after = old.split(marker, 1)
                begin = before.rfind("@Query(")
                annotation = before[begin:]
                self.assertEqual(1, annotation.count(predicate))
                path.write_text(before[:begin] + annotation.replace(predicate, "1 = 1") + marker + after)
                self.assertTrue(guard.check(self.root))
                path.write_text(old)

    def test_matching_fields(self):
        for name in ("expectedGroupId", "expectedEpoch", "expectedMessage", "expectedAuthenticatedData", "expectedTransport", "expectedSerializedGroupState", "expectedClientMessageId", "expectedMessageDigest"):
            with self.subTest(field=name):
                path = self.root / guard.WRITER
                original = path.read_text()
                needle = name + " ="
                self.assertEqual(1, original.count(needle))
                path.write_text(original.replace(needle, "missingField ="))
                self.assertTrue(guard.check(self.root))
                path.write_text(original)


if __name__ == "__main__":
    unittest.main()
