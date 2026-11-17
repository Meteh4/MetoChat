"""Mutation cases for the registration-quota guard (P02-036).

The behaviour under test lives in SQL and is witnessed by `tools/p02-036-tests/` against a real Postgres. This file
tests the *guard*, and it does so the same way the directory-trust suite does: copy the real tree, change exactly
one thing, and require the predicted rule to fire. Synthetic fixtures would prove less here — the guard's whole
job is to notice that the winning definition of `register_mls_device` is not the one carrying the gate, and that
only depends on real file order across real migrations.

Two rules are hard to trigger honestly, and both are covered on purpose:

  - Q2 (the delta is quota-only) must fire when a quota edit silently changes something else in the function. The
    case below deletes `for update` from the challenge read: the gate stays put, so Q1 stays quiet, and only the
    byte comparison notices that the concurrency contract moved.
  - Q5 (the witness is still a witness) must fire when an acceptance assertion is deleted while the run still
    passes. That is the failure mode this family exists for, so one case deletes an `assert` and another deletes
    the harness from `npm test`'s reach.
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-registration-quota.py")
SPEC = importlib.util.spec_from_file_location("verify_registration_quota", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MIGRATION = Path("supabase/migrations/20270118131200_mls_device_registration_quota.sql")
PRIOR = Path("supabase/migrations/20270118130400_mls_refusal_errcodes.sql")
DIAGNOSTICS = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt")
REJECTION = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt")
HARNESS = Path("tools/p02-036-tests/registration-quota.test.mjs")
PACKAGE = Path("tools/p02-036-tests/package.json")

GATE_BEGIN = "perform 'p02-036:begin';"
GATE_END = "perform 'p02-036:end';"


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        for rel in (MIGRATION, PRIOR, DIAGNOSTICS, REJECTION, HARNESS, PACKAGE):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)
        # The guard walks `supabase/migrations/` in file order, so the fixture needs the whole history that
        # defines this function — otherwise "a later file superseded it" cannot be reproduced at all.
        shutil.copytree(
            ROOT / "supabase/migrations",
            self.root / "supabase/migrations",
            dirs_exist_ok=True,
        )

    # -- helpers -------------------------------------------------------------------------------

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def migration(self) -> str:
        return (self.root / MIGRATION).read_text(encoding="utf-8")

    def write_migration(self, text: str) -> None:
        self.assertNotEqual(text, self.migration(), "the mutation changed nothing, so it proves nothing")
        (self.root / MIGRATION).write_text(text, encoding="utf-8")

    def edit(self, path: Path, old: str, new: str = "") -> None:
        target = self.root / path
        text = target.read_text(encoding="utf-8")
        self.assertEqual(text.count(old), 1, f"anchor not unique in {path.name}")
        target.write_text(text.replace(old, new, 1), encoding="utf-8")

    def move_gate(self, anchor: str) -> None:
        """Relocate the whole marked clause to just after `anchor`, markers included."""
        text = self.migration()
        start = text.index(GATE_BEGIN)
        start = text.rfind("\n", 0, start) + 1
        end = text.index(GATE_END, start) + len(GATE_END)
        end = text.find("\n", end) + 1
        clause = text[start:end]
        text = text[:start] + text[end:]
        self.assertEqual(text.count(anchor), 1)
        at = text.index(anchor) + len(anchor)
        self.write_migration(text[:at] + "\n" + clause.rstrip("\n") + text[at:])

    def only(self, rule: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(rule)]

    # -- the anchor ----------------------------------------------------------------------------

    def test_the_shipped_tree_passes(self):
        errors, notes = guard.check(ROOT)
        self.assertEqual([], errors, "\n".join(errors))
        self.assertEqual(1, len(notes))
        self.assertIn("window 24h", notes[0])
        self.assertIn("ceiling 8", notes[0])
        # The note is a measurement, not a constant: it says which file owns the definition right now.
        self.assertIn(MIGRATION.name, notes[0])
        self.assertIn(
            f"{len(guard.definitions(ROOT))} definitions of public.{guard.RPC} replayed",
            notes[0],
            "the note states how many definitions the replay found, so the reader can see the chain growing",
        )

    def test_the_chain_has_grown_and_the_clause_rode_along(self):
        # The property that mattered when this guard was written was "my file is the winning definition", and
        # P02-037 falsified it honestly: `20270118131300` re-creates the function with P02-036's clause carried
        # forward verbatim. So the durable claims are the two below — this file is in the chain, and the *last*
        # definition still contains the clause — while "last == mine" was a snapshot that had to expire.
        found = guard.definitions(ROOT)
        names = [name for name, _b in found]
        self.assertIn(MIGRATION.name, names)
        self.assertNotEqual(MIGRATION.name, names[-1], "the fixture expects a successor to exist")
        self.assertIn(guard.BEGIN, found[-1][1])
        self.assertIn(guard.END, found[-1][1])
        self.assertEqual(4, len(found), "123900, 130400, 131200, 131300 — update this if a fifth replaces it")

    # -- Q1 position -------------------------------------------------------------------------

    def test_gate_after_the_row_lock_is_refused(self):
        self.move_gate("     for update;")
        errors = self.only("Q1")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("the challenge row lock", errors[0])

    def test_gate_after_the_insert_is_refused(self):
        self.move_gate("        returning id into v_id;")
        errors = self.only("Q1")
        # Past the insert is also past the lock, and both are worth naming: one is a wasted row lock, the other is
        # the row the acceptance forbids. A gate that lands after both has to say so twice.
        self.assertEqual(2, len(errors), errors)
        self.assertIn("the insert", errors[1])
        self.assertIn("the challenge row lock", errors[0])

    def test_moving_the_gate_also_breaks_the_delta_claim(self):
        # Not a quirk to engineer away, and recorded as a case so it stays a decision. The delta rule compares whole
        # function bodies byte for byte, and a relocation changes the blank lines around the clause, so a moved
        # gate trips Q2 as well as Q1. The alternative — a comparison that forgives spacing — would also forgive a
        # rewritten line, which is the thing the header actually promises against.
        self.move_gate("     for update;")
        self.assertEqual(1, len(self.only("Q2")), self.errors())
        self.assertIn("more than the quota", self.only("Q2")[0])

    def test_a_superseding_definition_loses_the_gate(self):
        # The exact trap this repository has hit before: adding the gate to an *earlier* file, where a later
        # `create or replace` drops it on the floor.
        (self.root / "supabase/migrations/20270118139999_supersede.sql").write_text(
            "create or replace function public.register_mls_device()\n"
            "returns table (id uuid)\n"
            "language plpgsql\n"
            "as $$\n"
            "begin\n"
            "    return query select null::uuid;\n"
            "end;\n"
            "$$;\n",
            encoding="utf-8",
        )
        errors = self.only("Q1")
        self.assertTrue(any("dead SQL" in e and "20270118139999_supersede.sql" in e for e in errors), errors)
        # Exactly one, not two: a body without the marker is reported once and the position/raise checks are
        # skipped for it, because complaining about the placement of a clause that is not there is noise. The
        # *other* definition checked here — this file's own — still carries the clause correctly and stays quiet,
        # which is the point of splitting the report by label.
        self.assertEqual(1, len(errors), errors)

    # -- Q2 the delta ------------------------------------------------------------------------

    def test_a_silent_extra_change_in_the_function_is_refused(self):
        self.edit(MIGRATION, "     for update;\n")
        errors = self.only("Q2")
        self.assertEqual(1, len(errors), errors)
        self.assertIn(PRIOR.name, errors[0])
        self.assertIn("more than the quota", errors[0])

    def test_strip_clause_deletes_the_clause_and_nothing_else(self):
        # Measured on the pair Q2 itself uses — this file against the definition it replaced — because the last
        # two entries in the history are no longer that pair.
        defs = guard.definitions(ROOT)
        at = next(i for i, (name, _b) in enumerate(defs) if name == MIGRATION.name)
        stripped = guard.strip_clause(defs[at][1])
        self.assertNotIn("p02-036", stripped)
        self.assertEqual(defs[at - 1][1], stripped)
        self.assertIn("for update", stripped, "the comparison is of whole function bodies, not of the gate alone")

    def test_the_delta_comparison_is_literal_not_normalised(self):
        # Re-indent one line *outside* the clause and Q2 must fire: the rule being certified is "this file changed
        # nothing but the quota", and a comparison that forgave whitespace could not tell that from a rewrite.
        self.edit(MIGRATION, "    select id, expires_at into v_challenge_id, v_expires",
                  "   select id, expires_at into v_challenge_id, v_expires")
        self.assertEqual([], self.only("Q1"), "the gate did not move, so Q1 has no business firing")
        errors = self.only("Q2")
        self.assertEqual(1, len(errors), errors)

    def test_an_unclosed_marker_refuses_to_guess(self):
        self.edit(MIGRATION, GATE_END + "\n")
        with self.assertRaises(SystemExit) as caught:
            self.errors()
        self.assertIn("never closes", str(caught.exception))

    # -- Q3 the code -------------------------------------------------------------------------

    def test_reusing_the_code_in_another_function_is_refused(self):
        self.edit(PRIOR, "raise exception 'EE017 challenge_consumed' using errcode = 'EE017';",
                  "raise exception 'challenge_consumed' using errcode = 'EE032';")
        errors = self.only("Q3")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("challenge_consumed", errors[0], "the second meaning is named in the failure")

    def test_the_sql_message_and_the_kotlin_token_must_stay_paired(self):
        self.edit(MIGRATION, "raise exception 'device_registration_quota_exceeded'",
                  "raise exception 'too_many_devices_try_later'")
        errors = self.errors()
        self.assertTrue(any("Q3" in e and "too_many_devices_try_later" in e for e in errors), errors)
        self.assertTrue(any("Q1" in e and "client map is keyed" in e for e in errors), errors)

    def test_a_renamed_diagnostic_token_is_refused(self):
        self.edit(DIAGNOSTICS, 'DeviceRegistrationQuotaExceeded("device_registration_quota_exceeded")',
                  'DeviceRegistrationQuotaExceeded("device_enrollment_quota")')
        errors = self.only("Q3")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("they drifted", errors[0])

    def test_a_missing_diagnostic_token_is_refused(self):
        self.edit(DIAGNOSTICS, '    DeviceRegistrationQuotaExceeded("device_registration_quota_exceeded"),\n')
        self.assertIn("Q4", " ".join(self.errors()))

    # -- Q4 the client -----------------------------------------------------------------------

    def test_a_lost_client_mapping_is_refused(self):
        self.edit(REJECTION, "RegisterQuotaExceeded(\n", "RegisterQuotaExceededRetired(\n")
        errors = self.only("Q4")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("RemoteRefused", errors[0])

    def test_marking_the_ceiling_retryable_is_refused(self):
        self.edit(REJECTION, "MlsFailureCode.DeviceRegistrationQuotaExceeded,\n        false,",
                  "MlsFailureCode.DeviceRegistrationQuotaExceeded,\n        true,")
        errors = self.only("Q4")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("24-hour", errors[0])

    # -- Q5 the witness ----------------------------------------------------------------------

    def test_a_deleted_acceptance_assertion_is_refused(self):
        self.edit(HARNESS, 'assert.equal(await countFor(alice), QUOTA, "the refusal created no row')
        errors = self.only("Q5")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("the ninth attempt created no row", errors[0])

    def test_a_harness_no_longer_wired_to_npm_is_refused(self):
        text = (self.root / PACKAGE).read_text(encoding="utf-8")
        self.assertIn(HARNESS.name, text)
        (self.root / PACKAGE).write_text(
            re.sub(r"registration-quota\.test\.mjs", "something-else.test.mjs", text), encoding="utf-8"
        )
        errors = self.only("Q5")
        self.assertEqual(1, len(errors), errors)
        self.assertIn("no longer runs", errors[0])

    def test_the_witness_list_is_not_wishful(self):
        # Every pattern in WITNESS_ASSERTS must match the real harness, or the guard is certifying a regex.
        harness = (ROOT / HARNESS).read_text(encoding="utf-8")
        for label, pattern in guard.WITNESS_ASSERTS:
            self.assertTrue(re.search(pattern, harness), f"{label}: pattern matched nothing in the harness")


if __name__ == "__main__":
    unittest.main()
