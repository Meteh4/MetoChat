#!/usr/bin/env python3
"""Mutation suite for `tools/verify-mls-server-side-commit-uniqueness.py` (P04-029).

This gate earned its tests the hard way: while it was being written it reported the wrong number for almost every
figure it measures. It missed constraints declared inside `create table`, counted `on conflict ... do update`
clauses belonging to unrelated tables in the same migration, and could not see a backfill guard that sits in the
`from (...)` clause before the `UPDATE`. Each of those is a named test below, because each one is a way the gate
could silently pass a tree it should refuse.

The suite stages only `supabase/migrations` plus the two Markdown files, so no test writes to the repository.
"""

from __future__ import annotations

import contextlib
import importlib.util
import io
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATE_PATH = ROOT / "tools" / "verify-mls-server-side-commit-uniqueness.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_mls_server_side_commit_uniqueness", GATE_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


gate = _load_gate()

SEQUENCE_MIGRATION = "20270118131700_mls_group_commit_sequence.sql"
LIFECYCLE_MIGRATION = "20261114143610_mls_group_lifecycle.sql"


class StagedTree:
    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="p04-029-")
        self.root = Path(self._dir)
        shutil.copytree(ROOT / gate.MIGRATIONS, self.root / gate.MIGRATIONS)
        for rel in (gate.DOC, gate.ROADMAP):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)

    def migration(self, name: str) -> Path:
        return self.root / gate.MIGRATIONS / name

    def replace_once(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if text.count(old) != 1:
            raise AssertionError(f"expected exactly one {old!r} in {rel}, found {text.count(old)}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def write_migration(self, name: str, body: str) -> None:
        (self.root / gate.MIGRATIONS / name).write_text(body, encoding="utf-8")

    def cleanup(self) -> None:
        shutil.rmtree(self._dir, ignore_errors=True)


class Base(unittest.TestCase):
    def setUp(self) -> None:
        self.tree = StagedTree()

    def tearDown(self) -> None:
        self.tree.cleanup()

    def assert_passes(self) -> None:
        self.assertEqual(gate.findings(self.tree.root), [])

    def assert_fails_with(self, needle: str) -> None:
        problems = gate.findings(self.tree.root)
        self.assertTrue(problems, "expected a finding, got a clean run")
        self.assertTrue(
            any(needle in problem for problem in problems),
            f"no finding contained {needle!r}; got {problems}",
        )


class CleanAndFigureTests(Base):
    def test_01_live_repository_passes(self) -> None:
        self.assertEqual(gate.findings(ROOT), [])

    def test_02_staged_copy_passes(self) -> None:
        self.assert_passes()

    def test_03_two_live_keys_and_one_retired(self) -> None:
        live, dropped = gate.unique_keys(self.tree.root)
        self.assertEqual(
            live,
            [
                "mls_group_commit_events_hash_unique",
                "mls_group_commit_events_sequence_unique",
            ],
        )
        self.assertEqual(dropped, ["mls_group_commit_events_group_matches_conversation"])

    def test_04_constraint_declared_inline_is_read_as_live(self) -> None:
        # The lifecycle migration declares its constraints inside `create table`, with no `add constraint` word.
        # A parser that only matches `add constraint` reports hash_unique as missing.
        state = gate.constraint_state(self.tree.root)
        self.assertEqual(state["mls_group_commit_events_hash_unique"][0], "live")

    def test_05_three_inserts_none_with_conflict(self) -> None:
        inserts = gate.insert_sites(self.tree.root)
        self.assertEqual(len(inserts), 3)
        self.assertEqual(sum(1 for _, _, has in inserts if has), 0)

    def test_06_backfill_is_not_a_runtime_update(self) -> None:
        runtime, backfill = gate.update_sites(self.tree.root)
        self.assertEqual((runtime, backfill), (0, 1))

    def test_07_overwrite_clauses_are_zero(self) -> None:
        self.assertEqual(gate.overwrite_clauses(self.tree.root), 0)


class AcceptanceTests(Base):
    def test_10_dropping_the_hash_key_fails(self) -> None:
        self.tree.write_migration(
            "20990101000000_drop_hash_unique.sql",
            "alter table public.mls_group_commit_events\n"
            "    drop constraint if exists mls_group_commit_events_hash_unique;\n",
        )
        self.assert_fails_with("is no longer a live constraint")

    def test_11_dropping_the_sequence_key_fails(self) -> None:
        self.tree.write_migration(
            "20990101000000_drop_seq_unique.sql",
            "alter table public.mls_group_commit_events\n"
            "    drop constraint if exists mls_group_commit_events_sequence_unique;\n",
        )
        self.assert_fails_with("mls_group_commit_events_sequence_unique is no longer live")

    def test_12_on_conflict_do_update_fails(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/" + SEQUENCE_MIGRATION,
            "    insert into public.mls_group_commit_events (",
            "    insert into public.mls_group_commit_events (",
        )
        body = self.tree.migration(SEQUENCE_MIGRATION).read_text(encoding="utf-8")
        mutated = body.replace(
            "    returning id, mls_group_commit_events.group_id",
            "    on conflict (conversation_id, group_id, commit_hash) do update set commit = excluded.commit\n"
            "    returning id, mls_group_commit_events.group_id",
            1,
        )
        self.tree.migration(SEQUENCE_MIGRATION).write_text(mutated, encoding="utf-8")
        self.assert_fails_with("carries an ON CONFLICT clause")

    def test_13_runtime_update_fails(self) -> None:
        self.tree.write_migration(
            "20990101000000_runtime_update.sql",
            "update public.mls_group_commit_events\n   set commit = 'rewritten'\n where commit_seq = 1;\n",
        )
        self.assert_fails_with("runtime UPDATE path(s)")

    def test_14_delete_fails(self) -> None:
        self.tree.write_migration(
            "20990101000000_delete.sql",
            "delete from public.mls_group_commit_events where commit_seq = 1;\n",
        )
        self.assert_fails_with("DELETE statement(s) target")

    def test_15_unrelated_on_conflict_in_the_same_migration_is_ignored(self) -> None:
        # The trap the gate originally fell into: a migration that merely mentions the events table also contains
        # ON CONFLICT DO UPDATE for other tables, and a file-scoped count reports a non-existent overwrite.
        self.tree.write_migration(
            "20990101000000_unrelated.sql",
            "-- mentions public.mls_group_commit_events only in a comment\n"
            "insert into public.device_tokens (user_id) values (1)\n"
            "on conflict (user_id) do update set updated_at = now();\n",
        )
        # The comment still makes this a "migration mentioning the table", which moves that figure from 11 to 12;
        # the page check is therefore expected to fire. What must NOT fire is an overwrite finding, and that is
        # the property this test exists for.
        problems = gate.findings(self.tree.root)
        self.assertFalse(
            any("ON CONFLICT" in problem or "runtime UPDATE" in problem or "DELETE" in problem for problem in problems),
            problems,
        )
        self.assertEqual(gate.overwrite_clauses(self.tree.root), 0)


class DemandWordingTests(Base):
    def test_20_restoring_the_epoch_key_fails(self) -> None:
        self.tree.write_migration(
            "20990101000000_readd_epoch_key.sql",
            "alter table public.mls_group_commit_events\n"
            "    add constraint mls_group_commit_events_group_matches_conversation "
            "unique (conversation_id, group_id, epoch);\n",
        )
        self.assert_fails_with("is not recorded as dropped")

    def test_21_tick_without_amending_the_demand_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-029 [IMPL]**", "- [x] **P04-029 [IMPL]**")
        self.assert_fails_with("is ticked while its demand still says")

    def test_22_amended_demand_plus_tick_passes(self) -> None:
        self.tree.replace_once(
            gate.ROADMAP,
            "Add server-side uniqueness for group/epoch/commit identity.",
            "Add server-side uniqueness for group/commit/sequence identity.",
        )
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-029 [IMPL]**", "- [x] **P04-029 [IMPL]**")
        self.assert_passes()

    def test_23_amended_demand_but_still_open_fails(self) -> None:
        self.tree.replace_once(
            gate.ROADMAP,
            "Add server-side uniqueness for group/epoch/commit identity.",
            "Add server-side uniqueness for group/commit/sequence identity.",
        )
        self.assert_fails_with("the gate cannot find a reason to refuse the tick")

    def test_24_missing_box_line_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-029 [IMPL]**", "- [ ] **P04-929 [IMPL]**")
        self.assert_fails_with("has no P04-029 box line")


class PageTests(Base):
    def test_30_missing_page_fails(self) -> None:
        (self.tree.root / gate.DOC).unlink()
        self.assert_fails_with(f"{gate.DOC} is missing")

    def test_31_page_without_a_measured_value_fails(self) -> None:
        self.tree.replace_once(gate.DOC, "| **11** |", "| **eleven** |")
        self.assert_fails_with("does not carry the measured value")

    def test_32_missing_migrations_directory_fails(self) -> None:
        shutil.rmtree(self.tree.root / gate.MIGRATIONS)
        self.assert_fails_with(f"{gate.MIGRATIONS} is missing")


class CliTests(Base):
    def test_40_report_prints_every_figure(self) -> None:
        buffer = io.StringIO()
        argv = sys.argv
        try:
            sys.argv = ["gate", "--report", "--root", str(self.tree.root)]
            with contextlib.redirect_stdout(buffer):
                code = gate.main()
        finally:
            sys.argv = argv
        output = buffer.getvalue()
        self.assertEqual(code, 0)
        for label in (
            "migrations mentioning the table",
            "live UNIQUE keys",
            "dropped UNIQUE keys",
            "INSERT sites",
            "UPDATE statements",
            "DELETE statements",
            "ON CONFLICT DO UPDATE",
        ):
            self.assertIn(label, output)

    def test_41_report_exits_one_on_a_broken_tree(self) -> None:
        self.tree.write_migration(
            "20990101000000_delete.sql",
            "delete from public.mls_group_commit_events where commit_seq = 1;\n",
        )
        buffer = io.StringIO()
        argv = sys.argv
        try:
            sys.argv = ["gate", "--root", str(self.tree.root)]
            with contextlib.redirect_stdout(buffer):
                code = gate.main()
        finally:
            sys.argv = argv
        self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
