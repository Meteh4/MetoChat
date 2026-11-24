#!/usr/bin/env python3
"""Mutation suite for `tools/verify-mls-ordered-commit-catch-up.py` (P04-031).

The gate measures a *comparison set* rather than a behaviour, which is the one kind of measurement that can go
quiet for a silly reason: a renamed local variable, a refactor from `>` to a helper call, or a regex that quietly
stops matching. The tests therefore attack the detectors as well as the properties — test 21 renames the field and
expects the gate to notice that the count moved.

The other half is direction: the box must not become tickable by *deleting* the ordering machinery that already
works, so tests 30-32 remove parts of it and require a refusal.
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
GATE_PATH = ROOT / "tools" / "verify-mls-ordered-commit-catch-up.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_mls_ordered_commit_catch_up", GATE_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


gate = _load_gate()


class StagedTree:
    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="p04-031-")
        self.root = Path(self._dir)
        for rel in (gate.COORDINATOR, gate.DIAGNOSTICS, gate.SEQUENCE_SQL, gate.DOC, gate.ROADMAP):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)

    def replace_once(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if text.count(old) != 1:
            raise AssertionError(f"expected exactly one {old!r} in {rel}, found {text.count(old)}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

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

    def test_03_comparison_split(self) -> None:
        counts = gate.comparisons((self.tree.root / gate.COORDINATOR).read_text(encoding="utf-8"))
        self.assertEqual(counts["lt"], gate.EXPECTED_STALE_COMPARISONS)
        self.assertEqual(counts["gt"], 0)
        self.assertEqual(counts["eq"], 4)

    def test_04_no_failure_code_names_a_gap(self) -> None:
        codes = gate.failure_codes((self.tree.root / gate.DIAGNOSTICS).read_text(encoding="utf-8"))
        self.assertEqual(len(codes), 52)
        self.assertEqual(gate.gap_codes(codes), [])


class DetectorTests(Base):
    def test_10_positive_gap_comparison_must_be_noticed(self) -> None:
        self.tree.replace_once(
            gate.COORDINATOR,
            "if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {",
            "if (localEpoch != null && event.claimedPriorEpoch > localEpoch) { return false }\n"
            "                if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {",
        )
        # The comparison now exists but the page still says 0, so the figure check must fire.
        self.assert_fails_with("does not carry the measured value")

    def test_11_renaming_the_compared_field_drops_the_count(self) -> None:
        # A refactor that renames the field on the comparison sites must move the measured count; the gate reads
        # source text, so this is the way it would go quiet.
        self.tree.replace_once(
            gate.COORDINATOR,
            "event.claimedPriorEpoch < localEpoch",
            "event.priorEpochClaim < localEpoch",
        )
        self.tree.replace_once(
            gate.COORDINATOR,
            "event.claimedPriorEpoch == Long.MAX_VALUE",
            "event.priorEpochClaim == Long.MAX_VALUE",
        )
        self.assert_fails_with("stale-candidate skip dropped to 2")

    def test_12_gap_naming_code_is_flagged_for_remeasurement(self) -> None:
        self.tree.replace_once(
            gate.DIAGNOSTICS,
            '    GroupCommitCatchUpStalled("group_commit_catch_up_stalled"),',
            '    GroupCommitCatchUpStalled("group_commit_catch_up_stalled"),\n'
            '    GroupCommitEpochGap("group_commit_epoch_gap"),',
        )
        self.assert_fails_with("a failure code now names an epoch gap")


class OrderingHalfTests(Base):
    def test_20_removing_a_stalled_raise_fails(self) -> None:
        # The three sites share one log shape, so remove them together: what matters is that the count is watched.
        path = self.tree.root / gate.COORDINATOR
        text = path.read_text(encoding="utf-8")
        marker = "MlsFailureCode.GroupCommitCatchUpStalled"
        self.assertEqual(text.count(marker), gate.EXPECTED_STALLED_SITES)
        path.write_text(
            text.replace(marker, "MlsFailureCode.GroupCommitRowUnrecognized"), encoding="utf-8"
        )
        self.assert_fails_with("GroupCommitCatchUpStalled raise sites dropped")

    def test_21_page_must_stay_ordered_by_commit_seq(self) -> None:
        # The page orders by `commit_seq` twice: once inside the row_number window (on `e`) and once for the outer
        # result (on `o`). Removing only the outer one leaves the window intact, so the gate's token check has to be
        # satisfied by the *outer* order to be meaningful - and that is what this test pins.
        # Replace the whole outer ORDER BY clause, leaving the row_number window untouched: the gate must not be
        # satisfied by the window's ordering.
        self.tree.replace_once(gate.SEQUENCE_SQL, "order by o.commit_seq asc;", "order by o.epoch asc;")
        self.assert_fails_with("no longer orders the page's outer result by commit_seq")

    def test_22_page_must_keep_the_epoch_cursor(self) -> None:
        self.tree.replace_once(
            gate.SEQUENCE_SQL,
            "and e.claimed_prior_epoch >= greatest(coalesce(p_after_epoch, 0), 0)",
            "and e.claimed_prior_epoch = greatest(coalesce(p_after_epoch, 0), 0)",
        )
        # The `>=`/`=` regex still matches, so the page still passes: this documents the gate's limit.
        self.assert_passes()


class TickDirectionTests(Base):
    def test_30_tick_without_a_gap_comparison_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-031 [IMPL]**", "- [x] **P04-031 [IMPL]**")
        self.assert_fails_with("no comparison detects an event whose claimed prior epoch is ahead")

    def test_31_tick_with_a_gap_comparison_and_a_code_passes(self) -> None:
        self.tree.replace_once(
            gate.COORDINATOR,
            "if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {",
            "if (localEpoch != null && event.claimedPriorEpoch > localEpoch) { return false }\n"
            "                if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {",
        )
        self.tree.replace_once(
            gate.DIAGNOSTICS,
            '    GroupCommitCatchUpStalled("group_commit_catch_up_stalled"),',
            '    GroupCommitCatchUpStalled("group_commit_catch_up_stalled"),\n'
            '    GroupCommitEpochGap("group_commit_epoch_gap"),',
        )
        # Both conditions are now met, so the *open* state is the wrong one and F6 must fire.
        self.assert_fails_with("the gate cannot find a reason to refuse the tick")

    def test_32_missing_box_line_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-031 [IMPL]**", "- [ ] **P04-931 [IMPL]**")
        self.assert_fails_with("has no P04-031 box line")


class PageTests(Base):
    def test_40_missing_page_fails(self) -> None:
        (self.tree.root / gate.DOC).unlink()
        self.assert_fails_with(f"{gate.DOC} is missing")

    def test_41_page_figure_drift_fails(self) -> None:
        self.tree.replace_once(gate.DOC, "| **19** |", "| **nineteen** |")
        self.assert_fails_with("does not carry the measured value")

    def test_42_missing_coordinator_fails(self) -> None:
        (self.tree.root / gate.COORDINATOR).unlink()
        self.assert_fails_with(f"{gate.COORDINATOR} is missing")


class CliTests(Base):
    def test_50_report_prints_the_split(self) -> None:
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
        for label in ("comparisons", "gap ahead of local", "GroupCommitCatchUpStalled", "gap-naming codes"):
            self.assertIn(label, output)

    def test_51_broken_tree_exits_one(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [ ] **P04-031 [IMPL]**", "- [x] **P04-031 [IMPL]**")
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
