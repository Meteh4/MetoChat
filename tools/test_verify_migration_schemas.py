"""Regression tests for the migration/schema cross-check (no database, no Gradle)."""

import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-migration-schemas.py")
SPEC = importlib.util.spec_from_file_location("verify_migration_schemas", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
checker = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(checker)


def migration(body: str, start: int = 1, end: int = 2) -> str:
    return f"val M: Migration = Migration({start}, {end}) {{ connection ->\n{body}\n}}\n"


def add(table: str, column: str, definition: str = "TEXT") -> str:
    return f'    connection.execSQL("ALTER TABLE `{table}` ADD COLUMN `{column}` {definition}")'


class MigrationSchemaTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.schemas = Path(self.temp.name)

    def write_schema(self, version: int, tables: dict[str, dict[str, dict]]) -> None:
        bundle = {
            "formatVersion": 1,
            "database": {
                "version": version,
                "identityHash": "a" * 32,
                "entities": [
                    {
                        "tableName": name,
                        "createSql": f"CREATE TABLE {name} (id TEXT)",
                        "fields": [dict(columnName=col, **props) for col, props in fields.items()],
                    }
                    for name, fields in tables.items()
                ],
            },
        }
        (self.schemas / f"{version}.json").write_text(json.dumps(bundle), encoding="utf-8")

    def field(self, affinity="TEXT", not_null=False, default=None):
        data = {"affinity": affinity, "notNull": not_null}
        if default is not None:
            data["defaultValue"] = default
        return data

    def run_check(self, source: str):
        return checker.check_pair(checker.migration_bodies(source), self.schemas)

    def base(self):
        self.write_schema(1, {"messages": {"id": self.field()}})

    def test_matching_addition_is_verified(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "note": self.field()}})
        errors, report, columns = self.run_check(migration(add("messages", "note")))
        self.assertEqual(errors, [])
        self.assertEqual(len(report["verified"]), 1)
        self.assertEqual(columns, 1)

    def test_sql_adds_column_absent_from_schema(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field()}})
        errors, _, _ = self.run_check(migration(add("messages", "note")))
        self.assertTrue(any("SQL adds messages.note but schema 2 does not have it" in e for e in errors))

    def test_schema_column_never_added_by_sql_is_reported(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "ghost": self.field()}})
        errors, _, _ = self.run_check(migration(add("messages", "note")))
        self.assertTrue(any("never adds" in e for e in errors))

    def test_affinity_mismatch_is_reported(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "n": self.field("INTEGER")}})
        errors, _, _ = self.run_check(migration(add("messages", "n", "TEXT")))
        self.assertTrue(any("affinity SQL=TEXT schema=INTEGER" in e for e in errors))

    def test_not_null_mismatch_is_reported(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "n": self.field("INTEGER", True, "0")}})
        errors, _, _ = self.run_check(migration(add("messages", "n", "INTEGER DEFAULT 0")))
        self.assertTrue(any("NOT NULL SQL=False schema=True" in e for e in errors))

    def test_default_mismatch_is_reported(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "n": self.field("INTEGER", True, "1")}})
        errors, _, _ = self.run_check(migration(add("messages", "n", "INTEGER NOT NULL DEFAULT 0")))
        self.assertTrue(any("DEFAULT SQL='0' schema='1'" in e for e in errors))

    def test_matching_default_and_not_null_pass(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "n": self.field("INTEGER", True, "0")}})
        errors, _, _ = self.run_check(migration(add("messages", "n", "INTEGER NOT NULL DEFAULT 0")))
        self.assertEqual(errors, [])

    def test_rebuild_is_skipped_not_verified(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field(), "n": self.field()}})
        body = '    connection.execSQL("CREATE TABLE `tmp` (id TEXT)")\n' + add("messages", "n")
        errors, report, _ = self.run_check(migration(body))
        self.assertEqual(errors, [])
        self.assertEqual(report["verified"], [])
        self.assertEqual(len(report["skipped"]), 1)

    def test_missing_export_is_blocked_not_passed(self):
        self.base()  # no schema 2
        errors, report, _ = self.run_check(migration(add("messages", "note")))
        self.assertEqual(errors, [])
        self.assertEqual(report["verified"], [])
        self.assertEqual(len(report["blocked"]), 1)
        self.assertIn("2.json", report["blocked"][0])

    def test_dropped_column_in_alter_only_migration_is_reported(self):
        self.write_schema(1, {"messages": {"id": self.field(), "old": self.field()}})
        self.write_schema(2, {"messages": {"id": self.field()}})
        errors, _, _ = self.run_check(migration(""))
        self.assertTrue(any("drops messages column(s)" in e for e in errors))

    def test_new_table_in_alter_only_migration_is_reported(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field()}, "extra": {"id": self.field()}})
        errors, _, _ = self.run_check(migration(""))
        self.assertTrue(any("adds table(s)" in e for e in errors))

    def test_non_incremental_version_pair_is_reported(self):
        errors, _, _ = self.run_check(migration(add("messages", "n"), start=1, end=3))
        self.assertTrue(any("does not advance by exactly one" in e for e in errors))

    def test_unparseable_add_column_is_reported_not_dropped(self):
        self.base()
        self.write_schema(2, {"messages": {"id": self.field()}})
        body = '    connection.execSQL("ALTER TABLE messages ADD COLUMN")'
        errors, _, _ = self.run_check(migration(body))
        self.assertTrue(any("not understood by this check" in e for e in errors))


class ParsingTest(unittest.TestCase):
    def test_comment_mentioning_sql_is_ignored(self):
        source = (
            "// ALTER TABLE `messages` ADD COLUMN `fake` TEXT\n"
            + migration(add("messages", "real"))
        )
        bodies = checker.migration_bodies(source)
        columns, errors = checker.declared_columns(bodies[(1, 2)])
        self.assertEqual(errors, [])
        self.assertEqual(list(columns), [("messages", "real")])

    def test_block_comment_is_ignored(self):
        source = "/* Migration(9, 10) { } */\n" + migration(add("messages", "real"))
        self.assertEqual(list(checker.migration_bodies(source)), [(1, 2)])

    def test_all_array_does_not_extend_last_body(self):
        source = migration(add("messages", "a")) + 'val ALL = arrayOf(M)\n' + add("other", "b")
        bodies = checker.migration_bodies(source)
        columns, _ = checker.declared_columns(bodies[(1, 2)])
        self.assertEqual(list(columns), [("messages", "a")])

    def test_quoted_default_is_normalised(self):
        self.assertEqual(checker.normalise_default("'0'"), "0")
        self.assertEqual(checker.normalise_default("0,"), "0")
        self.assertIsNone(checker.normalise_default(None))

    def test_patterns_contain_no_control_characters(self):
        for regex in (checker.MIGRATION_START, checker.REBUILD, checker.ADD_COLUMN, checker.DEFAULT_VALUE):
            for char in regex.pattern:
                self.assertFalse(ord(char) < 32 and char not in "\n\t", repr(char))


class LiveRepositoryTest(unittest.TestCase):
    def test_repository_cross_check_passes_with_declared_gaps(self):
        bodies = checker.migration_bodies(checker.MIGRATIONS.read_text(encoding="utf-8"))
        errors, report, columns = checker.check_pair(bodies, checker.SCHEMA_ROOT)
        self.assertEqual(errors, [])
        self.assertEqual(len(report["verified"]), 13)
        self.assertEqual(columns, 29)
        # Rebuilds include the P03 21->22, 22->23, 23->24 migrations in addition to the
        # earlier five rebuilds and the plaintext 24->25 rebuild; they are deliberately
        # reported as skipped rather than treated as verified by the column-delta checker.
        self.assertEqual(len(report["skipped"]), 9)
        # Blocked by the missing 15.json (P00-107). Not silently treated as verified.
        self.assertEqual(len(report["blocked"]), 2)
        self.assertTrue(all("15.json" in entry for entry in report["blocked"]))


if __name__ == "__main__":
    unittest.main()
