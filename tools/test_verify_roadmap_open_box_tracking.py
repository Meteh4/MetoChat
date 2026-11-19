#!/usr/bin/env python3
"""Tests for `tools/verify-roadmap-open-box-tracking.py`.

The gate's job is to make one rule mechanical: every open P04 box declares what it waits on. A gate like that is
only worth having if each of its refusals actually fires, so most of these cases feed the checker a roadmap that
breaks exactly one clause and assert that the clause - by name - is what complains. A passing case on the live tree
proves almost nothing on its own; it would also pass if the checker never looked.
"""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "tools" / "verify-roadmap-open-box-tracking.py"

SECTION = "### P04-N — What each open box is waiting for"

HEADER = "# Roadmap\n\n## P04\n\n"


def roadmap(boxes: str, rows: str) -> str:
    return f"{HEADER}{boxes}\n{SECTION}\n\n| Box | Tier | Waiting on |\n| --- | --- | --- |\n{rows}"


CLEAN_BOXES = (
    "- [ ] **P04-001 [IMPL]** first demand.\n"
    "- [x] **P04-002 [IMPL]** second demand.\n"
    "- [ ] **P04-003 [OWNER]** third demand.\n"
)

CLEAN_ROWS = (
    "| `P04-001` | **2-D** | The sealed type at `MlsAdapterError:213`, which has **14** members. |\n"
    "| `P04-003` | **3** | A two-device environment; **0** in-tree tests drive the removal path. |\n"
)


class Base(unittest.TestCase):
    def setUp(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="roadmap-tracking-")
        self.root = Path(self._dir)
        (self.root / "tools").mkdir()

    def tearDown(self) -> None:
        import shutil

        shutil.rmtree(self._dir, ignore_errors=True)

    def write(self, body: str) -> None:
        (self.root / "MetoChat_E2EE_Remediation_Roadmap.md").write_text(body, encoding="utf-8")

    def check(self) -> tuple[int, str]:
        import subprocess

        done = subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(self.root)],
            capture_output=True,
            text=True,
        )
        return done.returncode, done.stdout + done.stderr


class CoverageTests(Base):
    def test_01_a_complete_table_passes(self) -> None:
        self.write(roadmap(CLEAN_BOXES, CLEAN_ROWS))
        code, out = self.check()
        self.assertEqual(code, 0, out)
        self.assertIn("PASS", out)

    def test_02_an_open_box_with_no_row_fails_by_name(self) -> None:
        self.write(roadmap(CLEAN_BOXES, "| `P04-001` | **2-D** | The `MlsAdapterError` seat, **14** members. |\n"))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F1", out)
        self.assertIn("P04-003", out)

    def test_03_a_row_for_a_closed_box_fails(self) -> None:
        rows = CLEAN_ROWS + "| `P04-002` | **2-C** | `P04-001` still open. |\n"
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F2", out)
        self.assertIn("P04-002", out)

    def test_04_duplicate_rows_fail(self) -> None:
        self.write(roadmap(CLEAN_BOXES, CLEAN_ROWS + CLEAN_ROWS.split("\n")[0] + "\n"))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F3", out)

    def test_05_a_missing_section_fails_rather_than_passing_vacuously(self) -> None:
        self.write(HEADER + CLEAN_BOXES)
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F0", out)


class TierTests(Base):
    def test_10_an_unknown_tier_fails(self) -> None:
        rows = "| `P04-001` | **2-B** | `P04-003`, **14** members. |\n| `P04-003` | **3** | `P04-001`, **2** checks. |\n"
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F4", out)
        self.assertIn("2-B", out)

    def test_11_each_of_the_three_tiers_is_accepted(self) -> None:
        rows = (
            "| `P04-001` | **2-D** | `P04-003` and **14** members. |\n"
            "| `P04-003` | **3** | `P04-001` and **2** checks. |\n"
        )
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 0, out)


class CellTests(Base):
    def test_20_an_empty_cell_fails(self) -> None:
        rows = "| `P04-001` | **2-D** |  |\n| `P04-003` | **3** | `P04-001`, **2** checks. |\n"
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F5", out)

    def test_21_the_four_placeholder_words_fail(self) -> None:
        for word in ("nothing", "TBD", "-", "none"):
            with self.subTest(word=word):
                rows = f"| `P04-001` | **2-D** | {word} |\n| `P04-003` | **3** | `P04-001`, **2** checks. |\n"
                self.write(roadmap(CLEAN_BOXES, rows))
                code, out = self.check()
                self.assertEqual(code, 1, f"{word!r} was accepted")
                self.assertIn("F5", out)

    def test_22_a_cell_naming_nothing_checkable_fails(self) -> None:
        rows = "| `P04-001` | **2-D** | waiting for the other work to land first |\n"
        rows += "| `P04-003` | **3** | `P04-001`, **2** checks. |\n"
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F6", out)

    def test_23_each_evidence_kind_is_accepted_on_its_own(self) -> None:
        for cell in (
            "`P04-003` remains open.",
            "**14** members measure this.",
            "`tools/verify-x.py` proves the static half.",
            "An owner decision on the wording is still owed.",
        ):
            with self.subTest(cell=cell):
                rows = f"| `P04-001` | **2-D** | {cell} |\n| `P04-003` | **3** | `P04-001`, **2** checks. |\n"
                self.write(roadmap(CLEAN_BOXES, rows))
                code, out = self.check()
                self.assertEqual(code, 0, f"{cell!r} was refused:\n{out}")


class GuardTests(Base):
    def test_30_an_empty_roadmap_refuses_rather_than_passing(self) -> None:
        # A section with no boxes is the shape a gutted roadmap takes. It must refuse, not report "0 open, all good".
        self.write(roadmap("", "| `P04-001` | **2-D** | `P04-003`, **14** members. |\n"))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("refusing to pass on an empty read", out)

    def test_31_a_report_run_still_exits_on_findings(self) -> None:
        self.write(roadmap(CLEAN_BOXES, "| `P04-001` | **2-D** | nothing |\n"))
        import subprocess

        done = subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(self.root), "--report"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(done.returncode, 1)
        self.assertIn("rows in the table", done.stdout)

    def test_32_the_live_roadmap_tracks_every_open_box(self) -> None:
        import subprocess

        done = subprocess.run(
            [sys.executable, str(SCRIPT)],
            capture_output=True,
            text=True,
        )
        self.assertEqual(done.returncode, 0, done.stdout)
        self.assertIn("every open P04 box declares what it waits on", done.stdout)


if __name__ == "__main__":
    unittest.main()
