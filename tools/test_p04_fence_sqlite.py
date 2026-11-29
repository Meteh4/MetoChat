#!/usr/bin/env python3
"""Exercise the unwired fence DAO's actual conditional UPDATE in SQLite, not Room.

The create witness models BEGIN IMMEDIATE, not Room's implementation. It does not establish
process-death durability, encryption, native gating, restore resistance, or cross-device fencing.
"""
import pathlib
import re
import sqlite3
import tempfile
import threading
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
DAO = ROOT / "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/dao/MlsFenceRecordDao.kt"


def replacement_sql():
    text = DAO.read_text()
    block = re.search(r'@Query\(\s*((?:"[^"\n]*"\s*\+?\s*)+),?\s*\)\s*public suspend fun replaceIfUnchanged', text)
    if not block:
        raise AssertionError("could not extract conditional DAO query")
    return "".join(re.findall(r'"([^"\n]*)"', block.group(1)))


SCHEMA = """CREATE TABLE mls_storage_records (
 owner_id TEXT NOT NULL, label TEXT NOT NULL, record_key TEXT NOT NULL,
 item_index INTEGER NOT NULL, schema_generation INTEGER NOT NULL, ciphertext BLOB NOT NULL,
 PRIMARY KEY(owner_id, label, record_key, item_index))"""


def params(expected=b"old", replacement=b"new"):
    return dict(ownerId="owner", label=":fence", recordKey="key", schemaGeneration=2,
                expected=expected, replacement=replacement)


class FenceSqliteTests(unittest.TestCase):
    def test_conditional_update_refuses_other_token_owner_schema_and_extra_item(self):
        with sqlite3.connect(":memory:") as db:
            db.execute(SCHEMA)
            db.execute("INSERT INTO mls_storage_records VALUES(?,?,?,?,?,?)", ("owner", ":fence", "key", 0, 2, b"old"))
            sql = replacement_sql()
            self.assertEqual(0, db.execute(sql, params(expected=b"wrong")).rowcount)
            self.assertEqual(0, db.execute(sql, {**params(), "ownerId": "other"}).rowcount)
            self.assertEqual(0, db.execute(sql, {**params(), "schemaGeneration": 3}).rowcount)
            db.execute("INSERT INTO mls_storage_records VALUES(?,?,?,?,?,?)", ("owner", ":fence", "key", 1, 2, b"extra"))
            self.assertEqual(0, db.execute(sql, params()).rowcount)
            db.execute("DELETE FROM mls_storage_records WHERE item_index=1")
            self.assertEqual(1, db.execute(sql, params()).rowcount)
            self.assertEqual(0, db.execute(sql, params()).rowcount)
            self.assertEqual(b"new", db.execute("SELECT ciphertext FROM mls_storage_records").fetchone()[0])

    def test_two_connections_only_one_compare_exchange_wins(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = str(pathlib.Path(tmp) / "fence.db")
            with sqlite3.connect(path) as db:
                db.execute(SCHEMA)
                db.execute("INSERT INTO mls_storage_records VALUES(?,?,?,?,?,?)", ("owner", ":fence", "key", 0, 2, b"old"))
            barrier = threading.Barrier(2)
            outcomes, errors = [], []

            def change(value):
                try:
                    with sqlite3.connect(path, timeout=10) as db:
                        barrier.wait(timeout=10)
                        outcomes.append(db.execute(replacement_sql(), params(replacement=value)).rowcount)
                except Exception as exc:
                    errors.append(exc)

            threads = [threading.Thread(target=change, args=(v,)) for v in (b"a", b"b")]
            for thread in threads:
                thread.start()
            for thread in threads:
                thread.join(timeout=15)
            self.assertFalse(any(t.is_alive() for t in threads))
            self.assertEqual([], errors)
            self.assertEqual([0, 1], sorted(outcomes))
            with sqlite3.connect(path) as db:
                self.assertIn(db.execute("SELECT ciphertext FROM mls_storage_records").fetchone()[0], (b"a", b"b"))

    def test_two_serialized_creates_check_all_logical_key_rows(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = str(pathlib.Path(tmp) / "fence.db")
            with sqlite3.connect(path) as db:
                db.execute(SCHEMA)
            barrier = threading.Barrier(2)
            outcomes, errors = [], []

            def create(value):
                try:
                    with sqlite3.connect(path, timeout=10, isolation_level=None) as db:
                        barrier.wait(timeout=10)
                        db.execute("BEGIN IMMEDIATE")
                        rows = db.execute("SELECT item_index FROM mls_storage_records WHERE owner_id=? AND label=? AND record_key=?", ("owner", ":fence", "key")).fetchall()
                        if not rows:
                            db.execute("INSERT OR IGNORE INTO mls_storage_records VALUES(?,?,?,?,?,?)", ("owner", ":fence", "key", 0, 2, value))
                        db.execute("COMMIT")
                        outcomes.append(not rows)
                except Exception as exc:
                    errors.append(exc)

            threads = [threading.Thread(target=create, args=(v,)) for v in (b"a", b"b")]
            for thread in threads:
                thread.start()
            for thread in threads:
                thread.join(timeout=15)
            self.assertFalse(any(t.is_alive() for t in threads))
            self.assertEqual([], errors)
            self.assertEqual([False, True], sorted(outcomes))


if __name__ == "__main__":
    unittest.main()
