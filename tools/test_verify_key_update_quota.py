"""Mutation cases for the key-update quota guard (P02-037).

Same bargain as `test_verify_registration_quota.py`: copy the real tree, break one thing, require the predicted
rule to fire and the others to stay quiet. Two of these cases exist because of bugs the guard had when it was
written, and they are kept as tests rather than as apologies:

  - the chain comparison in W2 first stripped *this* box's markers twice, which is a no-op, so it reported a broken
    carry-forward that did not exist;
  - `--report` and the note read their ceiling with a first-match search over the whole function body, which found
    P02-036's 8 and printed it as this box's number. A generated sentence repeating a neighbour's constant is
    exactly what the "numbers are derived, not typed" claim is supposed to prevent.
"""

from __future__ import annotations

import importlib.util
import json
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-key-update-quota.py")
SPEC = importlib.util.spec_from_file_location("verify_key_update_quota", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MIGRATION = Path("supabase/migrations/20270118131300_mls_device_key_update_quota.sql")
PREDECESSOR = Path("supabase/migrations/20270118131200_mls_device_registration_quota.sql")
ANCESTOR = Path("supabase/migrations/20270118130400_mls_refusal_errcodes.sql")
DIAGNOSTICS = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt")
REJECTION = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt")
HARNESS = Path("tools/p02-037-tests/key-update-quota.test.mjs")
PACKAGE = Path("tools/p02-037-tests/package.json")

CLAUSE = """    perform 'p02-037:begin'; -- P02-037: the delta marker; see tools/verify-key-update-quota.py"""


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / "supabase").mkdir(parents=True)
        shutil.copytree(ROOT / "supabase/migrations", self.root / "supabase/migrations")
        for rel in (DIAGNOSTICS, REJECTION):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)
        for rel in (HARNESS, PACKAGE):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)

    # -- helpers -------------------------------------------------------------------------------

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def only(self, rule: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(rule)]

    def migration(self) -> str:
        return (self.root / MIGRATION).read_text(encoding="utf-8")

    def edit(self, path: Path, old: str, new: str = "") -> None:
        target = self.root / path
        text = target.read_text(encoding="utf-8")
        self.assertEqual(text.count(old), 1, f"anchor not unique in {path.name}")
        target.write_text(text.replace(old, new, 1), encoding="utf-8")

    def cut_clause(self) -> tuple[str, str]:
        """Return the marked clause of the fixture migration and remove it from the file."""
        text = self.migration()
        start = text.index(guard.BEGIN)
        start = text.rfind("\n", 0, start) + 1
        stop = text.index(guard.END, start) + len(guard.END)
        stop = text.find("\n", stop) + 1
        if text[stop : stop + 1] == "\n":
            stop += 1
        (self.root / MIGRATION).write_text(text[:start] + text[stop:], encoding="utf-8")
        return text[start:stop], text[start:stop]

    # -- the anchor ----------------------------------------------------------------------------

    def test_the_shipped_tree_passes(self):
        errors, notes = guard.check(ROOT)
        self.assertEqual([], errors, "\n".join(errors))
        self.assertIn("ceiling 4", notes[0])
        self.assertIn("window 24h", notes[0])
        self.assertIn("4 definitions replayed", notes[0])

    def test_report_reads_numbers_from_the_clause_not_the_body(self):
        # The regression: a first-match search over the body finds P02-036's `) >= 8 then` first, and the report
        # then publishes the neighbour's ceiling as this box's. `--report` is what a generated sentence would quote.
        out = subprocess.run(
            ["python3", str(ROOT / "tools/verify-key-update-quota.py"), "--report"],
            capture_output=True, text=True, check=True, cwd=ROOT,
        ).stdout.strip()
        facts = json.loads(out)
        self.assertEqual("4", facts["ceiling"], "the reported ceiling is this box's, not P02-036's")
        self.assertEqual("key_update_quota_exceeded", facts["message"])
        self.assertTrue(facts["carries_p02_036"], "the winning definition still carries the device ceiling")
        self.assertTrue(facts["skips_duplicates"], "a duplicate identity is still exempt from the quota")

    # -- W1 placement ------------------------------------------------------------------------

    def test_the_clause_before_p02_036_is_refused(self):
        clause, _ = self.cut_clause()
        text = self.migration()
        anchor = "    perform 'p02-036:begin';"
        at = text.index(anchor)
        (self.root / MIGRATION).write_text(text[:at] + clause + text[at:], encoding="utf-8")
        errors = self.only("W1")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("the branch split", errors[0])

    def test_the_clause_after_the_insert_is_refused(self):
        clause, _ = self.cut_clause()
        text = self.migration()
        anchor = "        returning id into v_id;"
        self.assertEqual(text.count(anchor), 1)
        at = text.index(anchor) + len(anchor)
        (self.root / MIGRATION).write_text(text[:at] + "\n" + clause.rstrip("\n") + text[at:], encoding="utf-8")
        self.assertTrue(any("the insert" in e for e in self.only("W1")), self.errors())

    def test_a_successor_that_drops_the_clause_is_refused(self):
        (self.root / "supabase/migrations/20270118139998_supersede.sql").write_text(
            "create or replace function public.register_mls_device()\n"
            "returns table (id uuid)\n"
            "language plpgsql\n"
            "as $$\nbegin\n    return query select null::uuid;\nend;\n$$;\n",
            encoding="utf-8",
        )
        errors = self.only("W1")
        self.assertTrue(any("dead SQL" in e and "20270118139998_supersede.sql" in e for e in errors), errors)

    # -- W2 delta ----------------------------------------------------------------------------

    def test_a_silent_extra_change_is_refused(self):
        self.edit(MIGRATION, "     for update;\n")
        errors = self.only("W2")
        self.assertEqual(1, len(errors), errors)
        self.assertIn(PREDECESSOR.name, errors[0])
        self.assertIn("more than the key-update quota", errors[0])

    def test_a_broken_carry_forward_chain_is_refused(self):
        # Edit the *ancestor*, not this file: this box's own delta stays intact (its body still equals 131200's),
        # so only the second comparison — "strip both clauses and you have 130400" — can notice that the chain of
        # carried-forward hardening no longer reaches back. That asymmetry is why the rule exists as two checks.
        self.edit(ANCESTOR, "     for update;\n")
        errors = self.only("W2")
        self.assertEqual(1, len(errors), errors)
        self.assertIn(ANCESTOR.name, errors[0])
        self.assertIn("carried-forward", errors[0])

    def test_clause_helpers_are_empty_safe(self):
        self.assertEqual("", guard.clause_of("begin\n    select 1;\nend;"))
        body = guard.definitions(ROOT)[-1][1]
        clause = guard.clause_of(body)
        self.assertIn("EE033", clause)
        self.assertNotIn("p02-036", clause, "the clause is the span between this box's markers, not the file")

    # -- W3 unmasking ------------------------------------------------------------------------

    def test_a_gate_that_answers_for_a_duplicate_is_refused(self):
        # Delete the `not exists` block that keeps a duplicate identity out of the quota. W1 stays green (the
        # clause is still marked, still in place) and W2 stays green (the delta is still this clause alone), so
        # the only thing that notices is the rule that knows *why* that block is there.
        text = self.migration()
        a = text.index("    ) and not exists (")
        b = text.index("    ) and (", a)
        (self.root / MIGRATION).write_text(text[:a] + "    ) and (" + text[b + len("    ) and (") :], encoding="utf-8")
        errors = self.only("W3")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("EE021", errors[0])
        # and the structural checks are deliberately quiet: this is a semantic hole, not a placement one.
        self.assertEqual([], self.only("W1") + self.only("W2"), self.errors())

    # -- W4 the code and the client ----------------------------------------------------------

    def test_a_second_meaning_for_the_code_is_refused(self):
        self.edit(PREDECESSOR, "raise exception 'device_registration_quota_exceeded' using errcode = 'EE032';",
                  "raise exception 'device_registration_quota_exceeded' using errcode = 'EE033';")
        errors = self.only("W4")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("device_registration_quota_exceeded", errors[0])

    def test_a_renamed_diagnostic_token_is_refused(self):
        self.edit(DIAGNOSTICS, 'KeyUpdateQuotaExceeded("key_update_quota_exceeded")',
                  'KeyUpdateQuotaExceeded("key_rotation_quota")')
        errors = self.only("W4")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("key_rotation_quota", errors[0])

    def test_a_lost_client_mapping_is_refused(self):
        self.edit(REJECTION, "RegisterKeyUpdateQuotaExceeded(\n", "RegisterKeyUpdateQuotaExceededRetired(\n")
        errors = self.only("W4")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("RemoteRefused", errors[0])

    def test_marking_the_ceiling_retryable_is_refused(self):
        self.edit(REJECTION, "MlsFailureCode.KeyUpdateQuotaExceeded,\n        false,",
                  "MlsFailureCode.KeyUpdateQuotaExceeded,\n        true,")
        self.assertEqual(1, len(self.only("W4")), self.errors())
        self.assertIn("retryable=true", self.only("W4")[0])

    # -- W5 the witness ----------------------------------------------------------------------

    def test_a_deleted_acceptance_assertion_is_refused(self):
        self.edit(HARNESS, '  assert.equal(await rowsFor(churn), 5, "five rows, four of them updates, no sixth");\n')
        errors = self.only("W5")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("the ceiling refused without creating a row", errors[0])

    def test_a_harness_no_longer_wired_to_npm_is_refused(self):
        text = (self.root / PACKAGE).read_text(encoding="utf-8")
        (self.root / PACKAGE).write_text(text.replace(HARNESS.name, "other.test.mjs"), encoding="utf-8")
        errors = self.only("W5")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("no longer runs", errors[0])

    def test_the_witness_list_is_not_wishful(self):
        harness = (ROOT / HARNESS).read_text(encoding="utf-8")
        for label, pattern in guard.WITNESS_ASSERTS:
            self.assertTrue(re.search(pattern, harness), f"{label}: pattern matched nothing in the harness")


if __name__ == "__main__":
    unittest.main()
