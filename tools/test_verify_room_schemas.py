"""Regression tests for the Room schema export gate (no Gradle dependency)."""

import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-room-schemas.py")
SPEC = importlib.util.spec_from_file_location("verify_room_schemas", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)


class VerifyRoomSchemasTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp_dir.cleanup)
        self.schemas = Path(self.temp_dir.name)

    def write_schema(self, version, *, embedded_version=None, complete=True):
        path = self.schemas / f"{version}.json"
        bundle = {
            "formatVersion": 1,
            "database": {
                "version": version if embedded_version is None else embedded_version,
                "identityHash": "a" * 32,
                "entities": [
                    {"tableName": "messages", "createSql": "CREATE TABLE messages (id TEXT)"}
                ] if complete else [],
            },
        }
        path.write_text(json.dumps(bundle), encoding="utf-8")
        return path.resolve()

    def test_current_version_requires_schema_export(self):
        self.assertEqual(verifier.current_version("exportSchema = true\nconst val VERSION: Int = 21"), 21)
        with self.assertRaises(ValueError):
            verifier.current_version("exportSchema = false\nconst val VERSION: Int = 21")

    def test_missing_history_is_not_excused_by_a_current_export(self):
        current = self.write_schema(3)
        self.assertEqual(verifier.validate_exports(self.schemas, range(3, 4), {current}), [])
        errors = verifier.validate_exports(self.schemas, range(1, 4), {current})
        self.assertEqual(len(errors), 2)
        self.assertIn("1.json", errors[0])
        self.assertIn("2.json", errors[1])

    def test_bad_schema_and_untracked_export_are_rejected(self):
        self.write_schema(1, embedded_version=2)
        errors = verifier.validate_exports(self.schemas, range(1, 2), set())
        self.assertTrue(any("not tracked" in error for error in errors))
        self.assertTrue(any("database.version must be 1" in error for error in errors))
        broken = self.write_schema(1, complete=False)
        errors = verifier.validate_exports(self.schemas, range(1, 2), {broken})
        self.assertTrue(any("entities are missing" in error for error in errors))

    def test_invalid_json_is_reported_without_crashing(self):
        broken = self.schemas / "1.json"
        broken.write_text("{not a Room export", encoding="utf-8")
        errors = verifier.validate_exports(self.schemas, range(1, 2), {broken.resolve()})
        self.assertEqual(len(errors), 1)
        self.assertIn("Unreadable Room export", errors[0])

    def test_complete_version_history_is_accepted(self):
        tracked = {self.write_schema(version) for version in range(1, 4)}
        self.assertEqual(verifier.validate_exports(self.schemas, range(1, 4), tracked), [])


class UnexpectedExportTest(unittest.TestCase):
    """P00-106: the historical walk only visited 1..VERSION, so extra exports were invisible."""

    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp_dir.cleanup)
        self.schemas = Path(self.temp_dir.name)

    def write(self, name, version=None):
        bundle = {
            "formatVersion": 1,
            "database": {
                "version": int(name.split(".")[0]) if version is None else version,
                "identityHash": "a" * 32,
                "entities": [{"tableName": "t", "createSql": "CREATE TABLE t (id TEXT)"}],
            },
        }
        (self.schemas / name).write_text(json.dumps(bundle), encoding="utf-8")

    def test_version_above_source_is_reported(self):
        self.write("23.json")
        errors = verifier.unexpected_exports(self.schemas, 21)
        self.assertEqual(len(errors), 1)
        self.assertIn("23.json", errors[0])
        self.assertIn("outside the source history 1..21", errors[0])

    def test_in_range_versions_are_not_reported(self):
        for version in (1, 15, 21):
            self.write(f"{version}.json")
        self.assertEqual(verifier.unexpected_exports(self.schemas, 21), [])

    def test_non_numeric_filename_is_reported(self):
        self.write("latest.json", version=21)
        errors = verifier.unexpected_exports(self.schemas, 21)
        self.assertTrue(any("Unrecognised Room export filename" in e for e in errors))

    def test_zero_and_negative_are_out_of_range(self):
        self.write("0.json")
        self.assertEqual(len(verifier.unexpected_exports(self.schemas, 21)), 1)

    def test_missing_directory_is_not_an_error(self):
        absent = self.schemas / "nope"
        self.assertEqual(verifier.unexpected_exports(absent, 21), [])

    def test_current_only_semantics_are_unchanged(self):
        # An extra export must not turn the current-version check red; it is surfaced separately.
        self.write("21.json")
        self.write("23.json")
        tracked = {(self.schemas / "21.json").resolve()}
        self.assertEqual(verifier.validate_exports(self.schemas, range(21, 22), tracked), [])


if __name__ == "__main__":
    unittest.main()
