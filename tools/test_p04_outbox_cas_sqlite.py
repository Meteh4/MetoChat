"""SQLite witnesses for the extracted outbox CAS SQL; not Room/KSP or vault integration."""
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DAO = ROOT / "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/dao/OutboxDao.kt"


def update_sql():
    text = DAO.read_text()
    before = text.split("public suspend fun replaceIfUnchanged(", 1)[0]
    annotation = before.rsplit("@Query(", 1)[1]
    return "".join(re.findall(r'"([^"\n]*)"', annotation))


def delete_sql():
    text = DAO.read_text()
    before = text.split("public suspend fun deleteIfUnchanged(", 1)[0]
    annotation = before.rsplit("@Query(", 1)[1]
    return "".join(re.findall(r'"([^"\n]*)"', annotation))


def delete_params():
    return dict(clientId="client", conversationId="conversation", createdAtMicros=1,
                contentJson="old", failureJson=None, deliveryJson="old delivery")


def connection():
    db = sqlite3.connect(":memory:")
    db.execute("CREATE TABLE outbox (client_id TEXT PRIMARY KEY, conversation_id TEXT NOT NULL, created_at_micros INTEGER NOT NULL, content_json TEXT NOT NULL, failure_json TEXT, delivery_json TEXT NOT NULL)")
    db.execute("CREATE TABLE group_state (id INTEGER PRIMARY KEY, value TEXT)")
    db.execute("INSERT INTO group_state VALUES (1, 'before')")
    db.commit()
    return db


def params():
    return dict(clientId="client", conversationId="conversation", createdAtMicros=2,
                contentJson="replacement", failureJson=None, deliveryJson="new delivery",
                expectedConversationId="conversation", expectedCreatedAtMicros=1,
                expectedContentJson="old", expectedFailureJson=None, expectedDeliveryJson="old delivery")


def insert_old(db):
    db.execute("INSERT INTO outbox VALUES (?, ?, ?, ?, ?, ?)", ("client", "conversation", 1, "old", None, "old delivery"))
    db.commit()


class OutboxCasSqliteTest(unittest.TestCase):
    def test_exact_match_and_null_safe_failure(self):
        db = connection()
        insert_old(db)
        self.assertEqual(1, db.execute(update_sql(), params()).rowcount)
        self.assertEqual(("replacement", None), db.execute("SELECT content_json, failure_json FROM outbox").fetchone())
        self.assertEqual(0, db.execute(update_sql(), params()).rowcount)

    def test_every_observed_column_and_key_is_required(self):
        changes = {
            "clientId": "other", "expectedConversationId": "other", "expectedCreatedAtMicros": 22,
            "expectedContentJson": "other", "expectedFailureJson": "failure", "expectedDeliveryJson": "other",
        }
        for name, value in changes.items():
            with self.subTest(name=name):
                db = connection(); insert_old(db); p = params(); p[name] = value
                self.assertEqual(0, db.execute(update_sql(), p).rowcount)
                self.assertEqual("old", db.execute("SELECT content_json FROM outbox").fetchone()[0])

    def test_concurrent_observation_cannot_replace_newer_row(self):
        db = connection(); insert_old(db)
        db.execute("UPDATE outbox SET content_json = 'other writer' WHERE client_id = 'client'")
        self.assertEqual(0, db.execute(update_sql(), params()).rowcount)
        self.assertEqual("other writer", db.execute("SELECT content_json FROM outbox").fetchone()[0])

    def test_two_sqlite_connections_reject_stale_update(self):
        with tempfile.TemporaryDirectory() as temp:
            path = str(Path(temp) / "outbox.db")
            first = sqlite3.connect(path)
            first.execute("CREATE TABLE outbox (client_id TEXT PRIMARY KEY, conversation_id TEXT NOT NULL, created_at_micros INTEGER NOT NULL, content_json TEXT NOT NULL, failure_json TEXT, delivery_json TEXT NOT NULL)")
            insert_old(first)
            second = sqlite3.connect(path)
            try:
                observed = first.execute("SELECT content_json FROM outbox WHERE client_id='client'").fetchone()[0]
                self.assertEqual("old", observed)
                second.execute("UPDATE outbox SET content_json = 'newer' WHERE client_id = 'client'")
                second.commit()
                self.assertEqual(0, first.execute(update_sql(), params()).rowcount)
                self.assertEqual("newer", first.execute("SELECT content_json FROM outbox").fetchone()[0])
            finally:
                first.close(); second.close()

    def test_exact_delete_and_null_safe_failure(self):
        db = connection(); insert_old(db)
        self.assertEqual(1, db.execute(delete_sql(), delete_params()).rowcount)
        self.assertEqual(0, db.execute(delete_sql(), delete_params()).rowcount)
        self.assertEqual(0, db.execute("SELECT COUNT(*) FROM outbox").fetchone()[0])

    def test_delete_requires_every_observed_column(self):
        for key, value in (("clientId", "other"), ("conversationId", "other"),
                           ("createdAtMicros", 3), ("contentJson", "other"),
                           ("failureJson", "error"), ("deliveryJson", "other")):
            with self.subTest(key=key):
                db = connection(); insert_old(db); p = delete_params(); p[key] = value
                self.assertEqual(0, db.execute(delete_sql(), p).rowcount)
                self.assertEqual("old", db.execute("SELECT content_json FROM outbox").fetchone()[0])

    def test_two_connections_reject_stale_delete(self):
        with tempfile.TemporaryDirectory() as temp:
            first = sqlite3.connect(str(Path(temp) / "outbox.db"))
            first.execute("CREATE TABLE outbox (client_id TEXT PRIMARY KEY, conversation_id TEXT NOT NULL, created_at_micros INTEGER NOT NULL, content_json TEXT NOT NULL, failure_json TEXT, delivery_json TEXT NOT NULL)")
            insert_old(first); second = sqlite3.connect(str(Path(temp) / "outbox.db"))
            try:
                self.assertEqual("old", first.execute("SELECT content_json FROM outbox").fetchone()[0])
                second.execute("UPDATE outbox SET content_json='newer' WHERE client_id='client'"); second.commit()
                self.assertEqual(0, first.execute(delete_sql(), delete_params()).rowcount)
                self.assertEqual("newer", first.execute("SELECT content_json FROM outbox").fetchone()[0])
            finally:
                first.close(); second.close()

    def test_delete_does_not_detect_aba(self):
        db = connection(); insert_old(db)
        db.execute("UPDATE outbox SET content_json='other' WHERE client_id='client'")
        db.execute("UPDATE outbox SET content_json='old' WHERE client_id='client'")
        self.assertEqual(1, db.execute(delete_sql(), delete_params()).rowcount)

    def test_delete_predicate_mutations_allow_wrong_snapshot(self):
        for predicate, key, value in (
            (" AND conversation_id = :conversationId", "conversationId", "wrong"),
            ("AND created_at_micros = :createdAtMicros ", "createdAtMicros", 99),
            ("AND content_json = :contentJson ", "contentJson", "wrong"),
            ("AND failure_json IS :failureJson ", "failureJson", "wrong"),
            ("AND delivery_json = :deliveryJson", "deliveryJson", "wrong"),
        ):
            with self.subTest(key=key):
                sql = delete_sql(); self.assertEqual(1, sql.count(predicate))
                db = connection(); insert_old(db); p = delete_params(); p[key] = value
                self.assertEqual(1, db.execute(sql.replace(predicate, ""), p).rowcount)

    def test_absent_insert_analogue_does_not_overwrite_winner(self):
        db = connection(); insert_old(db)
        # Room's @Insert(IGNORE) SQL is generated; this is a SQLite analogue, not generated Room SQL.
        result = db.execute("INSERT OR IGNORE INTO outbox VALUES (?, ?, ?, ?, ?, ?)", ("client", "conversation", 3, "stale", None, "stale"))
        self.assertEqual(0, result.rowcount)
        self.assertEqual("old", db.execute("SELECT content_json FROM outbox").fetchone()[0])

    def test_insert_can_produce_zero_rowid(self):
        db = connection()
        db.execute("INSERT INTO outbox(rowid, client_id, conversation_id, created_at_micros, content_json, delivery_json) VALUES (-1, 'other', 'c', 1, 'x', 'd')")
        result = db.execute("INSERT OR IGNORE INTO outbox VALUES ('client', 'c', 1, 'x', NULL, 'd')")
        self.assertEqual(0, result.lastrowid)
        self.assertEqual(1, result.rowcount)

    def test_failed_conditional_write_can_rollback_outer_transaction(self):
        db = connection(); insert_old(db)
        db.execute("BEGIN")
        db.execute("UPDATE group_state SET value = 'after' WHERE id = 1")
        p = params(); p["expectedContentJson"] = "different"
        self.assertEqual(0, db.execute(update_sql(), p).rowcount)
        db.rollback()  # Models the coordinator abort, not actual Room behavior.
        self.assertEqual("before", db.execute("SELECT value FROM group_state").fetchone()[0])

    def test_aba_is_not_detected(self):
        db = connection(); insert_old(db)
        db.execute("UPDATE outbox SET content_json = 'intermediate' WHERE client_id = 'client'")
        db.execute("UPDATE outbox SET content_json = 'old' WHERE client_id = 'client'")
        self.assertEqual(1, db.execute(update_sql(), params()).rowcount)

    def test_predicate_mutations_are_caught_by_corresponding_witness(self):
        sql = update_sql()
        for predicate, key, bad in (
            (" AND conversation_id = :expectedConversationId", "expectedConversationId", "wrong"),
            ("AND created_at_micros = :expectedCreatedAtMicros ", "expectedCreatedAtMicros", 99),
            ("AND content_json = :expectedContentJson ", "expectedContentJson", "wrong"),
            ("AND failure_json IS :expectedFailureJson ", "expectedFailureJson", "wrong"),
            ("AND delivery_json = :expectedDeliveryJson", "expectedDeliveryJson", "wrong"),
        ):
            with self.subTest(predicate=predicate):
                self.assertEqual(1, sql.count(predicate))
                db = connection(); insert_old(db); p = params(); p[key] = bad
                self.assertEqual(1, db.execute(sql.replace(predicate, ""), p).rowcount)


if __name__ == "__main__":
    unittest.main()
