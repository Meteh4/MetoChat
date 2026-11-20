"""Tests for tools/verify-p04-decision-adrs-proposed.py.

Every test here simulates a way the three ADRs get quietly resolved without anyone
deciding anything. That is the failure this gate exists to catch, so the happy path
alone would be worthless.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-decision-adrs-proposed.py"

ADRS = {
    "P04-024": "docs/adr/0084-editing-a-durable-outbox-message.md",
    "P04-029": "docs/adr/0086-what-the-server-enforces-as-commit-identity.md",
    "P04-033": "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md",
}
STRINGS = "feature/chat/impl/src/commonMain/composeResources/values/strings.xml"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_adr_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in ["MetoChat_E2EE_Remediation_Roadmap.md", STRINGS, *ADRS.values()]:
            dst = self.tmp / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dst)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit(self, rel: str, old: str, new: str) -> None:
        p = self.tmp / rel
        text = p.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {rel}")
        p.write_text(text.replace(old, new, 1), encoding="utf-8")

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_ticking_a_box_under_a_proposed_adr_is_caught(self) -> None:
        """The central failure: box closed, decision never made."""
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "- [ ] **P04-024 [IMPL]**",
            "- [x] **P04-024 [IMPL]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-024 is ticked", result.stdout)

    def test_an_adr_losing_its_not_made_marker_is_caught(self) -> None:
        self.edit(
            ADRS["P04-033"],
            "## Decision\n\n**Not made.**",
            "## Decision\n\nSplit the string.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Not made", result.stdout)

    def test_an_adr_being_marked_accepted_without_closing_the_box_is_caught(self) -> None:
        self.edit(
            ADRS["P04-024"],
            "- **Status:** **Proposed** — decision not made.",
            "- **Status:** **Accepted** — option A.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("no longer **Proposed**", result.stdout)

    def test_splitting_the_shared_string_is_caught(self) -> None:
        """ADR 0085 option A; if taken, P04-033 needs re-measuring, not a silent pass."""
        self.edit(
            STRINGS,
            'name="chat_error_history_before_device"',
            'name="chat_error_history_before_device_split"',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("chat_error_history_before_device", result.stdout)

    def test_rewording_the_join_sentence_is_caught(self) -> None:
        self.edit(
            STRINGS,
            "was sent before this device joined the group",
            "was sent before you were added",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("misquoting", result.stdout)

    def test_dropping_the_roadmap_citation_is_caught(self) -> None:
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "`docs/adr/0086-what-the-server-enforces-as-commit-identity.md`",
            "`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md`",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("cannot find the decision", result.stdout)


if __name__ == "__main__":
    unittest.main()
