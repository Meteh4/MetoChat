"""Mutation tests for the partial P04-060 sealed-message and incident-reporting gate."""
from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-mls-unresolved-fork-incoming-behavior.py"
WATCHED_FILES = [
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt",
    "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt",
    "docs/security/mls-unresolved-fork-incoming-behavior.md",
    "MetoChat_E2EE_Remediation_Roadmap.md",
]

class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_060_"))
        for rel in WATCHED_FILES:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        (self.tmp / "tools").mkdir(parents=True)
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def edit(self, rel: str, old: str, new: str) -> None:
        path = self.tmp / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {old!r} not in {rel}")
        path.write_text(text.replace(old, new), encoding="utf-8")

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_removing_durable_incident_write_is_detected(self) -> None:
        self.edit(
            WATCHED_FILES[3],
            "selfUpdateSchedules.recordForkIncident(",
            "selfUpdateSchedules.recordIncident(",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("protected incident write", result.stdout)

    def test_removing_the_user_facing_incident_renderer_is_detected(self) -> None:
        self.edit(
            WATCHED_FILES[6],
            "state.mlsForkIncidents.orEmpty().forEach",
            "state.mlsForkIncidents.orEmpty().map",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Devices incident renderers", result.stdout)

    def test_incoming_catchup_refusal_must_keep_the_message_sealed(self) -> None:
        self.edit(
            WATCHED_FILES[4],
            "if (!lifecycle.synchronizeAcceptedEvents(row.conversationId)) {\n            // Membership catch-up is transient: refusing the row durably over it would strand a\n            // message that is this leaf's to read as soon as the events line up.\n            return keepSealed(base, existing)\n        }",
            "if (!lifecycle.synchronizeAcceptedEvents(row.conversationId)) {\n            return base\n        }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("keeps the message sealed", result.stdout)

    def test_a_message_row_fork_result_seat_is_remeasured(self) -> None:
        self.edit(
            WATCHED_FILES[0],
            "    data object RecoveryNotReady : MlsIncomingReceiveResult<Nothing>",
            "    data object RecoveryNotReady : MlsIncomingReceiveResult<Nothing>\n    data object Forked : MlsIncomingReceiveResult<Nothing>",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incoming result types", result.stdout)

    def test_page_must_keep_the_message_level_limitation(self) -> None:
        self.edit(
            WATCHED_FILES[7],
            "not yet labelled",
            "labelled",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not yet labelled", result.stdout)

    def test_roadmap_box_must_remain_open(self) -> None:
        self.edit(
            WATCHED_FILES[8],
            "- [ ] **P04-060 [IMPL]**",
            "- [x] **P04-060 [IMPL]**",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("keeps P04-060 open", result.stdout)

if __name__ == "__main__":
    unittest.main()
