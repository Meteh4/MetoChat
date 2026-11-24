"""Tests for tools/verify-mls-leaf-credential-pins.py (P04-034).

The gate exists to keep two things true at once:

  - the replaced-device half stays implemented (nothing silently relaxes the
    lifecycle filter or deletes the tests that hold it)
  - the group half stays declared as missing (nobody marks the box done, and
    nobody deletes the sentence that records the gap)

Each test copies the gate and the files it reads into a temp tree, breaks one
thing, and asserts the gate notices. A gate that cannot fail is not a gate.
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
GATE = ROOT / "tools/verify-mls-leaf-credential-pins.py"

WATCHED = [
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryLedger.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryRepository.kt",
    "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSetTest.kt",
    "docs/security/mls-leaf-credential-pins.md",
    "MetoChat_E2EE_Remediation_Roadmap.md",
]


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp())
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in WATCHED:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit(self, rel: str, old: str, new: str) -> None:
        path = self.tmp / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {old!r} not in {rel}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    # --- the gate passes on the tree as it is -----------------------------

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- half two: a replaced device stops being refused ------------------

    def test_a_relaxed_lifecycle_filter_is_caught(self) -> None:
        """If Active-only filtering disappears, replaced devices authorize leaves."""
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt",
            "val active = current.values.filter { it.lifecycle == DeviceLifecycle.Active }",
            "val active = current.values",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Active-only filter sites", result.stdout)

    def test_deleting_the_replaced_test_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSetTest.kt",
            "DeviceLifecycle.Replaced,",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("lifecycle", result.stdout.lower())

    def test_losing_persistence_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryRepository.kt",
            "if (encoded != storage.read()) storage.write(encoded)",
            "if (encoded != storage.read()) Unit",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("persist", result.stdout.lower())

    # --- half one: the gap stops being declared ---------------------------

    def test_adding_a_group_field_without_updating_the_page_is_caught(self) -> None:
        """The day the pin gains a group, the page must stop claiming it cannot."""
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
            "    val signingKeyFingerprint: String,\n)",
            "    val signingKeyFingerprint: String,\n    val groupId: String,\n)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("group", result.stdout.lower())

    def test_deleting_the_gap_sentence_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-leaf-credential-pins.md",
            "refuses a replaced device but cannot refuse another group",
            "handles both halves",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-leaf-credential-pins.md",
            "**Box:** P04-034 — left OPEN on purpose.",
            "**Box:** P04-034 - CLOSED.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    def test_closing_the_box_in_the_roadmap_is_caught(self) -> None:
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "- [ ] **P04-034 [IMPL]**",
            "- [x] **P04-034 [IMPL]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("open", result.stdout.lower())

    # --- the gate must not be satisfiable by prose alone ------------------

    def test_the_page_must_state_the_measured_figures(self) -> None:
        """Strip every bolded figure; a page with no numbers is a page with no evidence."""
        page = self.tmp / "docs/security/mls-leaf-credential-pins.md"
        text = page.read_text(encoding="utf-8")
        stripped = re.sub(r"\*\*\d+\*\*", "some", text)
        self.assertNotEqual(stripped, text, "fixture has no bolded figures to strip")
        page.write_text(stripped, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("figure", result.stdout.lower())


if __name__ == "__main__":
    unittest.main()
