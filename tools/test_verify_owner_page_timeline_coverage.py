"""Tests for tools/verify-owner-page-timeline-coverage.py.

The gate exists because six boxes from this session were measured onto security
pages and never appeared in the roadmap timeline. The roadmap's rule is that
progress is trackable from the roadmap alone; a page nobody can find from the
timeline breaks that rule quietly.

These tests make the gate prove it can fail.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-owner-page-timeline-coverage.py"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="timeline_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        shutil.copy2(ROOT / "MetoChat_E2EE_Remediation_Roadmap.md", self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md")
        dest = self.tmp / "docs/security"
        dest.mkdir(parents=True)
        for page in sorted((ROOT / "docs/security").glob("*.md")):
            shutil.copy2(page, dest / page.name)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_a_page_with_no_timeline_row_is_caught(self) -> None:
        """The exact failure this session produced: a measured page, no timeline row."""
        (self.tmp / "docs/security/mls-invented-box.md").write_text(
            "# P04-099 — a box measured onto a page and never recorded\n\nBody.\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-099", result.stdout)
        self.assertIn("no timeline row", result.stdout)

    def test_adding_the_row_makes_it_pass_again(self) -> None:
        """A gate that cannot be satisfied is as useless as one that cannot fail."""
        (self.tmp / "docs/security/mls-invented-box.md").write_text(
            "# P04-099 — a box measured onto a page and never recorded\n\nBody.\n",
            encoding="utf-8",
        )
        roadmap = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = roadmap.read_text(encoding="utf-8")
        text += "\n| 2026-11-17 | P04-099 measured / AUDIT-999 | evidence |\n"
        roadmap.write_text(text, encoding="utf-8")
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_a_citation_page_does_not_satisfy_the_timeline(self) -> None:
        """Only a page whose heading names the box counts as that box's own page."""
        (self.tmp / "docs/security/mls-citing-page.md").write_text(
            "# Something else entirely\n\nSee P04-098 for context.\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        # A citation alone introduces no new own-page box, so this still passes.
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_deleting_a_timeline_row_is_caught(self) -> None:
        """Remove every row naming one own-page box; the gate must notice that box."""
        import re as _re

        security = self.tmp / "docs/security"
        own = set()
        for page in security.glob("*.md"):
            head = page.read_text(encoding="utf-8", errors="ignore").split("\n", 1)[0]
            m = _re.search(r"P04-\d{3}", head)
            if m:
                own.add(m.group(0))
        self.assertTrue(own, "fixture has no own-page boxes")

        roadmap = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        lines = roadmap.read_text(encoding="utf-8").split("\n")
        target = None
        for line in lines:
            if line.startswith("| 2026-"):
                hit = own & set(_re.findall(r"P04-\d{3}", line))
                if hit:
                    target = sorted(hit)[0]
                    break
        self.assertIsNotNone(target, "no timeline row names an own-page box")

        kept = [
            line for line in lines
            if not (line.startswith("| 2026-") and target in line)
        ]
        roadmap.write_text("\n".join(kept), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0, f"removing every row for {target} was not noticed")
        self.assertIn(target, result.stdout)

    def test_an_empty_timeline_is_refused(self) -> None:
        roadmap = self.tmp / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = roadmap.read_text(encoding="utf-8")
        kept = "\n".join(
            line for line in text.split("\n") if not line.startswith("| 2026-")
        )
        roadmap.write_text(kept, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("empty read", result.stdout)


if __name__ == "__main__":
    unittest.main()
