"""Mutation cases for the directory-trust doc guard (P02-040).

This guard is unusual in the family because the *subject* it protects is a markdown file and the *evidence* it
consults is SQL. So the suite has to answer two different questions, and only the second one is interesting:

  - does a reworded README break it? (cheap; every doc lint does this)
  - does a changed **migration** break it? (the whole reason the numbers are generated instead of typed)

Every case below copies the real `supabase/migrations/` tree, because a synthetic migration set that reproduces
"2 SELECT-only policies, 0 policies on the mailbox, 6 trigger functions, 21 pinned search_paths" would be a
second copy of the schema — and the failure mode this guard exists to catch is precisely the two copies disagreeing.

The `sql` fence lines of the runbook block are deliberately left alone in `test_the_runbook_stays_readable`: an
odd backtick count there is the fence, not a broken span.
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-directory-trust-doc.py")
SPEC = importlib.util.spec_from_file_location("verify_directory_trust_doc", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
README = Path("supabase/README.md")
REGISTRATION = Path("supabase/migrations/20270118123900_mls_device_registration.sql")
HISTORY_MIGRATION = Path("supabase/migrations/20270118124000_mls_device_key_history.sql")
REFUSAL_CODES = Path("supabase/migrations/20270118130400_mls_refusal_errcodes.sql")
MAILBOX = Path("supabase/migrations/20261114143539_mls_key_package_mailbox.sql")


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / "supabase").mkdir(parents=True)
        shutil.copytree(ROOT / "supabase/migrations", self.root / "supabase/migrations")
        shutil.copyfile(ROOT / README, self.root / README)

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def readme(self) -> str:
        return (self.root / README).read_text(encoding="utf-8")

    def write_readme(self, text: str) -> None:
        self.assertNotEqual(text, self.readme(), "the mutation changed nothing, so it proves nothing")
        (self.root / README).write_text(text, encoding="utf-8")

    def splice(self, old: str, new: str = "") -> None:
        text = self.readme()
        self.assertIn(old[:70], text, "README anchor missing")
        self.write_readme(text.replace(old, new, 1))

    def patch(self, rel: Path, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"migration anchor {old[:60]!r} missing from {rel.name}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def untrigger(self, rel: Path, fn: str) -> None:
        """Give one named trigger function a plain return type, at its own header.

        Targeted by name because the migration defines two trigger functions and a first-match text replace would
        silently test whichever happened to come first.
        """
        path = self.root / rel
        lines = path.read_text(encoding="utf-8").splitlines()
        start = next(n for n, l in enumerate(lines) if f"function public.{fn}(" in l)
        at = next(n for n in range(start, min(start + 12, len(lines))) if lines[n].strip() == "returns trigger")
        lines[at] = "returns integer"
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    def assert_fires(self, keyword: str) -> None:
        errors = self.errors()
        self.assertTrue(any(keyword in e for e in errors), f"expected {keyword!r}, got: {errors}")


class TestShippedTree(Fixture):
    def test_the_tree_as_it_stands_passes(self) -> None:
        errors, _ = guard.check(ROOT)
        self.assertEqual([], errors, "\n".join(errors))

    def test_the_generated_table_is_what_the_readme_carries(self) -> None:
        """The doc's privilege table is generated; a hand-written look-alike is the exact rot this guards."""
        generated = guard.Boundary(ROOT).rows()
        body, _ = guard.section_of((ROOT / README).read_text(encoding="utf-8"))
        self.assertEqual(len(guard.DIRECTORY_TABLES) + 7, len(generated))
        for row in generated:
            self.assertIn(row, body, row[:90])

    def test_a_prose_mention_is_never_mistaken_for_the_table_row(self) -> None:
        """Regression: this check once scanned the whole section and read a prose sentence as the row."""
        body, _ = guard.section_of(self.readme())
        row = next(l for l in body.splitlines() if l.startswith("| `mls_devices`"))
        self.splice(row)
        self.assert_fires("no table row mentions mls_devices")


class TestDocEdits(Fixture):
    def test_deleting_the_subsection_is_a_refusal_not_a_pass(self) -> None:
        body, _ = guard.section_of(self.readme())
        self.write_readme(self.readme().replace(body, "", 1))
        self.assert_fires("is missing")

    def test_dropping_one_rpc_name_from_the_list_is_caught(self) -> None:
        self.splice("; send_mls_message", "")
        self.assert_fires("D1:")

    def test_editing_a_policy_count_by_hand_is_caught(self) -> None:
        body, _ = guard.section_of(self.readme())
        row = next(l for l in body.splitlines() if l.startswith("| `mls_key_packages`"))
        self.splice(row, row.replace("0 policies", "1 policy"))
        self.assert_fires("must state 0 as its policy count")
        self.assert_fires("not in the subsection verbatim")

    def test_an_over_claim_about_the_server_is_caught(self) -> None:
        self.splice(
            "Read that as two facts, not one.",
            "Read that as two facts, not one. The database validates the credential before storing it.",
        )
        self.assert_fires("D3:")

    def test_the_honest_denial_of_that_claim_is_not_caught(self) -> None:
        before = self.errors()
        self.assertEqual([], before)
        self.splice(
            "Read that as two facts, not one.",
            "Read that as two facts, not one. The database does not validate the credential; it stores what the "
            "client proved about it.",
        )
        self.assertEqual([], self.errors(), "a guard that punishes the honest sentence will be deleted, not obeyed")

    def test_losing_the_revocation_limit_is_caught(self) -> None:
        start = self.readme().index("And the limit that no grant can express")
        end = self.readme().index("To re-check any of it", start)
        self.write_readme(self.readme()[:start] + self.readme()[end:])
        self.assert_fires("D5:")

    def test_the_runbook_is_one_closed_block(self) -> None:
        body, _ = guard.section_of(self.readme())
        self.assertEqual(2, sum(1 for l in body.splitlines() if l.startswith("```")))
        self.assertEqual("```sql", [l for l in body.splitlines() if l.startswith("```")][0])
        self.assertEqual(0, body.count("`", body.index("```sql") + 6, body.rindex("```")))

    def test_a_runbook_block_that_stops_being_sql_is_a_lost_query(self) -> None:
        # D4 finds the query by its fence, so renaming the language is the same loss as deleting it.
        self.splice("```sql\nselect c.relname", "```text\nselect c.relname")
        self.assert_fires("D4:")


class TestMigrationEdits(Fixture):
    """The cases that justify generating the numbers: the SQL moves, the doc becomes false, the check says so."""

    def test_granting_a_client_write_on_the_mailbox_breaks_the_description(self) -> None:
        path = self.root / MAILBOX
        path.write_text(
            path.read_text(encoding="utf-8") + "\ngrant update on public.mls_key_packages to authenticated;\n",
            encoding="utf-8",
        )
        self.assert_fires("now grants client roles")

    def test_adding_a_third_policy_to_the_directory_breaks_the_row(self) -> None:
        path = self.root / MAILBOX
        path.write_text(
            path.read_text(encoding="utf-8")
            + "\ncreate policy \"An admin may read devices\" on public.mls_devices for select to service_role "
            "using (true);\n",
            encoding="utf-8",
        )
        self.assert_fires("must state 3 as its policy count")

    def test_a_new_client_callable_rpc_must_be_named(self) -> None:
        path = self.root / MAILBOX
        path.write_text(
            path.read_text(encoding="utf-8")
            + "\ncreate or replace function public.get_mls_devices_for_admin()\n"
              "returns setof public.mls_devices\n"
              "language sql\n"
              "security invoker\n"
              "set search_path = ''\n"
              "as $$\n"
              "  select * from public.mls_devices;\n"
              "$$;\n"
              "grant execute on function public.get_mls_devices_for_admin() to authenticated;\n",
            encoding="utf-8",
        )
        self.assert_fires("which the subsection does not name")

    def test_a_recorder_that_stops_being_a_trigger_function_is_caught(self) -> None:
        """Not a documentation nicety: its client EXECUTE is harmless only while Postgres refuses the call.

        The README sentence about `0A000` and the search_path pin are the same fact seen from two sides, so the
        mutation has to move the SQL, not the sentence.
        """
        self.untrigger(HISTORY_MIGRATION, "mls_device_key_history_record")
        self.assert_fires("without a pinned search_path")

    def test_the_same_move_on_the_append_only_guard_is_caught_through_the_file_that_wins(self) -> None:
        """124000 defines this function and 130400 replaces it, so the earlier edit changes nothing.

        That is the replay's semantics, not a loophole: the README describes the deployed function, and the
        deployed function is the last one the history defines. A test that mutated 124000 here would pass by
        proving the guard missed the redefinition.
        """
        self.untrigger(REFUSAL_CODES, "mls_device_key_history_is_append_only")
        self.assert_fires("without a pinned search_path")

    def test_a_quoted_migration_sentence_that_no_longer_exists_is_caught(self) -> None:
        self.patch(REGISTRATION, "pgcrypto has no Ed25519 verifier", "pgcrypto lacks an Ed25519 verifier")
        self.assert_fires("D4:")


class TestGuardHonesty(unittest.TestCase):
    """Two properties of the checker itself, learned the hard way in this family."""

    def test_an_empty_migration_tree_is_a_refusal(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "supabase").mkdir(parents=True)
            shutil.copyfile(ROOT / README, root / README)
            with self.assertRaises(SystemExit):
                guard.Boundary(root)

    PROVES = {
        0: "The server verifies the credential before storing it.",
        1: "The binding signature is verified when the row is written.",
        2: "Every stored key is provably authentic.",
        3: "A directory row cannot be forged.",
        4: "The directory provides key transparency for every device.",
    }

    def test_every_overclaim_pattern_bites_on_a_distinct_claim(self) -> None:
        """One probe per pattern: a rule that matches nothing is a rule nobody has to obey.

        Pattern 4 is here because this repository already decided (P02-053) that the history this directory keeps
        is not a transparency log; a doc that started calling it one would be a bigger claim than the SQL makes.
        """
        self.assertEqual(len(guard.OVERCLAIM), len(self.PROVES))
        for index, pattern in enumerate(guard.OVERCLAIM):
            probe = self.PROVES[index]
            self.assertTrue(re.search(pattern, probe, re.I), f"{pattern!r} does not bite on {probe!r}")

    def test_the_negation_allowance_is_real_for_every_pattern(self) -> None:
        """Each pattern has to be satisfiable by negating, or the disclosure is punished and gets deleted."""
        for pattern in guard.OVERCLAIM:
            negated = "The database does not validate the credential; the signature is not verified server-side."
            if re.search(pattern, negated, re.I):
                self.assertIsNotNone(
                    re.search(guard.NEGATION, negated, re.I),
                    f"{pattern!r} fires on a sentence no reader could take as a claim, and NEGATION cannot exempt it",
                )

if __name__ == "__main__":
    unittest.main()
