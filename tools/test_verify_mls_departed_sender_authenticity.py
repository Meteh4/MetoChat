"""Tests for tools/verify-mls-departed-sender-authenticity.py (P04-035).

The gate asserts that a specific shortcut is still being taken, and that the page
says so. That is an unusual shape - it passes *because* the defect is present -
so these tests check both directions:

  - if the code stops taking the shortcut, the gate notices (the box may now be
    closable, and a silent pass would hide the improvement)
  - if the page stops declaring it, the gate notices
"""

from __future__ import annotations

import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-mls-departed-sender-authenticity.py"

WATCHED_FILES = [
    "native/mls-core/src/lifecycle.rs",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt",
    "docs/security/mls-departed-sender-authenticity.md",
    "MetoChat_E2EE_Remediation_Roadmap.md",
]

WATCHED_DIRS = [
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee",
    "native/mls-core/src",
]


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_035_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in WATCHED_FILES:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        for rel in WATCHED_DIRS:
            src = ROOT / rel
            dest = self.tmp / rel
            dest.mkdir(parents=True, exist_ok=True)
            for child in sorted(src.iterdir()):
                if child.is_file():
                    shutil.copy2(child, dest / child.name)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit(self, rel: str, old: str, new: str, count: int | None = None) -> None:
        path = self.tmp / rel
        text = path.read_text(encoding="utf-8")
        found = text.count(old)
        self.assertGreater(found, 0, f"fixture drifted: {old!r} not in {rel}")
        if count is not None:
            self.assertEqual(found, count, f"expected {count} matches of {old!r}, found {found}")
        path.write_text(text.replace(old, new), encoding="utf-8")

    # --- the gate passes on the tree as it is -----------------------------

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- the shortcut disappearing must be noticed ------------------------

    def test_recording_a_departed_sender_is_noticed(self) -> None:
        """If leaf history appears, the box may be closable and a silent pass would hide it."""
        self.edit(
            "native/mls-core/src/receive.rs",
            "use crate::storage::",
            "pub struct HistoricalLeafRecord { pub epoch: u64 }\nuse crate::storage::",
            count=1,
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("departed member", result.stdout)

    def test_removing_a_tree_lookup_is_noticed(self) -> None:
        self.edit(
            "native/mls-core/src/lifecycle.rs",
            "processed.credential()",
            "processed.credential_at_epoch()",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("current tree", result.stdout)

    def test_dropping_the_ds_row_source_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt",
            "senderAccountId = row.senderUserId",
            "senderAccountId = row.senderDeviceId",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    # --- the page must keep declaring the gap -----------------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-departed-sender-authenticity.md",
            "no record exists",
            "a record exists",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_removing_the_circularity_statement_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-departed-sender-authenticity.md",
            "attacker-controlled if DS is",
            "authoritative",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("DS-supplied", result.stdout)

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-departed-sender-authenticity.md",
            "**Box:** P04-035 — left OPEN on purpose.",
            "**Box:** P04-035 - CLOSED.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    def test_closing_the_box_in_the_roadmap_is_caught(self) -> None:
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "- [ ] **P04-035 [IMPL]**",
            "- [x] **P04-035 [IMPL]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("open", result.stdout.lower())

    def test_a_page_without_figures_is_caught(self) -> None:
        page = self.tmp / "docs/security/mls-departed-sender-authenticity.md"
        text = page.read_text(encoding="utf-8")
        stripped = re.sub(r"\*\*\d+\*\*", "some", text)
        self.assertNotEqual(stripped, text)
        page.write_text(stripped, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("figure", result.stdout)


if __name__ == "__main__":
    unittest.main()
