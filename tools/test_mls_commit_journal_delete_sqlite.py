"""SQLite witness for the journal DAO's actual DELETE; this is not Room/KSP integration."""

import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DAO = ROOT / "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/dao/MlsCommitJournalDao.kt"


def delete_sql():
    text = DAO.read_text(encoding="utf-8")
    match = re.search(r'@Query\(\s*((?:"[^"\n]*"\s*\+?\s*)+),?\s*\)\s*public suspend fun delete\(', text)
    if not match:
        raise AssertionError("journal delete query not found")
    return "".join(re.findall(r'"([^"\n]*)"', match.group(1)))


class JournalDeleteSqliteTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("CREATE TABLE mls_commit_journal (owner_id TEXT, local_device_id TEXT, "
                        "group_id BLOB, canonical_id TEXT, "
                        "PRIMARY KEY(owner_id, local_device_id, group_id, canonical_id))")
        self.db.execute("CREATE TABLE events (canonical_id TEXT)")
        self.db.execute("INSERT INTO mls_commit_journal VALUES (?, ?, ?, ?)",
                        ("owner-a", "device-a", b"\x00\xff", "message-a"))
        self.db.commit()
        self.key = dict(ownerId="owner-a", localDeviceId="device-a", groupId=b"\x00\xff", canonicalId="message-a")

    def test_exact_key_deletes_once(self):
        self.assertEqual(1, self.db.execute(delete_sql(), self.key).rowcount)
        self.assertEqual(0, self.db.execute(delete_sql(), self.key).rowcount)

    def test_every_scope_component_must_match(self):
        for field, value in (("ownerId", "owner-b"), ("localDeviceId", "device-b"),
                             ("groupId", b"\x00\xfe"), ("canonicalId", "message-b")):
            with self.subTest(field=field):
                self.assertEqual(0, self.db.execute(delete_sql(), {**self.key, field: value}).rowcount)
                self.assertEqual(1, self.db.execute("SELECT COUNT(*) FROM mls_commit_journal").fetchone()[0])

    def test_refusal_rolls_back_earlier_writes_in_a_sqlite_transaction(self):
        # This simulates an abort after a zero-row delete; it does not execute Room's transaction code.
        self.db.execute("BEGIN")
        self.db.execute("INSERT INTO events VALUES ('message-b')")
        count = self.db.execute(delete_sql(), {**self.key, "canonicalId": "message-b"}).rowcount
        self.assertEqual(0, count)
        self.db.rollback()
        self.assertEqual(0, self.db.execute("SELECT COUNT(*) FROM events").fetchone()[0])
        self.assertEqual(1, self.db.execute("SELECT COUNT(*) FROM mls_commit_journal").fetchone()[0])


if __name__ == "__main__":
    unittest.main()
