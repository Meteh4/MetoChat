"""Tests for tools/verify-mls-unresolved-fork-incoming-behavior.py (P04-060).

The premise of this gate is that a fork is *never detected*: three carriers are
declared and none is constructed, and every non-release receive collapses into
one handling arm. These tests break that premise in each direction and check the
gate notices, so the day fork handling arrives the page and box change with it.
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
GATE = ROOT / "tools/verify-mls-unresolved-fork-incoming-behavior.py"

WATCHED_FILES = [
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt",
    "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateEchoComparison.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt",
    "docs/security/mls-unresolved-fork-incoming-behavior.md",
    "MetoChat_E2EE_Remediation_Roadmap.md",
]


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_060_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in WATCHED_FILES:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        # production_sites() walks all of core/ and native/, which is too much to
        # copy per test; stage just the directories it must find.
        for rel in (
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data",
            "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto",
        ):
            dest = self.tmp / rel
            dest.mkdir(parents=True, exist_ok=True)
            for child in sorted((ROOT / rel).iterdir()):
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

    # --- a fork verdict appearing is the box becoming closable -------------

    def test_constructing_a_fork_verdict_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt",
            "    ForkSuspected(\"fork_suspected\"),",
            "    ForkSuspected(\"fork_suspected\"),\n    // constructing it:\n    val x = ForkSuspected",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("production sites", result.stdout)

    def test_dropping_the_fork_hold_label_seat_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt",
            "MlsForkHold.Suspected -> MlsLeafRefusalReason.ForkSuspected",
            "MlsForkHold.Suspected -> MlsLeafRefusalReason.GroupStateUnavailable",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork-hold label seats", result.stdout)

    def test_a_fork_seat_in_the_incoming_result_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt",
            "    data object RecoveryNotReady : MlsIncomingReceiveResult<Nothing>",
            "    data object RecoveryNotReady : MlsIncomingReceiveResult<Nothing>\n    data object Forked : MlsIncomingReceiveResult<Nothing>",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("naming a fork", result.stdout)

    def test_a_fourth_refusal_member_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt",
            "    data object InvalidInput : MlsAtomicCommitRefusal",
            "    data object InvalidInput : MlsAtomicCommitRefusal\n    data object Fork : MlsAtomicCommitRefusal",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsAtomicCommitRefusal", result.stdout)

    # --- splitting the collapse means a label may now be distinguishable ---

    def test_splitting_the_shared_arm_is_noticed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt",
            "                is MlsIncomingReceiveResult.Refused,\n"
            "                MlsIncomingReceiveResult.RecoveryNotReady,\n"
            "                -> {",
            "                is MlsIncomingReceiveResult.Refused -> {\n"
            "                MlsIncomingReceiveResult.RecoveryNotReady -> {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("shared arm", result.stdout)

    # --- the page must keep declaring the gap -----------------------------

    def test_deleting_the_not_labelled_statement_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-unresolved-fork-incoming-behavior.md",
            "not **labelled**",
            "labelled",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("labelled", result.stdout)

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-unresolved-fork-incoming-behavior.md",
            "not dropped. It is kept",
            "dropped",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-unresolved-fork-incoming-behavior.md",
            "**Box:** P04-060 — left OPEN on purpose.",
            "**Box:** P04-060 - CLOSED.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    def test_closing_the_box_in_the_roadmap_is_caught(self) -> None:
        self.edit(
            "MetoChat_E2EE_Remediation_Roadmap.md",
            "- [ ] **P04-060 [IMPL]**",
            "- [x] **P04-060 [IMPL]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("open", result.stdout.lower())

    def test_a_page_without_figures_is_caught(self) -> None:
        page = self.tmp / "docs/security/mls-unresolved-fork-incoming-behavior.md"
        text = page.read_text(encoding="utf-8")
        stripped = re.sub(r"\*\*\d+\*\*", "some", text)
        self.assertNotEqual(stripped, text)
        page.write_text(stripped, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("figure", result.stdout)


if __name__ == "__main__":
    unittest.main()
