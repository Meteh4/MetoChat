"""Tests for tools/verify-mls-group-history-for-new-device.py (P04-036).

The premise of this gate is that two of the three kinds of epoch the acceptance
names are distinguishable and the third has no carrier at all. These tests break
that premise in each direction, so the day a third kind becomes distinguishable
the page and the box change with it rather than the gate going quietly stale.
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
GATE = ROOT / "tools/verify-mls-group-history-for-new-device.py"

ACCESS = "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/GroupEpochAccess.kt"
STORE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt"
DECRYPT = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/message/usecase/DecryptMessageUseCase.kt"
REPO = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
PAGE = "docs/security/mls-group-history-for-new-device.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

WATCHED_FILES = [ACCESS, STORE, DECRYPT, REPO, PAGE, ROADMAP]

# The gate counts production Kotlin under these roots, so the fixture must have
# them or every count reads 0 and the "no carrier exists" test passes for the
# wrong reason.
PRODUCTION_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_036_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in WATCHED_FILES:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        # A single small production file per root is enough: the gate walks all
        # of them, and copying the real trees per test would take minutes.
        for root in PRODUCTION_ROOTS:
            (self.tmp / root).mkdir(exist_ok=True)
            (self.tmp / root / "Placeholder.kt").write_text(
                "package placeholder\n\ninternal const val NOTHING = 0\n", encoding="utf-8"
            )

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

    # --- a third kind becoming distinguishable is the box becoming closable --

    def test_a_second_access_comparison_is_noticed(self) -> None:
        """Reading OutsideRetainedEpochs is exactly the cheap fix the page names."""
        self.edit(
            DECRYPT,
            "            if (access == GroupEpochAccess.BeforeThisDevice) {",
            "            if (access == GroupEpochAccess.OutsideRetainedEpochs) {\n"
            "                return AppResult.Failure(MessageError.KeyUnavailable)\n"
            "            }\n"
            "            if (access == GroupEpochAccess.BeforeThisDevice) {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("comparisons", result.stdout)

    def test_a_future_arm_in_reach_for_is_noticed(self) -> None:
        self.edit(
            STORE,
            "    epoch < joinedEpoch -> MlsLeafEpochReach.BeforeThisLeafJoined",
            "    epoch > currentEpoch ?: epoch -> MlsLeafEpochReach.Unknown\n"
            "    epoch < joinedEpoch -> MlsLeafEpochReach.BeforeThisLeafJoined",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("future epoch", result.stdout)

    def test_a_transfer_carrier_is_noticed(self) -> None:
        """A history-transfer type is the third kind getting a producer."""
        path = self.tmp / "core" / "HistoryTransfer.kt"
        path.write_text(
            "package com.metoly.metochat.core\n\n"
            "internal sealed interface HistoryTransfer\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("transfer carriers", result.stdout)

    # --- the enums losing shape is the page's premise going stale -----------

    def test_a_fifth_access_member_is_noticed(self) -> None:
        self.edit(
            ACCESS,
            "    /** No local record: nothing may be claimed in either direction, and the message stays sealed. */\n    Unknown,",
            "    /** No local record: nothing may be claimed in either direction, and the message stays sealed. */\n"
            "    Unknown,\n\n    FutureEpoch,",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("GroupEpochAccess members", result.stdout)

    def test_a_missing_reach_member_is_noticed(self) -> None:
        self.edit(STORE, "    OutsideRetainedEpochs,\n", "")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsLeafEpochReach members", result.stdout)

    # --- the page must keep declaring the gap ------------------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(PAGE, "**0** production call sites can transfer an epoch key", "no transfer")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(PAGE, "**Box:** `P04-036 [IMPL]`", "**Box:** `P04-036 [IMPL]` CLOSED")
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

    def test_closing_the_box_in_the_roadmap_is_caught(self) -> None:
        self.edit(ROADMAP, "- [ ] **P04-036", "- [x] **P04-036")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("open", result.stdout.lower())


if __name__ == "__main__":
    unittest.main()
