#!/usr/bin/env python3
"""Mutation suite for `tools/verify-mls-past-epoch-retention-and-history.py` (P04-033).

The acceptance is a negative claim — "this is not described as permanent loss" — and negative claims are the easiest
kind to certify wrongly, because the check passes when the detector is broken just as happily as when the property
holds. The tests therefore force each detector to fire in turn:

  - an epoch-driven deletion of messages (the failure the box exists to rule out)
  - an unattributed deletion (the classifier going blind rather than the tree going wrong)
  - a string that does describe loss
  - the loss of the "separate recovery choice" clause that keeps the honest sentence honest

and the direction tests, so the box cannot be ticked while one string still serves two different causes.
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
GATE_PATH = ROOT / "tools" / "verify-mls-past-epoch-retention-and-history.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_mls_past_epoch_retention_and_history", GATE_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


gate = _load_gate()


class StagedTree:
    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="p04-033-")
        self.root = Path(self._dir)
        shutil.copytree(ROOT / gate.MIGRATIONS, self.root / gate.MIGRATIONS)
        for rel in (gate.POLICY, gate.STRINGS, gate.DOC, gate.ROADMAP):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)
        # The gate reads ADR 0085 to tell a recorded option-B decision from an unexplained tick,
        # so the fixture must carry it or every "passes" case reports a missing decision.
        adr = "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md"
        (self.root / adr).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / adr, self.root / adr)

    def replace_all(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if old not in text:
            raise AssertionError(f"expected {old!r} in {rel}")
        path.write_text(text.replace(old, new), encoding="utf-8")

    def replace_once(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if text.count(old) != 1:
            raise AssertionError(f"expected exactly one {old!r} in {rel}, found {text.count(old)}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def add_migration(self, name: str, body: str) -> None:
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


class CleanTests(Base):
    def test_01_live_repository_passes(self) -> None:
        self.assertEqual(gate.findings(ROOT), [])

    def test_02_staged_copy_passes(self) -> None:
        self.assert_passes()

    def test_03_classification_split(self) -> None:
        buckets = gate.classify_deletions(self.tree.root)
        self.assertEqual(len(buckets["epoch_driven"]), 0)
        self.assertEqual(len(buckets["account_deletion"]), 3)
        self.assertEqual(len(buckets["dsar"]), 1)
        self.assertEqual(len(buckets["tombstone_ttl"]), 6)
        self.assertEqual(len(buckets["unattributed"]), 0)
        self.assertEqual(sum(len(v) for v in buckets.values()), gate.EXPECTED_DELETE_SITES)

    def test_04_policy_is_bounded_both_ways(self) -> None:
        policy = (self.tree.root / gate.POLICY).read_text(encoding="utf-8")
        self.assertEqual(gate.max_past_epochs(policy), gate.EXPECTED_MAX_PAST_EPOCHS)
        self.assertIn("KeepAllForbidden", policy)
        self.assertIn("MaxEpochsIsUnbounded", policy)


class EpochDeletionTests(Base):
    def test_10_epoch_driven_deletion_fails(self) -> None:
        self.tree.add_migration(
            "20990101000000_prune_by_epoch.sql",
            "create or replace function public.prune_old_epoch_messages()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    delete from public.messages m\n"
            "     where m.mls_epoch < (select max(epoch) - 5 from public.mls_group_commit_events);\n"
            "end;\n$$;\n",
        )
        self.assert_fails_with("reached by an epoch transition")

    def test_11_unattributed_deletion_fails(self) -> None:
        self.tree.add_migration(
            "20990101000000_opaque.sql",
            "create or replace function public.tidy()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    delete from public.messages where true;\n"
            "end;\n$$;\n",
        )
        self.assert_fails_with("could not be attributed")

    def test_12_removing_an_entitlement_site_moves_the_count(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/20261129120000_preserve_message_hidden.sql",
            "delete from public.messages m",
            "delete from public.archived_messages m",
        )
        self.assert_fails_with("not the recorded")


class PolicyTests(Base):
    def test_20_epoch_bound_change_fails(self) -> None:
        self.tree.replace_once(gate.POLICY, "const MAX_PAST_EPOCHS: usize = 5;", "const MAX_PAST_EPOCHS: usize = 9;")
        self.assert_fails_with("MAX_PAST_EPOCHS reads 9")

    def test_21_keep_all_refusal_removed_fails(self) -> None:
        # The variant is referenced in four places; the refusal is gone only when all of them go.
        path = self.tree.root / gate.POLICY
        path.write_text(
            path.read_text(encoding="utf-8").replace("KeepAllForbidden", "KeepAllAllowed"),
            encoding="utf-8",
        )
        self.assert_fails_with("KeepAll retention refusal is gone")

    def test_22_wall_clock_bound_removed_fails(self) -> None:
        self.tree.replace_once(gate.POLICY, "new(32, 1000)", "new(0, 0)")
        self.assert_fails_with("wall-clock retention bound")


class StringTests(Base):
    def test_30_permanent_loss_wording_fails(self) -> None:
        self.tree.replace_once(
            gate.STRINGS,
            "reaching earlier history is a separate recovery choice.",
            "earlier history is permanently lost.",
        )
        self.assert_fails_with("describes expired history as permanent loss")

    def test_31_recovery_choice_clause_required(self) -> None:
        self.tree.replace_once(
            gate.STRINGS,
            "reaching earlier history is a separate recovery choice.",
            "earlier history is out of reach.",
        )
        self.assert_fails_with("no longer names recovery as a separate choice")

    def test_32_loss_words_in_unrelated_strings_are_ignored(self) -> None:
        # A `permanently deleted` string about, say, a sticker pack must not trip a history check.
        self.tree.replace_once(
            gate.STRINGS,
            '<string name="chat_unavailable">This chat is not available.</string>',
            '<string name="sticker_pack_removed">This pack was permanently deleted.</string>',
        )
        self.assert_passes()


class DirectionTests(Base):
    # P04-033 closed on 2026-11-17 (ADR 0085 option B), so the box is `[x]` in the real tree.
    # These two directions are still worth pinning: they describe what the gate must do about a
    # ticked box, and they are the reason the recorded option-B decision is load-bearing. Each one
    # removes that decision first, then asserts the gate notices.

    def test_40_a_ticked_box_without_a_recorded_decision_fails(self) -> None:
        adr = "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md"
        self.tree.replace_all(adr, "flatters us", "a direction")
        self.assert_fails_with("neither the string nor ADR 0085 records what that costs")

    def test_41_tick_after_splitting_the_string_passes(self) -> None:
        """The alternative resolution: make the string name both causes."""
        self.tree.replace_once(
            gate.STRINGS,
            "This message was sent before this device joined the group, so it cannot be opened here.",
            "This message was sent before this device joined the group, or this device's expired epoch copy "
            "predates the retained window, so it cannot be opened here.",
        )
        adr = "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md"
        self.tree.replace_all(adr, "flatters us", "a direction")
        self.assert_passes()

    def test_42_missing_box_line_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [x] **P04-033 [IMPL]**", "- [ ] **P04-933 [IMPL]**")
        self.assert_fails_with("has no P04-033 box line")


class PageTests(Base):
    def test_50_missing_page_fails(self) -> None:
        (self.tree.root / gate.DOC).unlink()
        self.assert_fails_with(f"{gate.DOC} is missing")

    def test_51_page_figure_drift_fails(self) -> None:
        self.tree.replace_once(gate.DOC, "| **10** |", "| **ten** |")
        self.assert_fails_with("does not carry the measured value")

    def test_52_missing_policy_fails(self) -> None:
        (self.tree.root / gate.POLICY).unlink()
        self.assert_fails_with(f"{gate.POLICY} is missing")


class CliTests(Base):
    def test_60_report_prints_the_split(self) -> None:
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
        for label in ("MAX_PAST_EPOCHS", "delete-from-messages", "epoch_driven", "permanent-loss"):
            self.assertIn(label, output)

    def test_61_broken_tree_exits_one(self) -> None:
        self.tree.add_migration(
            "20990101000000_prune_by_epoch.sql",
            "delete from public.messages where mls_epoch < 3;\n",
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
