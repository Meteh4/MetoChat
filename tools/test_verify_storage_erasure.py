"""Regression tests for the Storage erasure ratchet (no database, no Gradle dependency)."""

import importlib.util
import tempfile
import unittest
import unittest.mock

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
    # The ratchet's rules must not be tested against whichever functions happen to be listed today.
    # These fixtures used to be `public.delete_account`, which worked until P06-036 retired it — at
    # which point every rule-driven test broke for a reason that had nothing to do with the rules. The
    # baseline is therefore patched in, and the real list is asserted separately in LiveRepositoryTest.
    BASELINE = {"public.fixture_two": (2, 1, "P06-000"), "public.fixture_one": (1, 1, "P06-000")}

    def baseline(self):
        return unittest.mock.patch.dict(gate.KNOWN_UNSAFE, self.BASELINE, clear=True)

    def test_new_unsafe_function_fails(self):
        errors = gate.evaluate({"public.brand_new": ("m.sql", 1, 1)})
        self.assertTrue(any("NEW unsafe" in e for e in errors))

    def test_bypass_alone_is_a_finding(self):
        errors = gate.evaluate({"public.sneaky": ("m.sql", 0, 1)})
        self.assertTrue(any("NEW unsafe" in e for e in errors))

    def test_growth_beyond_baseline_fails(self):
        with self.baseline():
            latest = {
                name: ("m.sql", deletes, bypasses)
                for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
            }
            self.assertEqual(gate.evaluate(latest), [])
            latest["public.fixture_two"] = ("m.sql", 3, 1)
            errors = gate.evaluate(latest)
        self.assertTrue(any("grew beyond" in e for e in errors))

    def test_fixed_but_still_listed_fails_so_ratchet_tightens(self):
        with self.baseline():
            latest = {
                name: ("m.sql", deletes, bypasses)
                for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
            }
            latest["public.fixture_two"] = ("m.sql", 0, 0)
            errors = gate.evaluate(latest)
        self.assertTrue(any("now safe but still listed" in e for e in errors))

    def test_missing_baseline_entry_fails(self):
        with self.baseline():
            latest = {
                name: ("m.sql", deletes, bypasses)
                for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
                if name != "public.fixture_one"
            }
            errors = gate.evaluate(latest)
        self.assertTrue(any("no longer defined" in e for e in errors))

    def test_reduction_within_baseline_is_allowed(self):
        with self.baseline():
            latest = {
                name: ("m.sql", deletes, bypasses)
                for name, (deletes, bypasses, _) in gate.KNOWN_UNSAFE.items()
            }
            latest["public.fixture_two"] = ("m.sql", 1, 1)
            self.assertEqual(gate.evaluate(latest), [])


class LiveRepositoryTest(unittest.TestCase):
    # Every file that has ever held the live `retention_run()` definition, in order. Adding to this
    # list is a deliberate review act: a new file redefining retention_run must be read against the
    # containment it inherits, because the (deletes, bypasses) assertion below is what stops the
    # removed direct-SQL Storage sweep from coming back.
    REVIEWED_RETENTION_RUN_FILES = (
        "20261108120000_retention_job.sql",
        "20261110120000_restrict_retention_job.sql",
        "20261129120000_preserve_message_hidden.sql",
        "20270118120300_retention_storage_safety_guard.sql",
        "20270118121500_retention_mark_deletion_candidates.sql",
        "20270118121600_retention_run_log_lifecycle_counts.sql",
        # P03-020 redefined `retention_run` to retire expired KeyPackages. Reviewed before being
        # admitted: the new body differs from `20270118121600` by 9 added lines and 0 removed, so the
        # storage-safety guard from `20270118120300` is intact; the only DELETE it adds is on
        # `public.mls_key_packages` rows via `prune_mls_key_packages()`, and its two mentions of
        # `storage.objects` are comments asserting that no Storage sweep happens here.
        "20270118130200_mls_key_package_pruning.sql",
        # The plaintext migration redefined `retention_run` (24->25). Reviewed: the new
        # body deletes expired `messages`/`message_tombstones` rows only and carries an
        # explicit guard comment that no `storage.objects` DELETE is executed; the
        # contained queue sweep from `20270118120300` is inherited unchanged.
        "20270119120000_plaintext_messaging.sql",
        # P03-023 did not redefine `retention_run`, but the same provenance rule now covers a
        # second retention-adjacent function; see AUDIT-328 for why that file is in the history.
    )

    def test_repository_matches_the_recorded_inc002_inventory(self):
        latest, errors = gate.scan(gate.MIGRATIONS)
        self.assertEqual(errors, [])
        self.assertEqual(gate.evaluate(latest), [])
        unsafe = {n for n, v in latest.items() if v[1] or v[2]}
        self.assertEqual(unsafe, set(gate.KNOWN_UNSAFE))

    def test_p06_036_account_deletion_left_the_ratchet_legitimately(self):
        """The only way an entry leaves the baseline: its latest definition stops matching the pattern.

        P06-036 removed both catalog deletes and the bypass from `delete_account`. The gate refuses to
        let a listed function sit there once it is safe, so the entry had to be removed — this test pins
        both halves, so a future edit cannot quietly re-add the allowance while the function stays clean,
        nor reintroduce the pattern without the entry coming back with a task named.
        """
        self.assertNotIn("public.delete_account", gate.KNOWN_UNSAFE)
        latest, errors = gate.scan(gate.MIGRATIONS)
        self.assertEqual(errors, [])
        filename, deletes, bypasses = latest["public.delete_account"]
        self.assertEqual((deletes, bypasses), (0, 0))
        self.assertEqual(filename, "20270118122100_account_deletion_registry_queue.sql")

    def test_p06_038_dsar_cleanup_left_the_ratchet_legitimately(self):
        """Same rule, same evidence: P06-038 retired the DSAR entry by making the function clean.

        Pinned for the same reason as P06-036 — so the allowance cannot be restored while the function
        stays safe, and so a reintroduction has to bring the entry back with a task named against it.
        """
        self.assertNotIn("public.reconcile_user_data_export_jobs", gate.KNOWN_UNSAFE)
        latest, errors = gate.scan(gate.MIGRATIONS)
        self.assertEqual(errors, [])
        filename, deletes, bypasses = latest["public.reconcile_user_data_export_jobs"]
        self.assertEqual((deletes, bypasses), (0, 0))
        self.assertEqual(filename, "20270118122200_dsar_export_cleanup_registry_queue.sql")

    def test_p06_061_retired_the_last_entry_and_the_baseline_is_empty(self):
        """The end of the ratchet's own history: no function in the repository erases a Storage object.

        This is the strongest form the gate can take, and also the easiest to misread. An empty baseline
        says every SQL path in the repository goes through the queue; it says nothing about bytes having
        been erased, which is the P06-024 worker's job and remains unproven.
        """
        self.assertEqual(gate.KNOWN_UNSAFE, {})
        latest, errors = gate.scan(gate.MIGRATIONS)
        self.assertEqual(errors, [])
        filename, deletes, bypasses = latest["public.purge_expired_link_previews"]
        self.assertEqual((deletes, bypasses), (0, 0))
        self.assertEqual(filename, "20270118122300_link_preview_cleanup_registry_queue.sql")
        unsafe = {name for name, value in latest.items() if value[1] or value[2]}
        self.assertEqual(unsafe, set())

    def test_contained_retention_run_is_not_flagged(self):
        latest, _ = gate.scan(gate.MIGRATIONS)
        filename, deletes, bypasses = latest["public.retention_run"]
        # The security property is unconditional: whichever file holds the live definition, it performs
        # no storage.objects delete and no RLS bypass.
        self.assertEqual((deletes, bypasses), (0, 0))
        # Provenance: only a file that has been read against the containment it inherits may hold the
        # live definition. Anything else is an unreviewed re-introduction of the direct-SQL sweep.
        self.assertIn(filename, self.REVIEWED_RETENTION_RUN_FILES)

    def test_p06_033_worker_counters_are_hard_zero(self):
        """No worker exists, so the queued/erased/failed counters must be literals, never row counts."""
        path = gate.MIGRATIONS / "20270118121600_retention_run_log_lifecycle_counts.sql"
        text = gate.strip_comments(path.read_text(encoding="utf-8"))
        for col in (
            "attachments_queued_for_worker",
            "attachments_physically_deleted",
            "attachments_deletion_failed",
        ):
            assigned = [line.strip().rstrip(",") for line in text.splitlines() if f"{col} =" in line]
            self.assertTrue(assigned, f"{col} is never assigned")
            for line in assigned:
                # The P06-033 acceptance at the source level: a confirmed-erasure column is written
                # from nothing but a literal 0 until P06-024 can write a real Storage API outcome.
                self.assertEqual(line, f"{col} = 0", f"{col} must be a hard zero, got: {line}")
            self.assertIn(f"'{col}', 0", text, f"{col} missing from the returned jsonb")

    def test_p06_033_keeps_the_legacy_row_count_out_of_the_erasure_column(self):
        """The legacy SQL row count and the confirmed-erasure counter stay separate all the way down."""
        sql = gate.strip_comments(
            (gate.MIGRATIONS / "20270118121600_retention_run_log_lifecycle_counts.sql").read_text(
                encoding="utf-8"
            )
        )
        # storage_orphans_deleted is still written from its own variable, and that variable is never
        # reused for the erasure counter.
        self.assertIn("storage_orphans_deleted = v_storage_orphans_deleted", sql)
        self.assertIn("v_storage_orphans_deleted integer := 0", sql)
        self.assertNotIn("attachments_physically_deleted = v_storage_orphans_deleted", sql)
        # Exactly one row count is captured in the whole file, and it feeds tombstones_deleted: the
        # marking counters are read from the marking function's jsonb, never from `get diagnostics`.
        self.assertEqual(sql.count("get diagnostics"), 1)
        self.assertIn("get diagnostics v_tombstones_deleted = row_count", sql)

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
