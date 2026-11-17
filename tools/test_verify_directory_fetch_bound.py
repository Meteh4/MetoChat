"""Mutation cases for the directory-fetch bound gate (P02-038).

The sibling guard tests' bargain: copy the tree, break exactly one thing, require the predicted rule to fire and its
neighbours to stay quiet. This box's cases cluster around the three ways a size limit goes wrong in a set that a
membership decision reads:

  - the bound trims the answer instead of refusing it, which is precisely the partial-read failure
    `tools/verify-mls-directory-completeness.py` was written to catch, and would make this gate's PASS a lie about
    the other one;
  - the probe counts something other than what the read returns, so the valve opens on the wrong pressure — the
    mutation that every "does a refusal exist" check is blind to; and
  - the ceiling stops being one value: a second literal, a raised group cap that nothing re-derives against, or a
    client that starts naming the bound (which would also mean a Gradle result is owed and none exists).

The first three cases guard the gate itself: a green tree has to be green for the right reason, a missing
migration file has to be a finding that names where to look, and an assertion that can never fire is
indistinguishable from a guarantee — which is how one case below was written wrong and reported red for a file
that was never touched. Every rule here is shown red at least once.
"""

from __future__ import annotations

import importlib.util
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


guard = load("verify_directory_fetch_bound", ROOT / "tools" / "verify-directory-fetch-bound.py")

NEW = Path(guard.NEW)
ORIG = Path(guard.ORIG)
CLIENT = Path(guard.CLIENT)
COORD = Path(guard.COORD)

PROBE = "        limit public.mls_directory_row_limit() + 1"
REFUSAL = "        raise exception 'mls_directory_too_large' using errcode = 'EE035';"
COMPARISON = "    if directory_rows > public.mls_directory_row_limit() then"
ORDERING = "     order by d.user_id, d.device_id, d.key_version desc;"


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / "supabase").mkdir(parents=True)
        shutil.copytree(ROOT / "supabase/migrations", self.root / "supabase/migrations")
        for rel in (CLIENT, COORD):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, target)

    # -- helpers -------------------------------------------------------------------------------

    def red(self) -> list[str]:
        return guard.check(self.root)[0]

    def only(self, rule: str) -> list[str]:
        return [e for e in self.red() if e.startswith(rule)]

    def edit(self, old: str, new: str = "", count: int = 1, rel: Path = NEW) -> None:
        target = self.root / rel
        text = target.read_text(encoding="utf-8")
        assert text.count(old) == count, (
            f"anchor matched {text.count(old)}x, expected {count}x, in {rel.name}: {old[:70]!r}"
        )
        target.write_text(text.replace(old, new, count), encoding="utf-8")

    def move_probe_after_answer(self) -> None:
        start = None
        text = (self.root / NEW).read_text(encoding="utf-8")
        lines = text.splitlines(keepends=True)
        for i, line in enumerate(lines):
            if "p02-038:begin" in line:
                start = i
            if "p02-038:end" in line:
                block = "".join(lines[start: i + 1])
                rest = "".join(lines[:start] + lines[i + 1:])
                anchor = ORDERING + "\n"
                assert rest.count(anchor) == 1
                rest = rest.replace(anchor, anchor + block)
                (self.root / NEW).write_text(rest, encoding="utf-8")
                return
        self.fail("the probe block markers are gone from the migration")

    # -- the baseline --------------------------------------------------------------------------

    def test_shipped_tree_is_green(self):
        self.assertEqual([], self.red(), "the repository as it stands must pass this gate")

    def test_missing_migration_is_a_finding_not_a_traceback(self):
        (self.root / NEW).unlink()
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertTrue(red[0].startswith("B0"), red)
        self.assertIn("20270118131600", red[0])

    def test_missing_source_of_the_borrowed_definition_is_reported(self):
        (self.root / ORIG).unlink()
        red = self.red()
        self.assertTrue(any(e.startswith("B0") and "20270118124700" in e for e in red), red)

    # -- B1: the ceiling is one immutable literal, documented with the box that needed it ------

    def test_absent_ceiling_function_is_red(self):
        start = (self.root / NEW).read_text(encoding="utf-8").index("create or replace function public.mls_directory_row_limit")
        text = (self.root / NEW).read_text(encoding="utf-8")
        end = text.index("$$;", start) + 3
        (self.root / NEW).write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(self.only("B1"), self.red())

    def test_ceiling_that_is_an_expression_is_red(self):
        self.edit("    select 10000\n", "    select 10000 * 1\n")
        self.assertTrue(any("one literal" in e for e in self.only("B1")), self.red())

    def test_a_different_number_is_red(self):
        self.edit("    select 10000\n", "    select 8000\n")
        red = self.only("B1")
        self.assertEqual(1, len(red), self.red())
        self.assertIn("re-derive", red[0])

    def test_a_mutable_ceiling_is_red(self):
        self.edit("immutable\n", "")
        self.assertTrue(any("immutable" in e for e in self.only("B1")), self.red())

    def test_a_ceiling_that_resolves_through_search_path_is_red(self):
        self.edit("set search_path = ''\nas $$\n    select 10000", "as $$\n    select 10000")
        self.assertTrue(any("search_path" in e for e in self.only("B1")), self.red())

    def test_undocumented_ceiling_is_red(self):
        start = (self.root / NEW).read_text(encoding="utf-8").index("comment on function public.mls_directory_row_limit")
        text = (self.root / NEW).read_text(encoding="utf-8")
        end = text.index("';", start) + 2
        (self.root / NEW).write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(any("where it came from" in e for e in self.only("B1")), self.red())

    def test_ceiling_comment_that_stops_citing_the_box_is_red(self):
        self.edit("'P02-038: the largest row count", "'the largest row count")
        self.assertTrue(any("P02-038" in e for e in self.only("B1")), self.red())

    # -- B2: the refusal is typed and unique ---------------------------------------------------

    def test_an_untyped_refusal_is_red(self):
        self.edit(REFUSAL, "        raise exception 'too many rows';")
        self.assertEqual(1, len(self.only("B2")), self.red())

    def test_a_recycled_error_code_is_red(self):
        # EE035 has to belong to this refusal alone: the client resolves (rpc, code) pairs, and a shared code
        # reports somebody else's problem to the user. Proven by putting the code in a sibling migration.
        self.edit("'EE007'", "'EE035'", rel=ORIG)
        red = self.only("B2")
        self.assertEqual(1, len(red), self.red())
        self.assertIn(ORIG.name, red[0])

    # -- B3: the bound runs before the answer, and it is bounded too --------------------------

    def test_an_unbounded_probe_is_red(self):
        self.edit(PROBE, "")
        self.assertTrue(any("the same work the box is trying to refuse" in e for e in self.only("B3")), self.red())

    def test_a_probe_without_the_extra_row_is_red(self):
        self.edit(PROBE, "        limit public.mls_directory_row_limit()")
        self.assertTrue(any("+ 1" in e for e in self.only("B3")), self.red())

    def test_off_by_one_comparison_is_red(self):
        self.edit(COMPARISON, "    if directory_rows >= public.mls_directory_row_limit() then")
        self.assertTrue(any("off by one row" in e for e in self.only("B3")), self.red())

    def test_comparison_against_a_literal_is_red(self):
        self.edit(COMPARISON, "    if directory_rows > 10000 then")
        self.assertTrue(any("moves the ceiling" in e for e in self.only("B3")), self.red())

    def test_probe_after_the_answer_is_red(self):
        self.move_probe_after_answer()
        self.assertTrue(any("already be on the wire" in e for e in self.only("B3")), self.red())

    def test_counting_the_wrong_thing_is_red(self):
        self.edit("    select count(*)\n      into directory_rows", "    select count(user_id)\n      into directory_rows")
        self.assertTrue(any("not derived from the count of the answer" in e for e in self.only("B3")), self.red())

    def test_a_split_answer_is_red(self):
        self.edit("    return query\n    select d.user_id,", "    return query\n    select d.user_id, d.device_id from dual;\n    return query\n    select d.user_id,")
        red = self.only("B3") + self.only("B4")
        self.assertTrue(red, self.red())

    # -- B4: the probe counts exactly the set the read returns ---------------------------------

    def test_a_probe_over_a_narrower_predicate_is_red(self):
        # The interesting case: adding `and d.lifecycle = 'active'` to the count only. The valve would then open
        # for history-heavy accounts only after the expensive part of the read has run — and it would no longer
        # describe the answer's size at all.
        text = (self.root / NEW).read_text(encoding="utf-8")
        old = "         where cp.conversation_id = p_conversation_id\n         limit "
        assert text.count(old) == 1
        (self.root / NEW).write_text(
            text.replace(old, "         where cp.conversation_id = p_conversation_id and d.lifecycle = 'active'\n         limit "),
            encoding="utf-8",
        )
        red = self.only("B4")
        self.assertEqual(1, len(red), self.red())
        self.assertIn("narrowed copy", red[0])

    def test_a_probe_over_a_different_relation_is_red(self):
        # The other direction: the count stops being a count of the answer's rows at all. Counting the whole
        # directory table is the shape a `select count(*) from mls_devices` shortcut takes, and it is the
        # mutation a "does a refusal exist" check cannot see.
        text = (self.root / NEW).read_text(encoding="utf-8")
        old = ("        select 1\n          from public.conversation_participants cp\n"
               "          join public.mls_devices d on d.user_id = cp.user_id\n"
               "         where cp.conversation_id = p_conversation_id\n")
        assert text.count(old) == 1, "the shipped probe no longer reads the way this case assumes"
        (self.root / NEW).write_text(
            text.replace(old, "        select 1\n          from public.mls_devices d\n"),
            encoding="utf-8",
        )
        red = self.only("B4")
        self.assertEqual(1, len(red), self.red())
        self.assertIn("exactly twice", red[0])

    def test_a_reordered_answer_is_red(self):
        self.edit(ORDERING, "     order by d.lifecycle;")
        self.assertTrue(any("deterministically" in e or "order by" in e for e in self.only("B4")), self.red())

    # -- B5: the answer itself is untouched ----------------------------------------------------

    def test_limit_on_the_answer_is_red_here_too(self):
        # Not enough that the completeness gate catches this: if only D3 objected, this gate would green-light a
        # migration that turns the refusal into a prefix.
        self.edit(ORDERING, "     order by d.user_id, d.device_id, d.key_version desc\n     limit 500;")
        red = self.only("B5") + self.only("B7")
        self.assertTrue(any("partial read presented as complete" in e for e in red), red)

    def test_a_renamed_column_is_red(self):
        self.edit("    signing_key_fingerprint text,\n    lifecycle text\n)", "    signing_key_fingerprint text,\n    state text\n)")
        self.assertTrue(any("the returned column" in e for e in self.only("B5")), self.red())

    def test_a_new_argument_is_red(self):
        self.edit("get_mls_conversation_devices(p_conversation_id uuid)\nreturns table",
                  "get_mls_conversation_devices(p_conversation_id uuid, p_page integer)\nreturns table")
        self.assertTrue(any("may not add an argument" in e for e in self.only("B5")), self.red())

    def test_dropping_the_function_is_red(self):
        self.edit("create or replace function public.get_mls_conversation_devices",
                  "drop function if exists public.get_mls_conversation_devices(uuid);\ncreate or replace function public.get_mls_conversation_devices")
        self.assertTrue(any("silently resets" in e for e in self.only("B5")), self.red())

    def test_regranting_the_acl_is_red(self):
        self.edit("notify pgrst, 'reload schema';",
                  "revoke all on function public.get_mls_conversation_devices(uuid) from public, anon;\nnotify pgrst, 'reload schema';")
        self.assertTrue(any("needless drop" in e or "silently resets" in e for e in self.only("B5")), self.red())

    # -- B6: one literal, and the caps it is derived from still stand --------------------------

    def test_a_second_copy_of_the_number_is_red(self):
        self.edit(PROBE, "        limit 10000 + 1")
        self.assertEqual(1, len(self.only("B6")), self.red())

    def test_a_raised_group_cap_without_a_rederivation_is_red(self):
        self.edit("if invited_count + 1 > 100 then", "if invited_count + 1 > 500 then", rel=Path(guard.GROUPS))
        self.assertTrue(any("re-derived" in e for e in self.only("B6")), self.red())

    def test_a_lost_leaf_check_is_red(self):
        self.edit("constraint mls_conversation_groups_leaf_count_bounded check (leaf_count between 1 and 150)",
                  "constraint mls_conversation_groups_leaf_count_bounded check (leaf_count between 1 and 1500)",
                  rel=Path(guard.LIFECYCLE))
        self.assertTrue(any("leaf CHECK" in e for e in self.only("B6")), self.red())

    # -- B7: the redefinition is additive ------------------------------------------------------

    def test_losing_a_borrowed_refusal_is_red(self):
        self.edit("        raise exception 'conversation_not_found' using errcode = 'EE007';\n", "")
        self.assertTrue(any("20270118124700" in e for e in self.only("B7")), self.red())

    def test_a_line_this_box_does_not_own_is_red(self):
        self.edit(COMPARISON, "        perform public.some_other_thing();\n" + COMPARISON)
        red = self.only("B7")
        self.assertTrue(any("unexplained" in e for e in red), self.red())

    # -- B8: the client still fails closed, and cannot tune the ceiling ------------------------

    def test_a_client_that_stops_reading_the_directory_is_red(self):
        self.edit('"get_mls_conversation_devices",', '"get_mls_conversation_devices_v2",', rel=CLIENT)
        self.assertTrue(any("who reads the directory changed" in e for e in self.only("B8")), self.red())

    def test_a_caller_that_swallows_the_failure_is_red(self):
        text = (self.root / COORD).read_text(encoding="utf-8")
        old = "            is AppResult.Failure -> {\n                log.w { \"[MLS-DIAG] committed leaf directory unavailable code=${MlsFailureCode.RemoteRefused.value}\" }\n                return null\n            }"
        assert text.count(old) == 1, "the coordinator's failure branch no longer reads the way this case assumes"
        (self.root / COORD).write_text(text.replace(old, "            is AppResult.Failure -> Unit"), encoding="utf-8")
        self.assertTrue(any("never as 'directory empty'" in e for e in self.only("B8")), self.red())

    def test_a_client_naming_the_ceiling_is_red(self):
        # Either the app starts tuning a server-side bound, or a Gradle result is owed for this box and none is
        # recorded. Both are red here, in the same way.
        text = (self.root / CLIENT).read_text(encoding="utf-8")
        anchor = "internal fun toConversationDeviceEntry("
        assert text.count(anchor) >= 1, "the mapper this case anchors on has moved"
        (self.root / CLIENT).write_text(
            text.replace(anchor, "private const val MLS_DIRECTORY_ROW_LIMIT = mls_directory_row_limit\n\n" + anchor, 1),
            encoding="utf-8",
        )
        red = self.only("B8")
        self.assertTrue(any("Gradle" in e or "tuning a server-side bound" in e for e in red), self.red())


if __name__ == "__main__":
    unittest.main()
