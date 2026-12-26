"""Every rule of the MLS key-history ledger guard has to be provably able to fail, on the shipped text.

Same discipline as `test_verify_message_access_gates.py`, for the same reason: a ratchet over migration history
passes whether or not it can see anything, and this tool already produced two of those (a quoted policy name whose
apostrophe swallowed every `;`, and an alternation whose `\\s+` sat on only one branch, both yielding an empty
policy parse). So each case below copies the real `supabase/migrations` directory and doctors it, then asserts the
rule tag in the refusal — and two cases assert what the guard must NOT do: treat a missing revoke as a pass, and
read an older definition of a function that has four.
"""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-key-history-ledger.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_key_history_ledger", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"
HISTORY_FILE = "20270118124000_mls_device_key_history.sql"
NEWEST_DELETER = "20270118122100_account_deletion_registry_queue.sql"
OLDER_DELETER = "20261030120000_account_deletion.sql"
recorded: list[str] = []
_original_fail = guard.fail


def _record(message: str) -> None:
    recorded.append(message)
    # Do NOT call the original: it prints `FAIL: ...`, and every fixture in this file builds a
    # tree that is supposed to be refused. That expected line is indistinguishable from a real
    # test failure when a discover run scans for `^FAIL`, which is how a green file can report
    # red for years. Collect the message; the assertions read the collected list.


guard.fail = _record


def copy_root() -> Path:
    root = Path(tempfile.mkdtemp(prefix="p03-099-"))
    target = root / "supabase" / "migrations"
    target.mkdir(parents=True)
    for path in sorted(MIGRATIONS.glob("*.sql")):
        (target / path.name).write_text(path.read_text(encoding="utf-8"), encoding="utf-8")
    return root


def edit_file(name, old, new):
    """One exact edit inside one migration file. The anchor must be unique in that file."""
    root = copy_root()
    path = root / "supabase" / "migrations" / name
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        raise AssertionError(f"{name}: anchor matched {text.count(old)}x: {old[:70]!r}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def append_migration(sql):
    """A new migration at the end of the history — how a real regression would arrive."""
    root = copy_root()
    last = sorted((root / "supabase" / "migrations").glob("*.sql"))[-1]
    stamp = f"{int(last.stem[:14]) + 1:014}"
    (root / "supabase" / "migrations" / f"{stamp}_test_case.sql").write_text(sql, encoding="utf-8")
    return root


def run(root):
    recorded.clear()
    try:
        guard.run(root, quiet=True)
    except SystemExit as exc:  # a refused parse is a verdict, not a crash
        recorded.append(f"REFUSED: {exc}")
    return list(recorded)


class LedgerCases(unittest.TestCase):
    maxDiff = None

    def assert_rule(self, root, tag):
        found = run(root)
        self.assertTrue(
            any(tag in message for message in found),
            f"expected a refusal tagged {tag!r}, got {found}",
        )

    def test_shipped_history_passes(self):
        self.assertEqual([], run(ROOT))

    def test_H1_added_write_grant_is_refused(self):
        root = append_migration(
            "grant insert, update on public.mls_device_key_history to authenticated;\n"
        )
        self.assert_rule(root, "H1")

    def test_H1_dropping_the_revoke_is_refused_too(self):
        # The shape that matters more: nobody writes a bad GRANT, the revoke simply stops being there. If the
        # starting position were modelled as empty, this case would pass — and the platform hands
        # anon/authenticated/service_role ALL on new public tables, so a live PASS here would be a lie.
        root = edit_file(
            HISTORY_FILE,
            "revoke all on public.mls_device_key_history from anon, authenticated;\n",
            "",
        )
        self.assert_rule(root, "H1")

    def test_H2_guard_moving_off_update_is_refused(self):
        # service_role legitimately holds UPDATE on this table (measured live), so the trigger is the only control
        # on that path; changing its events to insert-only looks like a tweak and is the regression.
        root = edit_file(
            HISTORY_FILE,
            "before update on public.mls_device_key_history",
            "before insert on public.mls_device_key_history",
        )
        self.assert_rule(root, "H2")

    def test_H3_write_policy_is_refused(self):
        root = append_migration(
            'create policy "Ledger writers"\n'
            "    on public.mls_device_key_history for insert to authenticated\n"
            "    with check (auth.uid() = user_id);\n"
        )
        self.assert_rule(root, "H3")

    def test_H3_losing_every_read_policy_is_refused(self):
        root = append_migration(
            'drop policy "A device can read its own account\'s key history"'
            " on public.mls_device_key_history;\n"
            'drop policy "Conversation participants can read peer key history"'
            " on public.mls_device_key_history;\n"
        )
        self.assert_rule(root, "H3")

    def test_H4_dropping_the_user_cascade_is_refused(self):
        # No statement anywhere deletes from this table: the FK cascade IS the erasure path, so a "cleanup" that
        # replaces it with RESTRICT strands a deleted account's key history with no way to remove it.
        root = append_migration(
            "alter table public.mls_device_key_history drop constraint mls_device_key_history_user_id_fkey;\n"
        )
        self.assert_rule(root, "H4")

    def test_H4_reads_only_the_newest_delete_account(self):
        # delete_account is redefined four times. The deployed one is the newest, so an older file losing the
        # profiles DELETE must not be what the rule keys on — that is how a fixed rule can still certify a hole.
        broke = run(edit_file(NEWEST_DELETER, "delete from public.profiles where id = me;", "null;"))
        self.assertTrue(any("H4" in message for message in broke), broke)
        tolerant = run(edit_file(OLDER_DELETER, "delete from public.profiles where id = me;", "null;"))
        self.assertEqual([], tolerant, "an older definition must not be the one the rule reads")

    def test_H5_helpful_device_fk_is_refused(self):
        root = append_migration(
            "alter table public.mls_device_key_history\n"
            "    add constraint mls_device_key_history_device_row_id_fkey\n"
            "    foreign key (device_row_id) references public.mls_devices (id) on delete cascade;\n"
        )
        self.assert_rule(root, "H5")

    def test_H6_guard_gaining_a_read_is_refused(self):
        # Clients hold EXECUTE on this function (measured: anon and authenticated), and that is harmless only
        # because the body cannot touch data and Postgres refuses to compile a direct call to a trigger function.
        root = append_migration(
            "create or replace function public.mls_device_key_history_is_append_only()\n"
            "returns trigger\nlanguage plpgsql\nas $$\n"
            "begin\n"
            "    if exists (select 1 from public.profiles p where p.id = public.auth.uid()) then\n"
            "        raise exception 'EE023 key_history_append_only' using errcode = 'EE023';\n"
            "    end if;\n"
            "end;\n$$;\n"
        )
        self.assert_rule(root, "H6")

    def test_H6_guard_stopping_being_a_trigger_function_is_refused(self):
        root = append_migration(
            "create or replace function public.mls_device_key_history_is_append_only()\n"
            "returns void\nlanguage plpgsql\nas $$\n"
            "begin\n"
            "    raise exception 'EE023 key_history_append_only' using errcode = 'EE023';\n"
            "end;\n$$;\n"
        )
        self.assert_rule(root, "no longer `returns trigger`")

    def test_H6_recorder_losing_definer_is_refused(self):
        root = append_migration(
            "create or replace function public.mls_device_key_history_record()\n"
            "returns trigger\nlanguage plpgsql\n"
            "as $$\nbegin\n    return new;\nend;\n$$;\n"
        )
        self.assert_rule(root, "no longer security definer")


if __name__ == "__main__":
    unittest.main()
