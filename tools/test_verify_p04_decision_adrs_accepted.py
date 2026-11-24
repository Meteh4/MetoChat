"""Tests for tools/verify-p04-decision-adrs-accepted.py.

The four ADRs are now Accepted, so the danger flipped: before, the risk was closing a
box nobody decided. Now it is a decision being quietly reversed - a status edited back to
Proposed, a cost paragraph deleted so the choice looks free, or an amended demand losing
the caveat that stops the next reader restoring a dropped constraint.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-decision-adrs-accepted.py"

ADRS = {
    "P04-004": "docs/adr/0083-membership-policy-authentication-carrier.md",
    "P04-024": "docs/adr/0084-editing-a-durable-outbox-message.md",
    "P04-029": "docs/adr/0086-what-the-server-enforces-as-commit-identity.md",
    "P04-033": "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md",
}
STRINGS = "feature/chat/impl/src/commonMain/composeResources/values/strings.xml"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_decided_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in [ROADMAP, STRINGS, *ADRS.values()]:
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

    def test_reverting_an_adr_to_proposed_is_caught(self) -> None:
        self.edit(
            ADRS["P04-033"],
            "- **Status:** **Accepted** — option B, decided 2026-11-17.",
            "- **Status:** **Proposed** — decision not made.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("new ADR", result.stdout)

    def test_reverting_0083_to_proposed_is_caught(self) -> None:
        """ADR 0083 (option A, 2026-11-24) gets the same reversal protection as the rest."""
        self.edit(
            ADRS["P04-004"],
            "- **Status:** **Accepted** — option A, decided 2026-11-24.",
            "- **Status:** **Proposed** — decision not made.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("new ADR", result.stdout)

    def test_losing_the_named_option_is_caught(self) -> None:
        self.edit(
            ADRS["P04-024"],
            "- **Status:** **Accepted** — option A, decided 2026-11-17.",
            "- **Status:** **Accepted**.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("which option", result.stdout)

    def test_reopening_a_closed_box_is_caught(self) -> None:
        """P04-029 closes on its decision; re-opening it without reversing the ADR is drift."""
        self.edit(ROADMAP, "- [x] **P04-029 [IMPL]**", "- [ ] **P04-029 [IMPL]**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("still `[ ]`", result.stdout)

    def test_closing_the_uncompiled_box_is_caught(self) -> None:
        """P04-024 waits on code that was never compiled here."""
        self.edit(ROADMAP, "- [ ] **P04-024 [IMPL]**", "- [x] **P04-024 [IMPL]**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("un-compiled", result.stdout)

    def test_dropping_the_amendment_caveat_is_caught(self) -> None:
        """Without the caveat, someone restores unique(group, epoch) and re-opens P04-014."""
        self.edit(
            ROADMAP,
            " (amended by ADR 0086: epoch is deliberately not an enforced identity — see P04-014)",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("caveat", result.stdout)

    def test_dropping_the_recorded_cost_of_option_b_is_caught(self) -> None:
        self.edit(
            ADRS["P04-033"],
            "the direction that flatters us",
            "a direction",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("option B accepts", result.stdout)


if __name__ == "__main__":
    unittest.main()
