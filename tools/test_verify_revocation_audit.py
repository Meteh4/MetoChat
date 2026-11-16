"""Mutation cases for the revocation-audit guard (P02-039).

Same bargain as the other guard tests in this directory: copy the real tree, break exactly one thing, require the
predicted rule to fire and the neighbours to stay quiet. The cases exist because what this box settled is a
*design*, and a design is exactly what a later improvement undoes without anyone deciding to:

  - a permissive policy on the audit table ("let users see who revoked their device") reads as a fix, and turns an
    audit trail into a peer-visible list, because `mls_devices` already carries a conversation-participant read
    policy that an actor column there would have inherited;
  - a NOT NULL on the session column reads as tightening, and breaks the day a token format changes — so the shape
    rule lives in the harness (group 1), which measures the column as NULL-able, and in the header, not in a
    constraint;
  - a `p_reason` argument reads as a feature, and is the client supplying its own explanation.

Two cases are carried over from P02-037 rather than invented: A2/A3/A5 read the *winning* definition in the chain,
so a successor that drops the record has to be noticed (case: a later migration replaces the body), and the witness
list has to be able to fail (case: remove one needle from the harness copy).
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


guard = load("verify_revocation_audit", ROOT / "tools" / "verify-revocation-audit.py")
revoke_claims = load("verify_mls_revoke_claims", ROOT / "tools" / "verify-mls-revoke-claims.py")

MIGRATION = Path("supabase/migrations/20270118131400_mls_revocation_audit.sql")
HARNESS = guard.HARNESS
PACKAGE = guard.PACKAGE
COLUMNS = [
    "id", "device_row_id", "user_id", "device_id", "key_version", "prior_lifecycle",
    "actor_user_id", "actor_role", "actor_auth_session_id", "actor_device_id", "channel", "revoked_at",
]
# The copy guard's own inputs, needed to ask it about the same mutated tree.
CLIENT_SOURCES = tuple(
    Path(getattr(revoke_claims, attr)) for attr in ("SRC", "DOM", "CTR", "CON", "VIE", "SCR", "STR", "REJ")
)


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / "supabase").mkdir(parents=True)
        shutil.copytree(ROOT / "supabase/migrations", self.root / "supabase/migrations")
        for rel in (HARNESS, PACKAGE, *CLIENT_SOURCES):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)

    # -- helpers -------------------------------------------------------------------------------

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def rules(self) -> set[str]:
        return {e.split(" ", 1)[0] for e in self.errors()}

    def only(self, rule: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(rule)]

    def edit(self, path: Path, old: str, new: str = "") -> None:
        target = self.root / path
        text = target.read_text(encoding="utf-8")
        self.assertEqual(text.count(old), 1, f"anchor not unique in {path.name}")
        target.write_text(text.replace(old, new, 1), encoding="utf-8")

    def report(self) -> dict:
        return guard.facts(guard._ledger.read_history(self.root))

    # -- the tree as shipped ---------------------------------------------------------------------

    def test_the_shipped_tree_passes(self):
        self.assertEqual(self.errors(), [], "the guard refuses a tree it should accept")

    def test_the_report_is_read_from_the_chain(self):
        f = self.report()
        self.assertEqual(f["columns"], COLUMNS, "the report has to say what the DDL says")
        self.assertEqual(f["winning_file"], MIGRATION.name)
        self.assertEqual(f["definition_count"], 3, "123900 created it, 130400 and this file replaced it")
        self.assertEqual(f["signature"], "p_device_id text, p_key_version integer")
        self.assertEqual(f["channel_values"], ["rpc"])
        self.assertEqual(f["reads"], list(guard.ACTOR_SOURCES))
        # And the report follows a mutation, so a sentence generated from it cannot describe the old tree.
        self.edit(MIGRATION, "    revoked_at timestamptz not null default now(),",
                  "    revoked_at timestamptz not null default now(),\n    note text,")
        self.assertEqual(self.report()["columns"], COLUMNS + ["note"])

    # -- A1: the column set ---------------------------------------------------------------------

    def test_a_key_material_column_is_refused(self):
        self.edit(MIGRATION, "    revoked_at timestamptz not null default now(),",
                  "    revoked_at timestamptz not null default now(),\n    signing_key_fingerprint text,")
        self.assertEqual(self.rules(), {"A1"}, self.errors())
        self.assertIn("signing_key_fingerprint", self.only("A1")[0])

    def test_the_pointers_the_design_needs_are_not_mistaken_for_key_material(self):
        # The needle could easily have been written so broadly that it flagged the columns an investigator has to
        # have. That is a real risk in a name-based rule, so it gets a case rather than a shrug.
        f = self.report()
        self.assertEqual(f["material_columns"], [])
        for needed in ("key_version", "device_row_id", "prior_lifecycle"):
            self.assertIn(needed, f["columns"], "the pointers an investigator needs must not be flagged as material")

    # -- A2/A3: the record and its author --------------------------------------------------------

    def test_a_record_written_before_the_retirement_is_refused(self):
        target = self.root / MIGRATION
        text = target.read_text(encoding="utf-8")
        ins_start = text.index("    insert into public.mls_device_revocation_audit")
        ins_end = text.index("\n    perform 'p02-039:end';", ins_start)
        up_start = text.index("    update public.mls_devices")
        insert = text[ins_start:ins_end]
        middle = text[up_start:ins_end].replace(insert, "", 1)
        target.write_text(text[:up_start] + insert + middle + text[ins_end:], encoding="utf-8")
        self.assertIn("A2", self.rules(), self.errors())
        # A5 stays quiet, and that is the division of labour rather than a hole: A5 asks whether the UPDATE still
        # retires the locked row by id and account, which moving it does not change. Order is A2's question.
        self.assertNotIn("A5", self.rules(), self.errors())

    def test_an_actor_read_from_the_caller_is_refused(self):
        self.edit(MIGRATION, "        nullif(auth.role(), ''),", "        'authenticated',")
        self.assertEqual(self.rules(), {"A3"}, self.errors())
        self.assertIn("current_auth_session_id", self.only("A3")[0])

    def test_a_missing_actor_column_is_refused(self):
        self.edit(MIGRATION, "    actor_role text,\n", "")
        self.assertEqual(self.rules(), {"A3"}, self.errors())
        self.assertNotIn("actor_role", self.report()["actor_columns"], "the report has to lose the column too")
        self.assertEqual(len(self.report()["actor_columns"]), len(guard.ACTOR_COLUMNS) - 1)
        self.assertIn("actor_user_id", self.only("A3")[0], "the failure names what is left, not what it hoped for")

    # -- A4: the reach of the table --------------------------------------------------------------

    def test_a_grant_to_a_client_role_is_refused(self):
        self.edit(
            MIGRATION,
            "create function public.mls_device_revocation_audit_is_append_only()",
            "grant select on table public.mls_device_revocation_audit to authenticated;\n\n"
            "create function public.mls_device_revocation_audit_is_append_only()",
        )
        self.assertEqual(self.rules(), {"A4"}, self.errors())
        self.assertIn("authenticated", self.only("A4")[0])

    def test_a_later_revoke_outranks_an_earlier_grant(self):
        # The shipped file grants nothing and revokes at the end; adding a grant *before* it must stay a pass,
        # because the replay is what decides, not a search for the word "grant".
        self.edit(MIGRATION, "revoke all on public.mls_device_revocation_audit from public",
                  "grant select on table public.mls_device_revocation_audit to authenticated;\n\n"
                  "revoke all on public.mls_device_revocation_audit from public")
        self.assertEqual(self.errors(), [], "the replay did not let the later revoke win")

    def test_a_well_meant_policy_is_refused(self):
        self.edit(
            MIGRATION,
            "create function public.mls_device_revocation_audit_is_append_only()",
            'create policy "Owners can read their own revocation records"\n'
            "    on public.mls_device_revocation_audit for select\n"
            "    to authenticated\n"
            "    using (auth.uid() = user_id);\n\n"
            "create function public.mls_device_revocation_audit_is_append_only()",
        )
        self.assertEqual(self.rules(), {"A4"}, self.errors())
        self.assertIn("policy", self.only("A4")[0])

    def test_losing_the_truncate_guard_is_refused(self):
        target = self.root / MIGRATION
        text = target.read_text(encoding="utf-8")
        start = text.index("drop trigger if exists mls_device_revocation_audit_no_truncate")
        end = text.index(";", text.index("create trigger mls_device_revocation_audit_no_truncate")) + 1
        target.write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertEqual(self.rules(), {"A4"}, self.errors())
        self.assertIn("TRUNCATE", self.only("A4")[0])

    def test_a_second_channel_value_is_refused(self):
        self.edit(MIGRATION, "check (channel = 'rpc')", "check (channel in ('rpc', 'worker'))")
        self.assertEqual(self.rules(), {"A4"}, self.errors())

    def test_no_channel_constraint_at_all_is_refused(self):
        self.edit(MIGRATION, "    constraint mls_device_revocation_audit_channel_known check (channel = 'rpc'),\n", "")
        self.assertEqual(self.rules(), {"A4"}, self.errors())
        self.assertIn("free text", self.only("A4")[0])

    def test_dropping_rls_is_refused(self):
        self.edit(MIGRATION, "alter table public.mls_device_revocation_audit enable row level security;\n", "")
        self.assertEqual(self.rules(), {"A4"}, self.errors())

    # -- A5/A6: what this box must not move ------------------------------------------------------

    def test_a_predicate_that_diverges_between_the_two_statements_is_refused(self):
        # P02-039 states the eligibility set twice, so "same set everywhere" is now a rule with work to do. This
        # mutation narrows only the locking read: the *union* the copy guard reads still equals what the client
        # offers, so R4 stays silent about a server whose real scope is the intersection of its own statements.
        # That is not a defect to fix in the copy guard — it is the reason A5 exists next to it.
        self.edit(MIGRATION, "and d.lifecycle in ('pending_approval', 'active')", "and d.lifecycle in ('active')")
        self.assertEqual(self.rules(), {"A5"}, self.errors())
        self.assertIn("diverged", self.only("A5")[0])
        errors, _detail = revoke_claims.check(self.root)
        self.assertEqual([e for e in errors if e.startswith("R4")], [], "R4's union did see both sets, as designed")

    def test_narrowing_what_may_be_revoked_everywhere_trips_the_copy_guard_too(self):
        # The same change applied to *both* statements: now the copy guard's own needle moves, and both guards have
        # to refuse the tree. A revocation predicate may only travel together with the sentence the app shows.
        self.edit(MIGRATION, "and d.lifecycle in ('pending_approval', 'active')", "and d.lifecycle in ('active')")
        self.edit(MIGRATION, "       and lifecycle in ('pending_approval', 'active');",
                  "       and lifecycle in ('active');")
        self.assertEqual(self.rules(), {"A5"}, self.errors())
        errors, _detail = revoke_claims.check(self.root)
        self.assertTrue([e for e in errors if e.startswith("R4")],
                        f"the copy guard let a narrowed predicate through: {errors[:2]}")

    def test_a_second_matching_statement_is_refused(self):
        self.edit(
            MIGRATION,
            "     where id = v_row_id\n       and user_id = v_user",
            "     where user_id = v_user",
        )
        self.assertEqual(self.rules(), {"A5"}, self.errors())
        self.assertIn("by_id", self.only("A5")[0], "the failure has to say which part of the write lost its scope")

    def test_a_write_that_relies_on_the_read_is_refused(self):
        # The lifecycle set is repeated inside the UPDATE on purpose, and this case is the reason the repetition is
        # not decoration: strip it from the write while leaving the locking read alone and the *copy* the client
        # shows would still be pinned to a predicate the damage-causing statement no longer carries.
        self.edit(
            MIGRATION,
            "       and user_id = v_user\n       and lifecycle in ('pending_approval', 'active');",
            "       and user_id = v_user;",
        )
        self.assertEqual(self.rules(), {"A5"}, self.errors())
        # The *count* branch wins the message, and that is the honest precedence: a statement that lost the set is
        # a different mistake from two statements that disagree about it.
        self.assertIn("1 time(s)", self.only("A5")[0], self.only("A5"))

    def test_a_reason_argument_on_the_rpc_is_refused(self):
        text = (self.root / MIGRATION).read_text(encoding="utf-8")
        (self.root / MIGRATION).write_text(
            text.replace("public.revoke_mls_device(p_device_id text, p_key_version integer)",
                         "public.revoke_mls_device(p_device_id text, p_key_version integer, p_reason text)"),
            encoding="utf-8",
        )
        self.assertEqual(self.rules(), {"A6"}, self.errors())
        self.assertIn("p_reason", self.only("A6")[0])

    def test_returning_something_new_is_refused(self):
        text = (self.root / MIGRATION).read_text(encoding="utf-8")
        (self.root / MIGRATION).write_text(text.replace("returns void\nlanguage plpgsql",
                                                         "returns jsonb\nlanguage plpgsql", 1), encoding="utf-8")
        self.assertEqual(self.rules(), {"A6"}, self.errors())

    def test_a_successor_that_drops_the_record_is_refused(self):
        later = self.root / "supabase/migrations/20270118131500_a_future_revocation_change.sql"
        later.write_text(
            "create or replace function public.revoke_mls_device(p_device_id text, p_key_version integer)\n"
            "returns void\nlanguage plpgsql\nsecurity definer\nset search_path = ''\nas $$\ndeclare\n"
            "    v_user uuid := auth.uid();\nbegin\n"
            "    if v_user is null then\n"
            "        raise exception 'EE401 not_authenticated' using errcode = 'EE401';\n"
            "    end if;\n"
            "    update public.mls_devices\n"
            "       set lifecycle = 'revoked', retired_at = now()\n"
            "     where user_id = v_user and device_id = p_device_id and key_version = p_key_version\n"
            "       and lifecycle in ('pending_approval', 'active');\n"
            "end;\n$$;\n",
            encoding="utf-8",
        )
        self.assertIn("A2", self.rules(), self.errors())
        self.assertEqual(self.report()["winning_file"], later.name, "the report has to follow the chain")

    # -- A7: the witness ------------------------------------------------------------------------

    def test_the_witness_list_is_not_wishful(self):
        target = self.root / HARNESS
        text = target.read_text(encoding="utf-8")
        self.assertIn('"EE034"', text)
        target.write_text(text.replace('"EE034"', '"EE099"'), encoding="utf-8")
        fired = self.only("A7")
        self.assertEqual(len(fired), 1, f"expected exactly one needle to go missing, got {fired}")
        self.assertIn("EE034", fired[0], "the failure has to name the claim that lost its runner")

    def test_an_unwired_harness_is_refused(self):
        self.edit(PACKAGE, '"test": "node revoke-audit.test.mjs"', '"test": "echo skipped"')
        self.assertEqual(self.rules(), {"A7"}, self.errors())

    def test_a_missing_harness_is_refused(self):
        (self.root / HARNESS).unlink()
        self.assertEqual(self.rules(), {"A7"}, self.errors())


if __name__ == "__main__":
    unittest.main()
