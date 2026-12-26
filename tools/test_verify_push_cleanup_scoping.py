"""Mutation cases for the push-cleanup scoping gate (P02-028).

Same bargain as the sibling guard tests: copy the tree, break one thing, require the predicted rule to fire and the
neighbours to stay quiet. This box's cases cluster around the two ways a migration like
`20270118131500_push_registration_session_binding.sql` fails quietly:

  - the binding becomes something the client supplies (an argument, or a value written from the wrong reading), which
    turns "unsubscribe this device" into "unsubscribe whichever device I name"; and
  - the borrowed revoke paths drift — the cleanup is bolted onto `revoke_device_session` /
    `revoke_other_device_sessions` (ADR 0038's security functions, one of which the app *decodes*), and an edit that
    also changes a refusal, the locking read, or what the returned integer counts has to be seen as a second, much
    riskier change.

Three cases are the drop discipline, which the box learned the hard way: Postgres refuses to change a return type
in place, so two functions are dropped and recreated — and a drop takes their ACL and comment with it. The
"needless drop" case is the same rule read from the other side.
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


guard = load("verify_push_cleanup_scoping", ROOT / "tools" / "verify-push-cleanup-scoping.py")

NEW = Path(guard.NEW)
CLIENT = Path(guard.CLIENT)
CLIENT_SESSIONS = Path(guard.CLIENT_SESSIONS)


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / "supabase").mkdir(parents=True)
        shutil.copytree(ROOT / "supabase/migrations", self.root / "supabase/migrations")
        net = self.root / CLIENT
        net.parent.mkdir(parents=True)
        shutil.copyfile(ROOT / CLIENT, net)
        users = self.root / CLIENT_SESSIONS
        users.parent.mkdir(parents=True)
        shutil.copyfile(ROOT / CLIENT_SESSIONS, users)

    # -- helpers -------------------------------------------------------------------------------

    def red(self) -> list[str]:
        return guard.check(self.root)[0]

    def rule_ids(self) -> set[str]:
        return {e.split(":")[0] for e in self.red()}

    def only(self, rule: str) -> list[str]:
        return [e for e in self.red() if e.startswith(rule)]

    def edit(self, old: str, new: str = "", count: int = 1) -> None:
        target = self.root / NEW
        text = target.read_text(encoding="utf-8")
        assert text.count(old) >= count, f"anchor vanished from {NEW.name}: {old[:70]!r}"
        target.write_text(text.replace(old, new, count), encoding="utf-8")

    # -- the baseline --------------------------------------------------------------------------

    def test_shipped_tree_is_green(self):
        self.assertEqual([], self.red(), "the repository as it stands must pass this gate")

    def test_missing_migration_is_red(self):
        (self.root / NEW).unlink()
        red = self.red()
        self.assertTrue(red, "a deleted migration must not read as a pass")

    def test_report_reads_without_judging(self):
        self.assertEqual(0, guard.main(["--report"]))

    # -- C1/C2 the column's shape --------------------------------------------------------------

    def test_not_null_binding_is_red(self):
        # Backfilling old rows with the caller's session would bind other devices to it, and the next revocation
        # would unsubscribe a device that never left.
        self.edit("    add column session_id uuid;", "    add column session_id uuid not null;")
        self.assertTrue(self.only("C1"), self.red())

    def test_foreign_key_to_auth_sessions_is_red(self):
        self.edit("    add column session_id uuid;",
                  "    add column session_id uuid references auth.sessions (id) on delete cascade;")
        self.assertTrue(self.only("C1"), self.red())

    def test_extra_index_is_red(self):
        target = self.root / NEW
        target.write_text(target.read_text(encoding="utf-8") +
                          "\ncreate index device_tokens_session_id_idx on public.device_tokens (session_id);\n",
                          encoding="utf-8")
        self.assertTrue(self.only("C2"), self.red())

    # -- C3 the binding comes from the request --------------------------------------------------

    def test_argument_supplied_binding_is_red(self):
        self.edit("create or replace function public.register_device_token(p_platform text, p_token text)",
                  "create or replace function public.register_device_token(p_platform text, p_token text, "
                  "p_session_id uuid)")
        self.edit("values (me, normalized_platform, normalized_token, public.current_auth_session_id())",
                  "values (me, normalized_platform, normalized_token, p_session_id)")
        red = self.red()
        self.assertTrue(self.only("C3"), red)
        self.assertTrue(any("p_session_id" in e for e in self.only("C3")), red)

    def test_missing_rebind_on_conflict_is_red(self):
        # A device that changed hands must not keep the previous owner's binding, or revoking that owner unsubscribes
        # somebody else's installation.
        self.edit("""            -- p02-028:begin
            -- The row moved between accounts, so it moved between sessions too; keeping a stale binding would
            -- make a revocation of the previous owner's session unsubscribe a device that is now somebody else's.
            -- Both sides of the upsert are written from the same reading of the request.
            session_id = excluded.session_id,
            -- p02-028:end
""", "")
        self.assertTrue(self.only("C3"), self.red())

    # -- C4 result-bearing ----------------------------------------------------------------------

    def test_void_unregister_is_red(self):
        self.edit("create function public.unregister_device_token(p_token text)\nreturns integer",
                  "create function public.unregister_device_token(p_token text)\nreturns void")
        self.assertTrue(self.only("C4"), self.red())

    def test_silent_short_token_is_red(self):
        self.edit("        return 0;", "        return;")
        self.assertTrue(any("bare `return;`" in e for e in self.only("C4")), self.red())

    def test_unscoped_delete_is_red(self):
        self.edit("""    delete from public.device_tokens
    where token = normalized_token
      and user_id = me;""", """    delete from public.device_tokens
    where token = normalized_token;""")
        self.assertTrue(self.only("C4"), self.red())

    # -- C5 the two revoke paths ----------------------------------------------------------------

    def test_missing_cleanup_in_revoke_one_is_red(self):
        self.edit("""    delete from public.device_tokens t
    where t.user_id = me
      and t.session_id = target.auth_session_id;
    get diagnostics push_removed = row_count;""", "")
        self.assertTrue(self.only("C5"), self.red())

    def test_sweeping_null_bindings_is_red(self):
        # `not in (...)`/`<>` over a set that may hold NULL silently changes which rows the bulk path removes.
        self.edit("""      and t.session_id is not null
      and t.session_id is distinct from current_session_id;""",
                  "      and t.session_id <> current_session_id;")
        self.assertTrue(self.only("C5"), self.red())

    def test_moving_the_decoded_meaning_is_red(self):
        # revoke_other_device_sessions' integer is decoded by the app as "sessions ended".
        self.edit("    return revoked_count;\nend;", "    return push_removed;\nend;")
        self.assertTrue(any("revoked_count" in e for e in self.only("C5")), self.red())

    def test_locking_read_removed_is_red(self):
        self.edit("""    for update;""", ";")
        self.assertTrue(any("for update" in e for e in self.only("C5")), self.red())

    def test_refusal_softened_is_red(self):
        self.edit("""        raise exception 'device_session_not_found' using errcode = 'MC029';""", "        return 0;")
        self.assertTrue(any("MC029" in e for e in self.only("C5")), self.red())

    # -- C6 the delta is the delta --------------------------------------------------------------

    def test_unrelated_change_in_a_borrowed_body_is_red(self):
        self.edit("        revoked_reason = 'user_revoked'\n    where d.id = target.id;",
                  "        revoked_reason = 'admin_revoked'\n    where d.id = target.id;")
        self.assertTrue(self.only("C6"), self.red())

    def test_a_comment_inside_the_delta_is_free(self):
        # Tolerance control: the diff reads bodies with comments stripped, so documenting the delta cannot be the
        # thing that turns this red. Only statements are compared.
        self.edit("    get diagnostics push_removed = row_count;",
                  "    get diagnostics push_removed = row_count;\n    -- one row per registration, which is what the app's list shows")
        self.assertEqual([], self.red(), self.red())

    def test_a_foreign_statement_in_a_borrowed_body_is_red(self):
        # Intolerance control, same rule from the other side: an added statement that is not about this cleanup has
        # to be reviewed as its own change, even when it hides inside the marked region's function.
        self.edit("    get diagnostics push_removed = row_count;",
                  "    get diagnostics push_removed = row_count;\n    raise notice 'device revoked';")
        self.assertTrue(self.only("C6"), self.red())

    # -- C7 reach ------------------------------------------------------------------------------

    def test_new_grant_on_the_table_is_red(self):
        target = self.root / NEW
        target.write_text(target.read_text(encoding="utf-8") +
                          "\ngrant select on public.device_tokens to anon;\n", encoding="utf-8")
        self.assertTrue(self.only("C7"), self.red())

    def test_redefining_the_mls_revoke_here_is_red(self):
        target = self.root / NEW
        target.write_text(target.read_text(encoding="utf-8") +
                          "\ncreate or replace function public.revoke_mls_device(p_device_id text, p_key_version integer)\n"
                          "returns void language plpgsql as $$ begin null; end; $$;\n", encoding="utf-8")
        self.assertTrue(any("P02-039" in e for e in self.only("C7")), self.red())

    def test_client_starting_to_decode_the_count_is_red(self):
        # Not a wrong statement, a decision that needs re-reading: the number becoming UI state is a product change.
        target = (self.root / "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/notification/"
                  "SupabaseNotificationRemoteDataSource.kt")
        text = target.read_text(encoding="utf-8")
        target.write_text(re.sub(r'(rpc\("unregister_device_token",[^\n]*\))',
                                 r'\1.decodeAs<Int>()', text, count=1), encoding="utf-8")
        self.assertTrue(self.only("C7"), self.red())

    # -- C8 the drop discipline ----------------------------------------------------------------

    def test_return_type_moved_without_a_drop_is_red(self):
        # This is the error the migration actually shipped with once: Postgres refuses the replace.
        self.edit("drop function if exists public.unregister_device_token(text);\n\ncreate function public.unregister_device_token(p_token text)",
                  "create or replace function public.unregister_device_token(p_token text)")
        self.assertTrue(any("changes a return type" in e for e in self.only("C8")), self.red())

    def test_dropped_function_without_regranted_acl_is_red(self):
        self.edit("""revoke execute on function public.unregister_device_token(text) from public, anon;
grant execute on function public.unregister_device_token(text) to authenticated;""", "")
        red = self.only("C8")
        self.assertEqual(2, len(red), red)
        self.assertTrue(all("42883" in e for e in red), red)

    def test_dropped_comment_is_reapplied(self):
        self.edit("""comment on function public.revoke_device_session(uuid) is
    'Signs one device out by revoking its refresh-token family and deleting its GoTrue session '
    '(ADR 0038). Also removes the push registrations bound to that session, and returns how many it '
    'removed; a device signed out from another phone cannot be trusted to unregister itself.';""", "")
        self.assertTrue(any("ADR 0038 comment" in e for e in self.only("C8")), self.red())

    def test_needless_drop_of_an_unchanged_signature_is_red(self):
        self.edit("create or replace function public.revoke_other_device_sessions()",
                  "drop function if exists public.revoke_other_device_sessions();\n\ncreate function public.revoke_other_device_sessions()")
        self.assertTrue(any("needless drop" in e for e in self.only("C8")), self.red())

    # -- the guard's own parser ----------------------------------------------------------------

    def test_body_of_a_replaced_function_is_not_read_from_a_grant_line(self):
        # `revoke execute on function public.unregister_device_token(text)` names the function and the argument list.
        # A file-grep for either would report it as a body change; the statement slicer must not.
        fx = guard.facts(self.root)
        self.assertIn("unregister_device_token", fx["new_funcs"])
        stmt = fx["new_funcs"]["unregister_device_token"]
        self.assertNotIn("grant execute", stmt, "the statement slice ran past the $$ terminator")
        self.assertIn("get diagnostics", stmt)

    def test_signatures_ignore_the_or_replace_prefix(self):
        old = "create function public.x(p_a text)\nreturns void\nas $$ begin null; end; $$;"
        new = "create or replace function public.x(p_a text)\nreturns void\nas $$ begin null; end; $$;"
        self.assertEqual(guard.signature(new), guard.signature(old))


if __name__ == "__main__":
    unittest.main()
