"""Each rule of the ledger TRUNCATE guard must fail on the shape it names — including the rules that forbid things.

Most of the cases here are the second kind, because that is what this guard is mostly for. T3 refuses a *helpful*
change (aligning the key history's events with the journal's) and T4 refuses a policy on a table the guard does
not otherwise touch, so both would be invisible to a reviewer reading `20270118131000` alone. Every case doctors a
copy of the real `supabase/migrations` directory rather than a synthetic root: the rules read an end state
replayed over grants, so a two-file fixture would pass because the permissive baseline was never there to revoke.
"""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-ledger-truncate-guard.py")
SPEC = importlib.util.spec_from_file_location("verify_ledger_truncate_guard", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"
GUARD_FILE = "20270118131000_ledger_truncate_guard.sql"
JOURNAL_FILE = "20270118122900_journal_append_only.sql"
recorded: list[str] = []


def _record(message: str) -> None:
    """Collect the gate's refusals instead of letting them reach stdout.

    The original `fail` both appends to the module's `failures` list and *prints*
    `FAIL: ...`. Every fixture in this file deliberately builds a tree that must be
    refused, so that print is expected output - but a red `FAIL:` line on stdout is
    indistinguishable from a real unittest failure to anything reading the tail of a
    discover run. Eleven of twelve cases looked red for exactly that reason while all
    twelve were passing.

    Not calling `_original_fail` is the fix: the message is still collected in
    `recorded`, which is what the assertions read.
    """
    recorded.append(message)


guard.fail = _record


def copy_root() -> Path:
    root = Path(tempfile.mkdtemp(prefix="p03-100-"))
    target = root / "supabase" / "migrations"
    target.mkdir(parents=True)
    for path in sorted(MIGRATIONS.glob("*.sql")):
        (target / path.name).write_text(path.read_text(encoding="utf-8"), encoding="utf-8")
    return root


def edit_file(name, old, new):
    root = copy_root()
    path = root / "supabase" / "migrations" / name
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        raise AssertionError(f"{name}: anchor matched {text.count(old)}x: {old[:70]!r}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def append_migration(sql, suffix="test_case"):
    root = copy_root()
    last = sorted((root / "supabase" / "migrations").glob("*.sql"))[-1]
    stamp = f"{int(last.stem[:14]) + 1:014}"
    (root / "supabase" / "migrations" / f"{stamp}_{suffix}.sql").write_text(sql, encoding="utf-8")
    return root


def run(root):
    recorded.clear()
    try:
        guard.run(root, quiet=True)
    except SystemExit as exc:
        recorded.append(f"REFUSED: {exc}")
    return list(recorded)


class LedgerTruncateCases(unittest.TestCase):
    maxDiff = None

    def assert_rule(self, root, tag):
        found = run(root)
        self.assertTrue(
            any(tag in message for message in found),
            f"expected a refusal tagged {tag!r}, got {found}",
        )

    def test_shipped_state_passes(self):
        # Positive control. Without it, "the rules cannot see anything" and "the rules are satisfied" look alike —
        # which is the exact bug class that made the ledger guard's policy rule pass on zero policies.
        self.assertEqual([], run(ROOT))

    def test_T1_missing_truncate_trigger(self):
        root = append_migration(
            "drop trigger if exists mls_device_key_history_no_truncate on public.mls_device_key_history;\n"
        )
        self.assert_rule(root, "T1")

    def test_T1_truncate_trigger_written_as_row(self):
        root = edit_file(
            GUARD_FILE,
            "    before truncate on public.mls_device_key_history\n    for each statement",
            "    before truncate on public.mls_device_key_history\n    for each row",
        )
        self.assert_rule(root, "FOR EACH ROW")

    def test_T2_truncate_granted_back_to_service_role(self):
        root = append_migration("grant truncate on public.storage_deletion_journal to service_role;\n")
        self.assert_rule(root, "T2")

    def test_T2_revoke_that_forgot_service_role(self):
        # The realistic version of this bug is not a new GRANT; it is a revoke list that names only the client
        # roles, which is precisely how the hole was there at all (20270118124000:150 named anon and
        # authenticated and nothing else).
        root = edit_file(
            GUARD_FILE,
            "revoke truncate on public.mls_device_key_history from public, anon, authenticated, service_role;",
            "revoke truncate on public.mls_device_key_history from public, anon, authenticated;",
        )
        self.assert_rule(root, "T2")

    def test_T3_journal_losing_its_delete_guard(self):
        root = edit_file(
            JOURNAL_FILE,
            "before update or delete on public.storage_deletion_journal",
            "before update on public.storage_deletion_journal",
        )
        self.assert_rule(root, "covers DELETE")

    def test_T3_key_history_gaining_a_delete_guard_is_refused(self):
        # The tempting "consistency" fix. Observed in tools/p03-100-tests (P2): a BEFORE DELETE row trigger fires
        # for the profiles cascade, the refusal aborts the parent delete, and account deletion stops working.
        root = append_migration(
            "create function public.history_no_delete() returns trigger language plpgsql as $$\n"
            "begin\n    raise exception 'EE023 key_history_append_only' using errcode = 'EE023';\n"
            "end;\n$$;\n"
            "create trigger mls_device_key_history_no_delete\n"
            "    before delete on public.mls_device_key_history\n"
            "    for each row execute function public.history_no_delete();\n"
        )
        self.assert_rule(root, "gained a row trigger on DELETE")

    def test_T4_delete_policy_on_profiles_is_refused(self):
        # Not this table's own guard: both client roles already hold DELETE on profiles, and a cascade ignores the
        # child's privileges, so a write policy here is the one change that empties a ledger without touching it.
        root = append_migration(
            'create policy "Users may drop their own profile"\n'
            "    on public.profiles for delete to authenticated\n"
            "    using (auth.uid() = id);\n"
        )
        self.assert_rule(root, "T4")

    def test_T5_truncate_trigger_calling_a_fresh_function_is_refused(self):
        # Cross-wiring is plausible here precisely because both ledgers' guards raise different codes: sending the
        # key history at the journal's function would report MC026 where the app and the runbook expect EE023.
        root = edit_file(
            GUARD_FILE,
            "    before truncate on public.mls_device_key_history\n"
            "    for each statement execute function public.mls_device_key_history_is_append_only();",
            "    before truncate on public.mls_device_key_history\n"
            "    for each statement execute function public.storage_deletion_journal_immutable();",
        )
        self.assert_rule(root, "T5")

    def test_T6_missing_delete_revoke_on_the_ledger_is_refused(self):
        # The rule this file has for the ACL that a post-deploy read contradicted: 20270118131000 closed TRUNCATE
        # and left `d` for service_role, one statement sideways from the same outcome. Removing the follow-up
        # revoke has to be visible, not just a smaller ACL than intended.
        root = copy_root()
        (root / "supabase" / "migrations" / "20270118131100_key_history_no_worker_delete.sql").unlink()
        self.assert_rule(root, "T6")

    def test_T6_delete_granted_back_after_the_revoke_is_refused(self):
        root = append_migration("grant delete on public.mls_device_key_history to service_role;\n")
        self.assert_rule(root, "T6")

    def test_T5_a_migration_that_truncates_a_ledger_is_refused(self):
        root = append_migration("truncate public.storage_deletion_journal;\n", suffix="purge")
        self.assert_rule(root, "truncates a ledger")


if __name__ == "__main__":
    unittest.main()
