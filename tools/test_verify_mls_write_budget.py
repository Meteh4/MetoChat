"""Each rule of the P03-055 write-budget guard has to be able to fail, and on the shape it names.

The cases doctor the shipped migration and the two client files it is paired with, rather than inventing a
fixture. That matters more here than anywhere: the AFTER-vs-BEFORE detail was found by *running* the design
against a scratch clone on the development project, so the rule exists to stop someone tidying it back — and a
guard proven only against synthetic input would not notice.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-write-budget.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_write_budget", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SQL = ROOT / "supabase" / "migrations" / "20270118130600_mls_conversation_write_budget.sql"
SQL2 = ROOT / "supabase" / "migrations" / "20270118130900_mls_projection_ledger_requirement.sql"
REJECTION = ROOT / guard.REJECTION
DIAGNOSTICS = ROOT / guard.DIAGNOSTICS

failures: list[str] = []

_original_fail = guard.fail


def _record(message: str) -> None:
    failures.append(message)
    # Do NOT print: every fixture here builds a tree that is supposed to be refused, and an
    # expected `FAIL: ...` line on stderr is indistinguishable from a real test failure when a
    # discover run scans for `^FAIL`. The guard's `fail` also raises SystemExit, which the
    # assertions rely on via assertRaises — so raise it here without printing.
    raise SystemExit(1)


guard.fail = _record

SQL_TEXT = SQL.read_text(encoding="utf-8")


def stage(edits=None, *, drop_sql=False):
    """Copy the audited files into a scratch root, applying each exact edit (asserted to match once)."""
    root = Path(tempfile.mkdtemp(prefix="p03-055-"))
    (root / "supabase" / "migrations").mkdir(parents=True, exist_ok=True)
    for source in ([REJECTION, DIAGNOSTICS] if drop_sql else [REJECTION, DIAGNOSTICS, SQL]):
        target = root / source.relative_to(ROOT)
        target.parent.mkdir(parents=True, exist_ok=True)
        text = source.read_text(encoding="utf-8")
        for path, old, new in edits or []:
            if path == source:
                assert text.count(old) == 1, f"sample matched {text.count(old)}x in {source.name}: {old[:70]!r}"
                text = text.replace(old, new)
        target.write_text(text, encoding="utf-8")
    return root


def on_sql(old, new):
    return [(SQL, old, new)]


def stage_projection(edits=None):
    """Scratch root carrying both migrations, so Q7 sees the pairing rule and Q2 still sees its own trigger.

    The projection guard reads every file in the migrations directory, so an isolated copy of SQL2 would pass
    while the shipped pair could not: the older `after insert` trigger on public.messages must be visible for the
    "exactly one trigger calls this function" count to mean anything.
    """
    root = Path(tempfile.mkdtemp(prefix="p03-097-"))
    (root / "supabase" / "migrations").mkdir(parents=True, exist_ok=True)
    for source in (SQL, SQL2, REJECTION, DIAGNOSTICS):
        target = root / source.relative_to(ROOT)
        target.parent.mkdir(parents=True, exist_ok=True)
        text = source.read_text(encoding="utf-8")
        for path, old, new in edits or []:
            if path == source:
                assert text.count(old) == 1, f"sample matched {text.count(old)}x in {source.name}: {old[:70]!r}"
                text = text.replace(old, new)
        target.write_text(text, encoding="utf-8")
    return root


def on_sql2(old, new):
    return [(SQL2, old, new)]


def on_rejection(old, new):
    return [(REJECTION, old, new)]


class MlsWriteBudgetGuardTest(unittest.TestCase):
    def setUp(self):
        self.root = None
        del failures[:]

    def tearDown(self):
        if self.root is not None:
            shutil.rmtree(self.root, ignore_errors=True)

    def assert_fails(self, call, *fragments):
        with self.assertRaises(SystemExit):
            call()
        self.assertTrue(failures, "the guard exited without a message, so nothing was actually reported")
        for fragment in fragments:
            self.assertIn(fragment, failures[-1], f"last finding was: {failures[-1]}")

    def run_checks(self, root):
        guard.check_table(root)
        guard.check_trigger_timing(root)
        guard.check_enforcement(root)
        guard.check_client(root)
        guard.check_charge_source(root)

    # --- the repository as shipped --------------------------------------------

    def test_repository_satisfies_every_rule(self):
        self.run_checks(ROOT)

    def test_a_root_without_the_migration_is_loud_not_clean(self):
        # Vacuity guard. A sibling checker once printed PASS while auditing an interface stub instead of the
        # implementation; a root that contains none of the objects must be an error, never a clean run.
        self.root = stage(drop_sql=True)
        self.assertTrue(list((self.root / "supabase" / "migrations").glob("*.sql")) == [])
        self.assertRaises(SystemExit, guard.check_table, self.root)

    # --- Q1 / Q6: the counters are server-only and cascade ---------------------

    def test_missing_rls_is_detected(self):
        self.root = stage(on_sql(
            "alter table public.mls_conversation_write_budget enable row level security;", "",
        ))
        self.assert_fails(lambda: guard.check_table(self.root), "RLS-enabled")

    def test_a_revoke_that_forgets_authenticated_is_detected(self):
        self.root = stage(on_sql(
            "revoke all on public.mls_conversation_write_budget from anon, authenticated, public;",
            "revoke all on public.mls_conversation_write_budget from public;",
        ))
        self.assert_fails(lambda: guard.check_table(self.root), "reset its own budget")

    def test_a_grant_to_a_client_role_is_detected(self):
        self.root = stage(on_sql(
            "revoke all on public.mls_conversation_write_budget from anon, authenticated, public;",
            "revoke all on public.mls_conversation_write_budget from anon, authenticated, public;\n"
            "grant select on public.mls_conversation_write_budget to authenticated;",
        ))
        self.assert_fails(lambda: guard.check_table(self.root), "server-only")

    def test_a_counter_row_that_outlives_its_conversation_is_detected(self):
        self.root = stage(on_sql(
            "conversation_id uuid not null references public.conversations (id) on delete cascade,",
            "conversation_id uuid not null references public.conversations (id),",
        ))
        self.assert_fails(lambda: guard.check_table(self.root), "cascade")

    # --- Q2: AFTER is load-bearing, not stylistic -----------------------------

    def test_a_before_trigger_is_detected(self):
        self.root = stage(on_sql(
            "after insert on public.mls_messages",
            "before insert on public.mls_messages",
        ))
        self.assert_fails(
            lambda: guard.check_trigger_timing(self.root),
            "on conflict do nothing",
            "retried send",
        )

    def test_a_statement_level_trigger_is_detected(self):
        self.root = stage(on_sql("    for each row execute function", "    execute function"))
        self.assert_fails(lambda: guard.check_trigger_timing(self.root), "FOR EACH ROW")

    def test_a_trigger_bound_to_another_event_is_detected(self):
        self.root = stage(on_sql("after insert on public.mls_messages", "after delete on public.mls_messages"))
        self.assert_fails(lambda: guard.check_trigger_timing(self.root), "AFTER INSERT")

    def test_a_missing_trigger_is_detected(self):
        start = SQL_TEXT.index("create trigger mls_messages_conversation_write_budget")
        end = SQL_TEXT.index("notify pgrst", start)
        self.root = stage(on_sql(SQL_TEXT[start:end], ""))
        self.assert_fails(lambda: guard.check_trigger_timing(self.root), "without being charged")

    # --- Q3: the refusal is coded and the caps are single-sourced --------------

    def test_a_prose_only_refusal_is_detected(self):
        self.root = stage(on_sql(
            "raise exception 'mls_write_quota_exceeded' using errcode = 'EE028';",
            "raise exception 'mls_write_quota_exceeded';",
        ))
        self.assert_fails(lambda: guard.check_enforcement(self.root), "errcode")

    def test_a_cap_compared_to_a_literal_is_detected(self):
        self.root = stage(on_sql(
            "    if used_writes > max_writes or used_bytes > max_bytes then",
            "    if used_writes > 600 or used_bytes > max_bytes then",
        ))
        self.assert_fails(lambda: guard.check_enforcement(self.root), "max_writes")

    def test_a_cap_raised_only_in_the_prose_is_detected(self):
        # The number has to live in one place. Deleting the constants while leaving the comparison intact is
        # what a "simplification" looks like, and it must not read as an enforcement change.
        self.root = stage(on_sql(
            "    max_writes constant integer := 600;\n",
            "",
        ))
        self.assert_fails(lambda: guard.check_enforcement(self.root), "max_writes")

    def test_an_unlocked_search_path_is_detected(self):
        self.root = stage(on_sql("set search_path = ''\nas $$\ndeclare\n    max_writes", "as $$\ndeclare\n    max_writes"))
        self.assert_fails(lambda: guard.check_enforcement(self.root), "search_path")

    # --- Q4: the client has to answer the code --------------------------------

    def test_a_non_retryable_quota_arm_is_detected(self):
        self.root = stage(on_rejection(
            "MlsFailureCode.ConversationWriteQuotaExceeded, true)",
            "MlsFailureCode.ConversationWriteQuotaExceeded, false)",
        ))
        self.assert_fails(lambda: guard.check_client(self.root), "reopens")

    def test_a_missing_client_arm_is_detected(self):
        text = REJECTION.read_text(encoding="utf-8")
        start = text.index("    CommitWriteQuotaExceeded(")
        end = text.index("\n", start) + 1
        self.root = stage([(REJECTION, text[start:end], "")])
        self.assert_fails(lambda: guard.check_client(self.root), "0 arms")

    def test_an_arm_keyed_to_the_wrong_rpc_is_detected(self):
        self.root = stage(on_rejection(
            'CommitWriteQuotaExceeded("commit_mls_message", "EE028"',
            'CommitWriteQuotaExceeded("claim_mls_key_package", "EE028"',
        ))
        self.assert_fails(lambda: guard.check_client(self.root), "raised on commit_mls_message")

    def test_a_failure_code_removed_from_the_diagnostics_is_detected(self):
        self.root = stage([(DIAGNOSTICS, '    ConversationWriteQuotaExceeded("conversation_write_quota_exceeded"),\n', "")])
        self.assert_fails(lambda: guard.check_client(self.root), "cannot compile")

    # --- Q5: the charge measures the row, not the caller ----------------------

    def test_a_charge_that_ignores_the_row_is_detected(self):
        self.root = stage(on_sql(
            "        char_length(NEW.mls_transport) + char_length(NEW.mls_message_digest)",
            "        1",
        ))
        self.assert_fails(lambda: guard.check_charge_source(self.root), "chooses")

    def test_a_charge_that_bypasses_the_enforcer_is_detected(self):
        self.root = stage(on_sql(
            "    perform public.consume_mls_write_budget(",
            "    perform public.another_budget_function(",
        ))
        self.assert_fails(lambda: guard.check_charge_source(self.root), "two places")


class ProjectionPairingCases(unittest.TestCase):
    """Q7 (P03-097): the ledger pairing rule fails on the shapes that would undo it."""

    maxDiff = None

    def assert_fails(self, action, needle):
        failures.clear()
        try:
            action()
        except SystemExit:
            pass
        self.assertTrue(
            any(needle in message for message in failures),
            f"expected a failure naming {needle!r}, got {failures}",
        )

    def assert_passes(self, action):
        failures.clear()
        action()
        self.assertEqual([], failures, "the unmutated migration must satisfy Q7")

    def test_the_shipped_migration_satisfies_the_rule(self):
        self.root = stage_projection()
        self.assert_passes(lambda: guard.check_projection_pairing(self.root))

    def test_an_invoker_guard_is_detected(self):
        # mls_messages is RLS-on / zero-policy / client-ungranted, so invoker = 42501 on every legitimate send.
        self.root = stage_projection(on_sql2("security definer\n", ""))
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "SECURITY DEFINER")

    def test_a_two_key_ledger_lookup_is_detected(self):
        self.root = stage_projection(on_sql2("                  and m.sender_id = new.sender_id\n", ""))
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "sender_id")

    def test_a_missing_sqlstate_is_detected(self):
        self.root = stage_projection(on_sql2("errcode = 'EE031'", "errcode = 'EE401'"))
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "does not carry EE031")

    def test_an_after_insert_wiring_is_detected(self):
        self.root = stage_projection(on_sql2("    before insert on public.messages", "    after insert on public.messages"))
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "not a BEFORE INSERT trigger")

    def test_a_row_filter_duplicated_in_the_trigger_is_detected(self):
        self.root = stage_projection(
            on_sql2("    before insert on public.messages", "    before insert on public.messages when (new.mls_transport is not null)")
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "two places")

    def test_a_client_executable_guard_is_detected(self):
        self.root = stage_projection(
            on_sql2("from public, anon, authenticated;", "from public, anon;")
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "still executable by authenticated")

    def test_a_guard_that_polices_non_mls_rows_is_detected(self):
        self.root = stage_projection(
            on_sql2("    if new.mls_transport is null then\n        return new;\n    end if;\n\n", "")
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "forward_message")

    def test_a_second_meaning_for_the_same_sqlstate_is_detected(self):
        # The refusal has to stay uniquely identifiable. EE030 already belongs to the byte budget on
        # commit_mls_message; borrowing a code for a second meaning makes the client's diagnosis a coin flip.
        self.root = stage_projection(
            on_sql2(
                "comment on function public.require_mls_canonical_ledger_row() is",
                "create or replace function public.some_other_writer() returns void language plpgsql as $$\n"
                "begin\n"
                "    raise exception 'someone_elses_problem' using errcode = 'EE031';\n"
                "end;\n"
                "$$;\n\n"
                "comment on function public.require_mls_canonical_ledger_row() is",
            )
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "not solely inside")

    def test_an_arm_on_the_wrong_rpc_is_detected(self):
        text = REJECTION.read_text(encoding="utf-8")
        anchor = '    Unclassified("", "", MlsFailureCode.RemoteRefused, true)'
        self.root = stage_projection(
            [
                (
                    REJECTION,
                    anchor,
                    '    ProjectionWithoutLedgerRow("claim_mls_key_package", "EE031", '
                    "MlsFailureCode.RemoteRefused, true),\n" + anchor,
                )
            ]
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "attributed to")

    def test_double_wiring_of_the_same_guard_is_detected(self):
        self.root = stage_projection(
            on_sql2(
                "comment on function public.require_mls_canonical_ledger_row() is",
                "create trigger messages_projection_requires_ledger_row_copy\n"
                "    before insert on public.messages\n"
                "    for each row execute function public.require_mls_canonical_ledger_row();\n\n"
                "comment on function public.require_mls_canonical_ledger_row() is",
            )
        )
        self.assert_fails(lambda: guard.check_projection_pairing(self.root), "checked twice")


if __name__ == "__main__":
    unittest.main()
