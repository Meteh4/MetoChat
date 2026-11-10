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

    def test_comment_marker_inside_a_string_literal_is_data_not_a_comment(self):
        # 20270118121100 needs the literal '%/*' to match a wildcard MIME pattern ('image/*'). Before
        # this was handled, that literal opened a block comment that never closed and swallowed the rest
        # of the file, so every function after it went unscanned and the gate reported a body it could
        # not find instead of the truth.
        sql = (
            "create function public.f() returns boolean language plpgsql as $$\n"
            "begin\n"
            "    return exists (select 1 from unnest(array['image/*']) as pattern\n"
            "                    where 'image/png' like replace(pattern, '*', '%'));\n"
            "end;\n"
            "$$;\n"
        )
        stripped = gate.strip_comments(sql)
        self.assertIn("replace(pattern, '*', '%')", stripped)
        self.assertIn("end;", stripped)
        self.assertEqual(gate.function_bodies(sql)[0][0], "public.f")
        self.assertTrue(gate.function_bodies(sql)[0][1].strip())

    def test_doubled_quote_inside_a_literal_does_not_end_it(self):
        sql = "select 'it''s -- still the literal' as x;\nselect 1;\n"
        stripped = gate.strip_comments(sql)
        self.assertIn("select 1;", stripped)
        self.assertIn("-- still the literal", stripped)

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
        # The security property is unconditional: whichever file holds the live definition, it performs
        # no storage.objects delete and no RLS bypass.
        self.assertEqual((deletes, bypasses), (0, 0))
        # Provenance: the live body is P00-032's containment until P06-023 supersedes it, and P06-023
        # must preserve that containment verbatim (it adds only the registry marking step). Any other
        # file redefining retention_run is an unreviewed re-introduction of the sweep and fails here.
        self.assertTrue(
            "retention_storage_safety_guard" in filename
            or "retention_mark_deletion_candidates" in filename,
            filename,
        )

    def test_p06_023_marking_function_is_mark_only(self):
        """P06-023 marks registry lifecycle state; it must not erase, delete or bypass anything."""
        latest, _ = gate.scan(gate.MIGRATIONS)
        name = "public.mark_attachment_deletion_candidates"
        self.assertIn(name, latest)
        _filename, deletes, bypasses = latest[name]
        self.assertEqual((deletes, bypasses), (0, 0))

        path = gate.MIGRATIONS / "20270118121500_retention_mark_deletion_candidates.sql"
        text = path.read_text(encoding="utf-8")

        def body(fn: str) -> str:
            start = text.index(f"create or replace function {fn}")
            open_tag = text.index("$$", start) + 2
            return gate.strip_comments(text[open_tag:text.index("$$", open_tag)])

        marking = body("public.mark_attachment_deletion_candidates")
        retention = body("public.retention_run")

        # The marking function erases nothing: no catalog reference and no DELETE of any kind. Its only
        # write is the eligible transition, guarded so a confirmed deletion can never be re-marked.
        self.assertNotIn("storage.objects", marking)
        self.assertNotIn("delete from", marking.lower())
        self.assertIn("for update", marking.lower())  # ADR 0070 step 3: claim under a row lock
        self.assertIn("set lifecycle_state = 'deletion_eligible'", marking)
        self.assertIn("and deletion_confirmed_at is null", marking)
        # Fail-closed read: a missing, NULL or mistyped knob value cannot enable marking.
        self.assertIn("is distinct from 'true'", marking)
        # Marking stops before the worker: no queue/lease/claim is fabricated here (P06-024/P06-029).
        self.assertNotIn("set lifecycle_state = 'deletion_queued'", marking)
        self.assertNotIn("set lifecycle_state = 'deleted_confirmed'", marking)

        # Retention keeps the P00-032 containment: still no storage.objects access at all. Its only
        # deletes remain the tombstone TTL cleanup carried over verbatim from 20270118120300.
        self.assertNotIn("storage.objects", retention)
        self.assertIn("delete from public.message_tombstones", retention)
        self.assertIn("public.mark_attachment_deletion_candidates()", retention)

        # The knob ships closed, in the executable INSERT (not only in prose).
        self.assertIn("'retention_attachment_marking_enabled', 'false'", gate.strip_comments(text))


class ClientSurfaceTest(unittest.TestCase):
    """P00-104: the same anti-pattern is reachable via PostgREST without writing SQL."""

    VIOLATIONS = (
        'supabase.postgrest.from("objects").delete { }',
        "supabase.postgrest['objects'].delete {}",
        'supabase.postgrest.schema("storage").from("objects")',
        'await rest.delete("objects", { id: "eq.1" })',
        'await client.read("objects", {})',
        'fetch(`${url}/rest/v1/objects?bucket_id=eq.chat-media`)',
        'const TABLE = "storage.objects"',
    )
    BENIGN = (
        'if (paths.isNotEmpty()) bucket.delete(paths)',
        'await rest.delete("device_tokens", { id: `eq.${device.id}` })',
        'supabase.postgrest.from(PROFILES_TABLE)',
        'inFlightUnfurls.delete(normalizedHash)',
        'supabase.storage.from(StorageBuckets.CHAT_MEDIA)',
        'const url = `${supabaseUrl}/storage/v1/object/public/avatars/x.jpg`',
        'entries.remove(entry.topic.name)',
    )

    def test_every_violation_shape_is_detected(self):
        for line in self.VIOLATIONS:
            with self.subTest(line=line):
                self.assertIsNotNone(gate.CATALOG_ACCESS.search(line))

    def test_storage_api_and_unrelated_deletes_are_not_flagged(self):
        for line in self.BENIGN:
            with self.subTest(line=line):
                self.assertIsNone(gate.CATALOG_ACCESS.search(line))

    def test_pattern_contains_no_control_characters(self):
        # Regression: a generator script once turned \b into a literal backspace (0x08),
        # silently disabling one branch while the file looked correct in review.
        for char in gate.CATALOG_ACCESS.pattern:
            self.assertFalse(ord(char) < 32 and char not in "\n\t", repr(char))

    def test_repository_client_surface_is_clean(self):
        self.assertEqual(gate.scan_client_surface(gate.ROOT), [])

    def test_injected_violation_is_reported_with_file_and_line(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "core/data/src/commonMain/kotlin/Probe.kt"
            target.parent.mkdir(parents=True)
            target.write_text(
                'package p\n\nsupabase.postgrest.from("objects").delete {}\n', encoding="utf-8"
            )
            errors = gate.scan_client_surface(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("Probe.kt:3", errors[0])

    def test_test_sources_are_exempt(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "core/data/src/commonTest/kotlin/ProbeTest.kt"
            target.parent.mkdir(parents=True)
            target.write_text('supabase.postgrest.from("objects").delete {}\n', encoding="utf-8")
            self.assertEqual(gate.scan_client_surface(root), [])


if __name__ == "__main__":
    unittest.main()
