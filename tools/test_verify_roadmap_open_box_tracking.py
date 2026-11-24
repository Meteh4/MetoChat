#!/usr/bin/env python3
"""Tests for `tools/verify-roadmap-open-box-tracking.py`.

The gate's job is to make one rule mechanical: every open P04 box declares what it waits on. A gate like that is
only worth having if each of its refusals actually fires, so most of these cases feed the checker a roadmap that
breaks exactly one clause and assert that the clause - by name - is what complains. A passing case on the live tree
proves almost nothing on its own; it would also pass if the checker never looked.

The table's real shape is four columns - Box | Tier | Waiting on | Blocked by - and it uses a range row
(`P04-040` … `P04-052`) when one paragraph is true of a run of boxes. Both were got wrong in the first version of
this file, so both are pinned here: a three-column fixture would silently make every assertion pass by matching
nothing, and a range row that is not expanded makes fourteen boxes look untracked.
"""

from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "tools" / "verify-roadmap-open-box-tracking.py"

SECTION = "### P04-N — What each open box is waiting for"
HEADER = "# Roadmap\n\n## P04\n\n"
TABLE_HEAD = "| Box | Tier | Waiting for | Blocked by |\n| --- | --- | --- | --- |\n"

CLEAN_BOXES = (
    "- [ ] **P04-001 [IMPL]** first demand.\n"
    "- [x] **P04-002 [IMPL]** second demand.\n"
    "- [ ] **P04-003 [OWNER]** third demand.\n"
)


def row(box: str, tier: str, waiting: str, blocked: str = "-") -> str:
    """One table row in the live four-column shape."""
    return f"| `{box}` | **{tier}** | {waiting} | {blocked} |\n"


CLEAN_ROWS = row("P04-001", "2-D", "The sealed type at `MlsAdapterError:213`, which has **14** members.") + row(
    "P04-003", "3", "A two-device environment; **0** in-tree tests drive the removal path."
)


def roadmap(boxes: str, rows: str) -> str:
    return f"{HEADER}{boxes}\n{SECTION}\n\n{TABLE_HEAD}{rows}"


class Base(unittest.TestCase):
    def setUp(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="roadmap-tracking-")
        self.root = Path(self._dir)

    def tearDown(self) -> None:
        shutil.rmtree(self._dir, ignore_errors=True)

    def write(self, body: str) -> None:
        (self.root / "MetoChat_E2EE_Remediation_Roadmap.md").write_text(body, encoding="utf-8")

    def check(self, *args: str) -> tuple[int, str]:
        done = subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(self.root), *args],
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
        rows = row("P04-001", "2-D", "The `MlsAdapterError` seat, **14** members.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F1", out)
        self.assertIn("P04-003", out)

    def test_03_a_row_for_a_closed_box_fails(self) -> None:
        rows = CLEAN_ROWS + row("P04-002", "2-C", "`P04-001` still open.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F2", out)
        self.assertIn("P04-002", out)

    def test_04_duplicate_rows_fail(self) -> None:
        rows = CLEAN_ROWS + row("P04-001", "2-D", "`P04-003` and **14** members.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F3", out)

    def test_05_a_missing_section_fails_rather_than_passing_vacuously(self) -> None:
        self.write(HEADER + CLEAN_BOXES)
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F0", out)


class RangeTests(Base):
    """A range row must cover every box it spans, or fourteen boxes silently count as untracked."""

    BOXES = "".join(f"- [ ] **P04-{n:03d} [OWNER]** demand {n}.\n" for n in range(40, 45))

    def test_06_a_range_row_covers_each_box_in_it(self) -> None:
        rows = "| `P04-040` … `P04-044` | **3** | A manual run on real devices; **0** in-tree drivers. | - |\n"
        self.write(roadmap(self.BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 0, out)

    def test_07_a_range_stops_where_it_says(self) -> None:
        # 040..042 covers three of the five boxes; 043 and 044 must still be reported.
        self.write(
            roadmap(
                self.BOXES,
                "| `P04-040` … `P04-042` | **3** | A manual run on real devices; **0** in-tree drivers. | - |\n",
            )
        )
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("P04-043", out)
        self.assertIn("P04-044", out)
        self.assertNotIn("P04-040", out.split("F1")[1] if "F1" in out else "")

    def test_08_a_range_naming_a_box_that_does_not_exist_fails(self) -> None:
        # A range that spans a gap claims a row for a box the roadmap does not have - F2's case.
        rows = "| `P04-040` … `P04-046` | **3** | A manual run; **0** in-tree drivers. | - |\n"
        self.write(roadmap(self.BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F2", out)
        self.assertIn("P04-045", out)


class ColumnTests(Base):
    """The blocker column is real. A cell can look complete while the blocker names what gates it."""

    def test_09_the_blocker_column_is_read(self) -> None:
        rows = row("P04-001", "2-D", "The remaining work is unstated.", "`P04-003`")
        rows += row("P04-003", "3", "`P04-001` and **2** checks.", "-")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 0, out)

    def test_10_a_row_with_only_five_cells_is_not_parsed(self) -> None:
        # A malformed row must not be silently accepted as a row: it would cover a box with nothing checked.
        rows = "| `P04-001` | **2-D** | The `MlsAdapterError` seat, **14** members. | - | - |\n"
        rows += row("P04-003", "3", "`P04-001` and **2** checks.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("P04-001", out)


class TierTests(Base):
    def test_11_an_unknown_tier_fails(self) -> None:
        rows = row("P04-001", "2-B", "`P04-003`, **14** members.")
        rows += row("P04-003", "3", "`P04-001`, **2** checks.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F4", out)
        self.assertIn("2-B", out)

    def test_12_each_of_the_three_tiers_is_accepted(self) -> None:
        rows = row("P04-001", "2-D", "`P04-003` and **14** members.")
        rows += row("P04-003", "3", "`P04-001` and **2** checks.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 0, out)


class CellTests(Base):
    def test_13_an_empty_cell_fails(self) -> None:
        rows = row("P04-001", "2-D", "") + row("P04-003", "3", "`P04-001`, **2** checks.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F5", out)

    def test_14_the_placeholder_words_fail(self) -> None:
        for word in ("nothing", "TBD", "-", "none"):
            with self.subTest(word=word):
                rows = row("P04-001", "2-D", word) + row("P04-003", "3", "`P04-001`, **2** checks.")
                self.write(roadmap(CLEAN_BOXES, rows))
                code, out = self.check()
                self.assertEqual(code, 1, f"{word!r} was accepted")
                self.assertIn("F5", out)

    def test_15_a_cell_naming_nothing_checkable_fails(self) -> None:
        rows = row("P04-001", "2-D", "waiting for the other work to land first")
        rows += row("P04-003", "3", "`P04-001`, **2** checks.")
        self.write(roadmap(CLEAN_BOXES, rows))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("F6", out)

    def test_16_each_evidence_kind_is_accepted_on_its_own(self) -> None:
        for cell in (
            "`P04-003` remains open.",
            "**14** members measure this.",
            "`tools/verify-x.py` proves the static half.",
            "An owner decision on the wording is still owed.",
        ):
            with self.subTest(cell=cell):
                rows = row("P04-001", "2-D", cell) + row("P04-003", "3", "`P04-001`, **2** checks.")
                self.write(roadmap(CLEAN_BOXES, rows))
                code, out = self.check()
                self.assertEqual(code, 0, f"{cell!r} was refused:\n{out}")


class GuardTests(Base):
    def test_17_an_empty_roadmap_refuses_rather_than_passing(self) -> None:
        self.write(roadmap("", row("P04-001", "2-D", "`P04-003`, **14** members.")))
        code, out = self.check()
        self.assertEqual(code, 1)
        self.assertIn("refusing to pass on an empty read", out)

    def test_18_a_report_run_still_exits_on_findings(self) -> None:
        self.write(roadmap(CLEAN_BOXES, row("P04-001", "2-D", "nothing")))
        code, out = self.check("--report")
        self.assertEqual(code, 1)
        self.assertIn("rows in the table", out)

    def test_19_the_live_roadmap_tracks_every_open_box(self) -> None:
        done = subprocess.run([sys.executable, str(SCRIPT)], capture_output=True, text=True)
        self.assertEqual(done.returncode, 0, done.stdout)
        self.assertIn("every open P04 box declares what it waits on", done.stdout)


if __name__ == "__main__":
    unittest.main()
