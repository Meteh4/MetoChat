#!/usr/bin/env python3
"""Tests for `tools/sync-roadmap-pins.py`.

The script rewrites line numbers across many files, which makes it the most dangerous tool in `tools/`: a wrong
attribution silently repoints an evidence page at a different box, and nothing would fail until somebody read the
prose. The tests therefore concentrate on the places where it must *not* act — ambiguous attribution, historical
documents, non-P04 citations — as much as on the rewrites it must perform.
"""

from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "tools" / "sync-roadmap-pins.py"

ROADMAP = """# Roadmap

## P04

- [ ] **P04-001 [IMPL]** first demand.
- [ ] **P04-002 [IMPL]** second demand.
- [x] **P04-003 [IMPL]** third demand.

## P05

- [ ] **P05-001 [IMPL]** another phase.
"""

GATE_TEMPLATE = """PINS = (
    (ROADMAP, {a}, {b}, r"\\[ \\] \\*\\*P04-002 \\[IMPL\\]\\*\\*"),
)
"""


class Sandbox:
    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="sync-pins-")
        self.root = Path(self._dir)
        (self.root / "MetoChat_E2EE_Remediation_Roadmap.md").write_text(ROADMAP, encoding="utf-8")
        (self.root / "tools").mkdir()
        (self.root / "docs").mkdir()
        shutil.copy2(SCRIPT, self.root / "tools" / "sync-roadmap-pins.py")

    def write_gate(self, name: str, a: int, b: int) -> None:
        (self.root / "tools" / name).write_text(GATE_TEMPLATE.format(a=a, b=b), encoding="utf-8")

    def write_doc(self, name: str, body: str) -> None:
        path = self.root / "docs" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")

    def run(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.root / "tools" / "sync-roadmap-pins.py"), "--root", str(self.root), *args],
            capture_output=True,
            text=True,
        )

    def cleanup(self) -> None:
        shutil.rmtree(self._dir, ignore_errors=True)


class Base(unittest.TestCase):
    def setUp(self) -> None:
        self.sandbox = Sandbox()

    def tearDown(self) -> None:
        self.sandbox.cleanup()


class ParsingTests(Base):
    def test_01_box_positions_are_one_based(self) -> None:
        sys.path.insert(0, str(ROOT / "tools"))
        import importlib.util

        spec = importlib.util.spec_from_file_location("sync", SCRIPT)
        module = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = module
        spec.loader.exec_module(module)
        positions = module.box_positions(ROADMAP)
        self.assertEqual(positions["P04-001"], 5)
        self.assertEqual(positions["P04-003"], 7)

    def test_02_non_p04_boxes_are_not_positions(self) -> None:
        sys.path.insert(0, str(ROOT / "tools"))
        import importlib.util

        spec = importlib.util.spec_from_file_location("sync2", SCRIPT)
        module = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = module
        spec.loader.exec_module(module)
        self.assertNotIn("P05-001", module.box_positions(ROADMAP))


class TupleTests(Base):
    def test_10_stale_tuple_is_rewritten(self) -> None:
        self.sandbox.write_gate("verify-a.py", 5, 5)
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        text = (self.sandbox.root / "tools" / "verify-a.py").read_text(encoding="utf-8")
        self.assertIn("(ROADMAP, 6, 6,", text)

    def test_11_check_mode_reports_without_writing(self) -> None:
        self.sandbox.write_gate("verify-a.py", 5, 5)
        notice = self.sandbox.run("--check")
        self.assertEqual(notice.returncode, 1)
        text = (self.sandbox.root / "tools" / "verify-a.py").read_text(encoding="utf-8")
        self.assertIn("(ROADMAP, 5, 5,", text)

    def test_12_correct_tuple_is_left_alone(self) -> None:
        self.sandbox.write_gate("verify-a.py", 6, 6)
        notice = self.sandbox.run("--check")
        self.assertEqual(notice.returncode, 0, notice.stdout)

    def test_13_unknown_box_id_is_ignored(self) -> None:
        (self.sandbox.root / "tools" / "verify-a.py").write_text(
            'PINS = ((ROADMAP, 99, 99, r"\\[ \\] \\*\\*P04-999 \\[IMPL\\]\\*\\*"),)\n', encoding="utf-8"
        )
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        self.assertIn("(ROADMAP, 99, 99,", (self.sandbox.root / "tools" / "verify-a.py").read_text())


class CitationTests(Base):
    def test_20_positional_attribution_rewrites_both_citations(self) -> None:
        # Two boxes and two citations on one line: each citation belongs to the id before it.
        self.sandbox.write_doc(
            "page.md",
            "see `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`) and "
            "`P04-002` (`MetoChat_E2EE_Remediation_Roadmap.md:98`).\n",
        )
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:5`)", body)
        self.assertIn("P04-002` (`MetoChat_E2EE_Remediation_Roadmap.md:6`)", body)

    def test_21_trailing_citation_attaches_to_the_preceding_id(self) -> None:
        # The shape that broke the first version: the id comes first, its citation last on the line.
        self.sandbox.write_doc(
            "page.md",
            "other references are `P04-002` (`MetoChat_E2EE_Remediation_Roadmap.md:98`), `P04-003`\n"
            "(`MetoChat_E2EE_Remediation_Roadmap.md:97`).\n",
        )
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)

    def test_22_unattributable_citation_to_a_real_box_is_verified_not_rewritten(self) -> None:
        self.sandbox.write_doc("page.md", "- a sentence with no box id (`MetoChat_E2EE_Remediation_Roadmap.md:6`).\n")
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        self.assertIn("verified", notice.stdout)

    def test_23_citation_to_a_non_box_line_is_a_note_not_a_failure(self) -> None:
        # Line 1 is the heading, which holds no P04 box at all.
        self.sandbox.write_doc("page.md", "- a P03 box lives at (`MetoChat_E2EE_Remediation_Roadmap.md:1`).\n")
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        self.assertIn("holds no P04 box", notice.stdout)

    def test_24_historical_files_are_never_rewritten(self) -> None:
        self.sandbox.write_doc(
            "qa/e2ee-owner-handoff.md",
            "see `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`).\n",
        )
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        body = (self.sandbox.root / "docs" / "qa" / "e2ee-owner-handoff.md").read_text(encoding="utf-8")
        self.assertIn(":99`", body)
        self.assertIn("historical, left alone", notice.stdout)


class SafetyTests(Base):
    """The four ways a pin rewriter can be confidently wrong. Each one is a test, not a comment."""

    def test_40_id_and_citation_split_across_lines_still_pair(self) -> None:
        # Prose wraps: the id ends one line, its citation opens the next. A line-scoped matcher misses this.
        self.sandbox.write_doc(
            "page.md",
            "references are `P04-001` and\n(`MetoChat_E2EE_Remediation_Roadmap.md:99`) here.\n",
        )
        self.sandbox.run()
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("MetoChat_E2EE_Remediation_Roadmap.md:5", body)
        self.assertIn("references are `P04-001` and\n", body)

    def test_41_unequal_counts_pair_only_by_adjacency(self) -> None:
        # Four ids, five citations. Rank pairing would shift every citation one box to the left.
        self.sandbox.write_doc(
            "page.md",
            "`P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:5`), `P04-002`\n"
            "(`MetoChat_E2EE_Remediation_Roadmap.md:6`), and `P04-003` (`MetoChat_E2EE_Remediation_Roadmap.md:7`).\n"
            "Elsewhere `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`).\n",
        )
        self.sandbox.run()
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("`P04-002`\n(`MetoChat_E2EE_Remediation_Roadmap.md:6`)", body)
        self.assertIn("`P04-003` (`MetoChat_E2EE_Remediation_Roadmap.md:7`)", body)
        self.assertIn("Elsewhere `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:5`)", body)

    def test_42_id_does_not_reach_across_a_sentence_boundary(self) -> None:
        # "…P04-002 remain open. The range is `…:99`" is a new sentence, not a pin for P04-002.
        self.sandbox.write_doc(
            "page.md",
            "Dependencies P04-002 remain open.\nThe roadmap range is `MetoChat_E2EE_Remediation_Roadmap.md:99`.\n",
        )
        self.sandbox.run()
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("MetoChat_E2EE_Remediation_Roadmap.md:99", body)

    def test_43_citation_that_never_held_a_box_is_left_alone(self) -> None:
        self.sandbox.write_doc(
            "page.md",
            "`P04-001` also appears at `MetoChat_E2EE_Remediation_Roadmap.md:11`.\n",
        )
        notice = self.sandbox.run()
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("MetoChat_E2EE_Remediation_Roadmap.md:11", body)
        self.assertIn("holds no P04 box", notice.stdout)

    def test_44_citation_in_a_sentence_that_names_no_box_is_not_rewritten(self) -> None:
        # The only id in the paragraph belongs to the previous sentence, so this citation has no owner here.
        # Rewriting it would attach it to whichever box happened to be mentioned nearby.
        self.sandbox.write_doc(
            "page.md",
            "See P04-002 for the contract. The citation below is a bare line number\n"
            "(`MetoChat_E2EE_Remediation_Roadmap.md:98`) kept for historical context only.\n",
        )
        self.sandbox.run()
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("MetoChat_E2EE_Remediation_Roadmap.md:98", body)

    def test_45_historical_notes_never_fail_the_run(self) -> None:
        self.sandbox.write_doc(
            "docs/qa/e2ee-owner-handoff.md",
            "`P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`).\n",
        )
        notice = self.sandbox.run("--check")
        self.assertEqual(notice.returncode, 0, notice.stdout)
        self.assertIn("historical", notice.stdout)
        self.assertIn("0 pin(s) drifted", notice.stdout)


class GuardTests(Base):
    def test_25_check_mode_never_writes_a_doc(self) -> None:
        # The bug this pins: `--check` reached the same rewrite path as a real run and mutated five pages while
        # reporting "0 drifted". A checker that edits what it checks is worse than no checker.
        self.sandbox.write_doc(
            "page.md",
            "see `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`).\n",
        )
        before = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        notice = self.sandbox.run("--check")
        after = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertEqual(before, after, "check mode rewrote a page")
        self.assertEqual(notice.returncode, 1)

    def test_26_real_run_does_write_the_same_doc(self) -> None:
        self.sandbox.write_doc(
            "page.md",
            "see `P04-001` (`MetoChat_E2EE_Remediation_Roadmap.md:99`).\n",
        )
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 0, notice.stdout)
        body = (self.sandbox.root / "docs" / "page.md").read_text(encoding="utf-8")
        self.assertIn("Roadmap.md:5`", body)

    def test_30_missing_roadmap_fails(self) -> None:
        (self.sandbox.root / "MetoChat_E2EE_Remediation_Roadmap.md").unlink()
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 1)

    def test_31_empty_roadmap_refuses_to_act(self) -> None:
        (self.sandbox.root / "MetoChat_E2EE_Remediation_Roadmap.md").write_text("# nothing here\n", encoding="utf-8")
        self.sandbox.write_gate("verify-a.py", 5, 5)
        notice = self.sandbox.run()
        self.assertEqual(notice.returncode, 1)
        self.assertIn("refusing to rewrite", notice.stdout)

    def test_32_live_repository_is_already_synced(self) -> None:
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--check"],
            capture_output=True,
            text=True,
            cwd=ROOT,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
