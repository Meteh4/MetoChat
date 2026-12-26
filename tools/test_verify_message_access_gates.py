"""Each rule of the P03-098 message-gate guard has to be able to fail, and on the shape it names.

The cases copy the real migration directory and doctor one file, rather than inventing a two-file fixture. That
matters more here than usual: this guard's content is a *replay* — grants, view options, redefinition order, RLS
statements — and a synthetic root would pass for the wrong reason. No `create table public.messages` in the copy
means no RLS to require, which would make the invoker branch vacuous while looking like a pass.

Two cases exist because the guard was wrong before it was right. ``view_option_dropped`` encodes the finding that
``with (security_invoker = true)`` sits between the view's name and its ``as``, so a pattern demanding they be
adjacent finds no views at all; ``body_cannot_be_bounded`` encodes the other one, where a body cut at a
column-zero keyword made three intact membership checks look like dropped gates. Both are silent-wrong failure
modes: the tool reports fewer problems instead of none.
"""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-message-access-gates.py")
SPEC = importlib.util.spec_from_file_location("verify_message_access_gates", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"
failures: list[str] = []
_original_fail = guard.fail


def _record(message: str) -> None:
    failures.append(message)
    # Do NOT print through the original: every fixture here builds a tree that is supposed to
    # be refused, and an expected `FAIL: ...` line is indistinguishable from a real test
    # failure when a discover run scans for `^FAIL`. Keep the exit if the guard relied on it.
    raise SystemExit(1)


guard.fail = _record


def copy_root():
    """A scratch root holding the whole migration history, oldest first, byte for byte."""
    root = Path(tempfile.mkdtemp(prefix="p03-098-"))
    target = root / "supabase" / "migrations"
    target.mkdir(parents=True)
    for path in sorted(MIGRATIONS.glob("*.sql")):
        (target / path.name).write_text(path.read_text(encoding="utf-8"), encoding="utf-8")
    return root


def edit_file(name, old, new):
    root = copy_root()
    path = root / "supabase" / "migrations" / name
    text = path.read_text(encoding="utf-8")
    assert text.count(old) == 1, f"{name}: sample matched {text.count(old)}x: {old[:70]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def edit_function(fn, old, new):
    """Replace inside one function definition only.

    The gate lines in these migrations repeat across functions in the same file (`select 1 from
    public.conversation_participants cp` appears four times in 20270118120200 alone), so a file-wide uniqueness
    assert would either fail or mutate the wrong body. The tool reads definitions by bounded span, so the test
    edits the same span it is checking — otherwise the case can pass by hitting a neighbour.
    """
    root = copy_root()
    import re

    latest = None
    for path in sorted(MIGRATIONS.glob("*.sql")):
        text = path.read_text(encoding="utf-8")
        for match in re.finditer(rf"create\s+(?:or\s+replace\s+)?function\s+public\.{fn}\s*\(", text, re.I):
            start = text.find("$", match.end())
            tag = re.match(r"(\$\w*)?\$\$", text[start:])
            latest = (path, text, start, tag.group(0)) if tag else latest
    if latest is None:
        raise AssertionError(f"no dollar-quoted definition of public.{fn} found")
    path, text, start, tag = latest
    body_start = start + len(tag)
    body_end = text.find(tag, body_start)
    body = text[body_start:body_end]
    if body.count(old) != 1:
        raise AssertionError(f"public.{fn} in {path.name}: sample matched {body.count(old)}x: {old[:60]!r}")
    target = root / "supabase" / "migrations" / path.name
    full = target.read_text(encoding="utf-8")
    # same span, recomputed on the copy: identical bytes by construction
    assert full.count(body) == 1, f"{path.name}: body is not unique, refusing to guess which copy to edit"
    target.write_text(full.replace(body, body.replace(old, new, 1), 1), encoding="utf-8")
    return root


def append_migration(sql):
    root = copy_root()
    last = sorted((root / "supabase" / "migrations").glob("*.sql"))[-1]
    stamp = f"{int(last.stem[:14]) + 1:014}"
    (root / "supabase" / "migrations" / f"{stamp}_test_case.sql").write_text(sql, encoding="utf-8")
    return root


def run(root):
    failures.clear()
    try:
        guard.run(root, quiet=True)
    except SystemExit:
        pass
    return list(failures)


class GateCases(unittest.TestCase):
    maxDiff = None

    def assert_fails(self, root, needle):
        found = run(root)
        self.assertTrue(
            any(needle in message for message in found),
            f"expected a failure naming {needle!r}, got {found}",
        )

    def test_the_shipped_history_satisfies_every_rule(self):
        # Positive control: without it, a guard that never fires and a guard that is correct look identical.
        self.assertEqual([], run(ROOT))

    def test_an_ungated_client_reachable_definer_is_detected(self):
        # send_encrypted_message is definer and holds its membership check inline; removing the relation turns the
        # guard's whole premise into a hole, so this is the case the file exists for.
        root = edit_function(
            "send_encrypted_message",
            "from public.conversation_participants cp",
            "from public.some_other_table cp",
        )
        self.assert_fails(root, "send_encrypted_message")

    def test_a_grant_to_an_exempted_owner_side_function_is_detected(self):
        # The exemption list is a decision, so the guard has to notice when the decision stops being true. Live
        # today: has_function_privilege('authenticated', 'retention_run') is false.
        root = append_migration("grant execute on function public.retention_run() to authenticated;\n")
        self.assert_fails(root, "retention_run")

    def test_a_same_signature_redefinition_that_drops_the_gate_is_detected(self):
        # The P03-094 concern, framed correctly: same name, same signature, weaker body, and no second overload a
        # caller could resolve to — so a deploy replaces the deployed predicate instead of adding a choice.
        # Deliberately *one form swapped for another*, not the gate removed: a body with no gate at all is
        # caught by G1 first and the run stops there, so this case would prove nothing about G3. Keeping a
        # different accepted form present is what isolates the regression rule — the read is still gated, but it
        # is gated on less than it was, and nothing in a review of the new file alone would say so.
        root = append_migration(
            "create or replace function public.get_messages(\n"
            "    p_conversation_id uuid,\n"
            "    p_before_created_at timestamptz default null,\n"
            "    p_before_id uuid default null,\n"
            "    p_limit integer default 50\n"
            ")\n"
            "returns table(id uuid)\n"
            "language sql\n"
            "as $$\n"
            "    select m.id\n"
            "      from public.messages m\n"
            "     where public.is_conversation_participant(p_conversation_id);\n"
            "$$;\n"
        )
        self.assert_fails(root, "drops the conversation_participants gate")

    def test_a_message_view_that_loses_security_invoker_is_detected(self):
        newest = max(
            p.name
            for p in MIGRATIONS.glob("*.sql")
            if "with (security_invoker = true)" in p.read_text(encoding="utf-8")
        )
        root = edit_file(
            newest,
            "create or replace view public.message_details\nwith (security_invoker = true)\nas",
            "create or replace view public.message_details\nas",
        )
        self.assert_fails(root, "message_details")

    def test_a_body_that_cannot_be_bounded_is_refused_rather_than_guessed(self):
        # G0. A tool that searched forward for the next `$` would read the following function's body and certify a
        # gate that the mutation just removed.
        root = append_migration(
            "create or replace function public.some_sql_helper() returns int\n"
            "language sql\n"
            "as 'select 1';\n"
            "create or replace function public.next_one() returns int\n"
            "language plpgsql\n"
            "as $$\nbegin\n    return 1;\nend;\n$$;\n"
        )
        self.assert_fails(root, "no dollar-quoted body")

    def test_a_view_with_options_before_as_is_still_seen(self):
        # The inverse of the previous trap: the option form must parse, or the view rule is decoration.
        guard.views(ROOT)
        self.assertIn("message_details", guard.views_invoker, "the security_invoker option was not read at all")
        self.assertTrue(guard.views_invoker["message_details"])
        bases = guard.views(ROOT).get("message_details", set())
        self.assertIn("messages", bases, f"view bases resolved to {bases}")


if __name__ == "__main__":
    unittest.main()
