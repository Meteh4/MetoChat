"""Tests for tools/verify-mls-unavailable-history-state.py (P04-038).

The premise: the ledger records the retention reason precisely and the user is
told the generic failure. Both acceptance clauses hold by restraint, so the gate
has to notice the two ways this changes - a seat appearing (the box becoming
closable) and a peer-supplied key path appearing (the second clause going live).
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
GATE = ROOT / "tools/verify-mls-unavailable-history-state.py"

STORE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt"
ACCESS = "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/GroupEpochAccess.kt"
DECRYPT = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/message/usecase/DecryptMessageUseCase.kt"
CRYPTO = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/CryptoPlatform.kt"
PAGE = "docs/security/mls-unavailable-history-state.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_038_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)

        for root in CLIENT_ROOTS:
            (self.tmp / root).mkdir(parents=True)

        self.write(
            STORE,
            "package probe\n\n"
            "internal enum class MlsLeafRefusalReason {\n"
            "    BeforeThisLeafJoined,\n"
            "    OutsideRetainedEpochs,\n"
            "    GroupStateUnavailable,\n"
            "    ForkSuspected,\n"
            "}\n",
        )
        self.write(
            ACCESS,
            "package probe\n\n"
            "public enum class GroupEpochAccess {\n"
            "    Openable,\n"
            "    BeforeThisDevice,\n"
            "    OutsideRetainedEpochs,\n"
            "    Unknown,\n"
            "}\n",
        )
        # The comment names the reason; there is no comparison. That difference is
        # exactly what the gate must keep measuring.
        self.write(
            DECRYPT,
            "package probe\n\n"
            "// An `OutsideRetainedEpochs` answer means the keys are gone; the surface P03-054\n"
            "// builds is where the precise reason belongs.\n"
            "internal fun open(access: GroupEpochAccess) = when {\n"
            "    access == GroupEpochAccess.BeforeThisDevice -> 1\n"
            "    else -> 2\n"
            "}\n",
        )
        self.write(
            CRYPTO,
            "package probe\n\n"
            "internal class C {\n"
            "    suspend fun importKeyBundle(b: String) = Unit\n"
            "    suspend fun importKeyBundleAsLinkedDevice(b: String) = Unit\n"
            "}\n",
        )
        self.write(
            "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/MessageError.kt",
            "package probe\n\n"
            "public sealed interface MessageError {\n"
            "    data object HistoryBeforeThisDevice : MessageError\n"
            "    data object KeyUnavailable : MessageError\n"
            "}\n",
        )

        for rel in (PAGE, ROADMAP):
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def write(self, rel: str, text: str) -> None:
        path = self.tmp / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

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

    def test_gate_passes_on_the_fixture(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- the fix appearing is the box becoming closable -------------------

    def test_a_retention_comparison_is_noticed(self) -> None:
        self.edit(
            DECRYPT,
            "    access == GroupEpochAccess.BeforeThisDevice -> 1",
            "    access == GroupEpochAccess.OutsideRetainedEpochs -> 0\n"
            "    access == GroupEpochAccess.BeforeThisDevice -> 1",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("comparisons", result.stdout)

    def test_a_prose_mention_is_not_a_comparison(self) -> None:
        """The page credits a comment naming P03-054; that must not read as a fix."""
        self.edit(
            DECRYPT,
            "// builds is where the precise reason belongs.",
            "// builds is where the precise reason belongs. OutsideRetainedEpochs stays generic.",
        )
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_a_new_history_seat_is_noticed(self) -> None:
        path = self.tmp / "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/MessageError.kt"
        path.write_text(
            path.read_text(encoding="utf-8").replace(
                "    data object KeyUnavailable : MessageError",
                "    data object KeyUnavailable : MessageError\n"
                "    data object HistoryUnavailable : MessageError",
            ),
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("history seats", result.stdout)

    # --- the acceptance's second clause going live ------------------------

    def test_a_forwarded_key_path_is_noticed(self) -> None:
        self.write(
            "core/Forward.kt",
            "package probe\n\ninternal fun acceptForwarded(b: String) = Unit\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("forwarded-key", result.stdout)

    def test_a_third_import_entry_point_is_noticed(self) -> None:
        self.edit(
            CRYPTO,
            "    suspend fun importKeyBundleAsLinkedDevice(b: String) = Unit",
            "    suspend fun importKeyBundleAsLinkedDevice(b: String) = Unit\n"
            "    suspend fun importKeyBundleFromPeer(b: String) = Unit",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("import entry points", result.stdout)

    # --- the ledger losing its reason matters ----------------------------

    def test_losing_the_retention_reason_is_noticed(self) -> None:
        self.edit(STORE, "    OutsideRetainedEpochs,\n", "")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    # --- the page must keep declaring the gap ----------------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(PAGE, "the user is told nothing precise", "it is handled")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_dropping_the_p03_deferral_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("P03-054", "another box"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P03-054", result.stdout)

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(PAGE, "**Box:** `P04-038 [IMPL]`", "**Box:** `P04-038 [IMPL]` CLOSED")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    def test_a_page_without_figures_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        stripped = re.sub(r"\*\*\d+\*\*", "some", text)
        self.assertNotEqual(stripped, text)
        page.write_text(stripped, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("figure", result.stdout)


if __name__ == "__main__":
    unittest.main()
