"""Regression tests for the Storage erasure ratchet (no database, no Gradle dependency)."""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-storage-erasure.py")
SPEC = importlib.util.spec_from_file_location("verify_storage_erasure", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(gate)


def body(sql_body: str, name: str = "public.f", tag: str = "$$") -> str:
    return (
        f"create or replace function {name}() returns void language plpgsql as {tag}\n"
        f"begin\n{sql_body}\nend;\n{tag};\n"
    )


class CommentStrippingTest(unittest.TestCase):
    def test_line_comment_mentioning_pattern_is_not_a_finding(self):
        sql = "-- SQL must not delete from storage.objects directly.\nselect 1;"
        self.assertEqual(gate.STORAGE_DELETE.findall(gate.strip_comments(sql)), [])

    def test_nested_block_comments_are_removed(self):
        sql = "/* outer /* delete from storage.objects */ still outer */ select 1;"
        self.assertNotIn("storage.objects", gate.strip_comments(sql))

    def test_executable_statement_survives_stripping(self):
        sql = "-- heading\ndelete from storage.objects o where o.id = 1;"
        self.assertEqual(len(gate.STORAGE_DELETE.findall(gate.strip_comments(sql))), 1)

    def test_newlines_preserved_for_readable_diagnostics(self):
        sql = "a\n-- comment\nb"
        self.assertEqual(gate.strip_comments(sql).count("\n"), 2)


class BodyExtractionTest(unittest.TestCase):
    def test_custom_dollar_tag_is_supported(self):
        sql = body("delete from storage.objects o;", tag="$retention$")
        found = gate.function_bodies(sql)
        self.assertEqual(len(found), 1)
        self.assertEqual(len(gate.STORAGE_DELETE.findall(found[0][1])), 1)

    def test_statement_after_body_is_not_attributed_to_function(self):
        sql = body("select 1;") + "delete from storage.objects o;"
        name, extracted = gate.function_bodies(sql)[0]
        self.assertEqual(name, "public.f")
        self.assertEqual(gate.STORAGE_DELETE.findall(extracted), [])

    def test_two_functions_are_separated(self):
        sql = body("delete from storage.objects o;", "public.a") + body("select 1;", "public.b")
        found = dict(gate.function_bodies(sql))
        self.assertEqual(len(gate.STORAGE_DELETE.findall(found["public.a"])), 1)
        self.assertEqual(gate.STORAGE_DELETE.findall(found["public.b"]), [])

    def test_body_with_internal_comment_does_not_leak(self):
        sql = body("-- delete from storage.objects\nselect 1;")
        extracted = gate.function_bodies(sql)[0][1]
        self.assertEqual(gate.STORAGE_DELETE.findall(extracted), [])


class LatestDefinitionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def write(self, filename: str, sql: str) -> None:
        (self.root / filename).write_text(sql, encoding="utf-8")

    def test_later_safe_redefinition_clears_the_finding(self):
        self.write("20260101000000_a.sql", body("delete from storage.objects o;"))
        self.write("20260102000000_b.sql", body("select 1;"))
        latest, errors = gate.scan(self.root)
        self.assertEqual(errors, [])
        self.assertEqual(latest["public.f"][1], 0)

    def test_later_unsafe_redefinition_reintroduces_the_finding(self):
        self.write("20260101000000_a.sql", body("select 1;"))
        self.write("20260102000000_b.sql", body("delete from storage.objects o;"))
        latest, _ = gate.scan(self.root)
        self.assertEqual(latest["public.f"][1], 1)
        self.assertEqual(latest["public.f"][0], "20260102000000_b.sql")

    def test_empty_directory_is_reported_not_silently_passed(self):
        latest, errors = gate.scan(self.root)
        self.assertEqual(latest, {})
        self.assertTrue(errors)


class RatchetTest(unittest.TestCase):
    def test_new_unsafe_function_fails(self):
        errors = gate.evaluate({"public.brand_new": ("m.sql", 1, 1)})
        self.assertTrue(any("NEW unsafe" in e for e in errors))

    def test_bypass_alone_is_a_finding(self):
        errors = gate.evaluate({"public.sneaky": ("m.sql", 0, 1)})
        self.assertTrue(any("NEW unsafe" in e for e in errors))

    def test_growth_beyond_baseline_fails(self):
        latest = {
            name: ("m.sql", deletes, bypasses)
            for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
        }
        self.assertEqual(gate.evaluate(latest), [])
        latest["public.delete_account"] = ("m.sql", 3, 1)
        errors = gate.evaluate(latest)
        self.assertTrue(any("grew beyond" in e for e in errors))

    def test_fixed_but_still_listed_fails_so_ratchet_tightens(self):
        latest = {
            name: ("m.sql", deletes, bypasses)
            for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
        }
        latest["public.delete_account"] = ("m.sql", 0, 0)
        errors = gate.evaluate(latest)
        self.assertTrue(any("now safe but still listed" in e for e in errors))

    def test_missing_baseline_entry_fails(self):
        latest = {
            name: ("m.sql", deletes, bypasses)
            for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
            if name != "public.delete_account"
        }
        errors = gate.evaluate(latest)
        self.assertTrue(any("no longer defined" in e for e in errors))

    def test_reduction_within_baseline_is_allowed(self):
        latest = {
            name: ("m.sql", deletes, bypasses)
            for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
        }
        latest["public.delete_account"] = ("m.sql", 1, 1)
        self.assertEqual(gate.evaluate(latest), [])


class LiveRepositoryTest(unittest.TestCase):
    def test_repository_matches_the_recorded_inc002_inventory(self):
        latest, errors = gate.scan(gate.MIGRATIONS)
        self.assertEqual(errors, [])
        self.assertEqual(gate.evaluate(latest), [])
        unsafe = {n for n, v in latest.items() if v[1] or v[2]}
        self.assertEqual(unsafe, set(gate.KNOWN_UNSAFE))

    def test_contained_retention_run_is_not_flagged(self):
        latest, _ = gate.scan(gate.MIGRATIONS)
        filename, deletes, bypasses = latest["public.retention_run"]
        self.assertEqual((deletes, bypasses), (0, 0))
        self.assertIn("retention_storage_safety_guard", filename)


if __name__ == "__main__":
    unittest.main()
