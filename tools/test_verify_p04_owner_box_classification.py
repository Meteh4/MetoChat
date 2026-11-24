"""Tests for tools/verify-p04-owner-box-classification.py.

The gate's job is to keep three different kinds of "not run" apart:

  RUNNABLE   the feature exists, a person is needed
  NOT BUILT  the feature does not exist, so nobody can run it yet
  READING    no device is needed at all

The dangerous confusion is the middle one. A box whose subject is missing, recorded as
"waiting for hardware", stays open forever for a reason that is not true. These tests
break each of the three in both directions.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-owner-box-classification.py"

WATCHED_FILES = [
    "MetoChat_E2EE_Remediation_Roadmap.md",
    "docs/qa/p04-manual-device-runbook.md",
]
WATCHED_DIRS = ["native/mls-core/src", "supabase/migrations"]


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_owner_"))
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
        # core/ is walked for split_view; stage just the e2ee dir to keep it fast.
        e2ee = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee"
        dest = self.tmp / e2ee
        dest.mkdir(parents=True, exist_ok=True)
        for child in sorted((ROOT / e2ee).iterdir()):
            if child.is_file() and child.suffix == ".kt":
                shutil.copy2(child, dest / child.name)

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
        path.write_text(text.replace(old, new), encoding="utf-8")

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- NOT BUILT must stay unbuilt, or the classification is stale -------

    def test_building_external_rejoin_is_noticed(self) -> None:
        self.edit(
            "native/mls-core/src/lifecycle.rs",
            "use openmls::prelude::",
            "// external_commit is now implemented\nuse openmls::prelude::",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("external-rejoin", result.stdout)

    def test_adding_a_split_view_detector_is_noticed(self) -> None:
        self.edit(
            "native/mls-core/src/receive.rs",
            "use crate::storage::",
            "// split_view detection\nuse crate::storage::",
            )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("split-view", result.stdout)

    # --- RUNNABLE must stay runnable ---------------------------------------

    def test_losing_a_fork_merge_site_is_noticed(self) -> None:
        self.edit(
            "native/mls-core/src/lifecycle.rs",
            ".merge_pending_commit(&provider)",
            ".merge_pending_commit_removed(&provider)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("merge_pending_commit", result.stdout)

    # --- the runbook must classify, not merely list ------------------------

    def test_runbook_forgetting_the_distinction_is_caught(self) -> None:
        path = self.tmp / "docs/qa/p04-manual-device-runbook.md"
        text = path.read_text(encoding="utf-8").replace("NOT BUILT", "not run")
        path.write_text(text, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("distinguish", result.stdout)

    def test_runbook_dropping_a_not_built_box_is_caught(self) -> None:
        self.edit(
            "docs/qa/p04-manual-device-runbook.md",
            "P04-067",
            "the rejoin box",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-067", result.stdout)

    # --- a closed box must not stay in the classification ------------------

    def test_runbook_losing_the_token_lifetime_is_caught(self) -> None:
        """P04-054 asks the owner to wait past the lifetime; the runbook must say how long."""
        self.edit(
            "docs/qa/p04-manual-device-runbook.md",
            "`jwt_exp` of **one hour**, rotation enabled",
            "a token lifetime",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("one-hour", result.stdout)

    def test_a_sixth_commit_outcome_is_noticed(self) -> None:
        """P04-056 tells the owner to name which outcome they got; the count must stay true."""
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
            "    data object GroupUnresolved : MlsOutgoingCommitResult",
            "    data object GroupUnresolved : MlsOutgoingCommitResult\n    data object Forked : MlsOutgoingCommitResult",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsOutgoingCommitResult", result.stdout)

    def test_closing_a_box_is_caught(self) -> None:
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "- [ ] **P04-057 [OWNER]**",
            "- [x] **P04-057 [OWNER]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("OWNER", result.stdout)


if __name__ == "__main__":
    unittest.main()
