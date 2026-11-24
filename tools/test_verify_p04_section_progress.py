"""Tests for tools/verify-p04-section-progress.py.

The table is the only place in the roadmap that says *what kind* of work is left -
code, build, or a person. If it drifts from the checkboxes it becomes a comfortable lie,
which is worse than the single number it replaced.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-section-progress.py"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_sections_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        shutil.copy2(
            ROOT / "MetoChat_E2EE_Remediation_Roadmap.md",
            self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md",
        )

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit_roadmap(self, old: str, new: str) -> None:
        p = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = p.read_text(encoding="utf-8")
        self.assertIn(old, text, "fixture drifted")
        p.write_text(text.replace(old, new, 1), encoding="utf-8")

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_closing_a_box_moves_every_total(self) -> None:
        self.edit_roadmap("- [ ] **P04-013 [IMPL]**", "- [x] **P04-013 [IMPL]**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04 closed", result.stdout)

    def test_a_table_cell_that_disagrees_is_caught(self) -> None:
        self.edit_roadmap("| **P04-C** typed refusals | 2 | 8 | 0 |", "| **P04-C** typed refusals | 3 | 7 | 0 |")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-C", result.stdout)

    def test_a_missing_section_row_is_caught(self) -> None:
        p = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = p.read_text(encoding="utf-8")
        lines = [l for l in text.splitlines() if not l.startswith("| **P04-B**")]
        p.write_text("\n".join(lines), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-B", result.stdout)

    def test_removing_the_table_entirely_is_caught(self) -> None:
        p = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = p.read_text(encoding="utf-8")
        p.write_text(text[: text.index("## P04 section progress")], encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("section progress", result.stdout)

    def test_heading_open_box_count_is_measured(self) -> None:
        self.edit_roadmap("where the 47 open boxes sit", "where the 51 open boxes sit")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("progress heading says 51 open boxes", result.stdout)

    def test_the_owner_count_is_pinned(self) -> None:
        """P04-D's 20 [OWNER] boxes are the reason the section cannot close here."""
        self.edit_roadmap("- [ ] **P04-056 [OWNER]**", "- [x] **P04-056 [OWNER]**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("OWNER", result.stdout)


if __name__ == "__main__":
    unittest.main()
