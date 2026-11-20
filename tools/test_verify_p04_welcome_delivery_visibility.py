"""Tests for tools/verify-p04-welcome-delivery-visibility.py.

The gate exists to keep P04-028 open on its middle clause. The dangerous failure mode
is the opposite one: the box gets closed because someone built a UI badge, and the gate
keeps passing because it was never re-pointed. So each test makes the tree look like a
closure and asserts the gate notices.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-welcome-delivery-visibility.py"

STORE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsWelcomeAcknowledgementStore.kt"
COORD = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
PAGE = "docs/security/p04-028-welcome-delivery-and-partial-join.md"
UI = "feature/groups/impl/src/commonMain/kotlin/com/metoly/metochat/feature/groups/impl/ui/GroupsContract.kt"
UI_NEEDED = ("feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_welcome_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        # Copy `feature/` first: `UI` lives inside it, and copytree refuses an existing
        # destination, so creating the parent for `UI` first would collide.
        if (ROOT / "feature").is_dir():
            shutil.copytree(ROOT / "feature", self.tmp / "feature")
        for rel in (STORE, COORD, PAGE):
            dst = self.tmp / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dst)
        for root_name in UI_NEEDED:
            if root_name == "feature":
                continue
            base = self.tmp / root_name
            base.mkdir(parents=True, exist_ok=True)
            (base / "placeholder.kt").write_text("// fixture root\n", encoding="utf-8")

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

    def test_a_visible_partial_join_is_caught(self) -> None:
        """If someone actually builds the missing clause, this gate must go red."""
        self.edit(
            UI,
            "val isWelcomeEmpty: Boolean",
            "val partiallyJoinedLeafIds: Set<String> = emptySet()\n    val isWelcomeEmpty: Boolean",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("re-measure", result.stdout)

    def test_losing_a_resume_read_is_caught(self) -> None:
        self.edit(COORD, "!it.joined && it.conversationId == conversationId", "it.conversationId == conversationId")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(".joined", result.stdout)

    def test_losing_the_leaf_identity_is_caught(self) -> None:
        """Identity must stay per-device, or the tracking is per-group and useless."""
        self.edit(STORE, "    val deviceId: String,", "")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("deviceId", result.stdout)

    def test_losing_the_joined_flag_is_caught(self) -> None:
        self.edit(STORE, "val joined: Boolean = false", "val done: Boolean = false")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("joined", result.stdout)

    def test_the_page_feature_count_drifting_is_caught(self) -> None:
        self.edit(
            PAGE,
            "`feature/` contains 37 mentions",
            "`feature/` contains 41 mentions",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("measured", result.stdout)

    def test_the_page_losing_its_box_line_is_caught(self) -> None:
        self.edit(PAGE, "**Box:** P04-028.", "**Box:** P04-029.")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-028", result.stdout)

    def test_losing_the_epoch_key_is_caught(self) -> None:
        """Per-epoch tracking is the box's first word; an epoch-less entry is per-group."""
        self.edit(STORE, "    val epoch: Long,", "")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("epoch", result.stdout)


if __name__ == "__main__":
    unittest.main()
