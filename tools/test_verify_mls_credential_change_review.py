"""Tests for tools/verify-mls-credential-change-review.py (P04-027).

The premise is that the review flow is complete and guards the send path, while
the box asks for a guard on the Add/Update commit path. These tests break both
directions: a second reader appearing means the box may be closable, and a
review that gains a dismiss means the flow stopped requiring a decision.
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
GATE = ROOT / "tools/verify-mls-credential-change-review.py"

NOTICE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyChangeNotice.kt"
LEAFSET = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt"
SENDER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
COORD = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
GROUPS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt"
REPO = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
PAGE = "docs/security/mls-credential-change-review.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_027_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)

        for root in CLIENT_ROOTS:
            (self.tmp / root).mkdir(parents=True)

        # One declaration, two readers: exactly the shape the gate pins.
        self.write(
            LEAFSET,
            "package probe\n\n"
            "internal class Checkpoint {\n"
            "    fun hasCredentialReview(): Boolean = ids.isNotEmpty()\n"
            "}\n",
        )
        self.write(
            COORD,
            "package probe\n\n"
            "internal class Coord {\n"
            "    fun ok(): Boolean = !refreshed.hasCredentialReview()\n"
            "}\n",
        )
        self.write(
            SENDER,
            "package probe\n\n"
            "internal class Sender {\n"
            "    fun go() {\n"
            "        if (conversation.checkpoint.hasCredentialReview() && existing == null) {\n"
            "            return@withLock MlsOutgoingCommitResult.CredentialChangeBlocked\n"
            "        }\n"
            "    }\n"
            "}\n",
        )
        self.write(
            NOTICE,
            "package probe\n\n"
            "internal class KeyChangeNoticeQueue {\n"
            "    fun approve(a: String): Boolean {\n"
            "        if (notice.presentedVersion != version || "
            "notice.presentedFingerprint != reviewedFingerprint) return false\n"
            "        return true\n"
            "    }\n"
            "    fun refuse(a: String): Boolean = true\n"
            "}\n",
        )
        self.write(
            GROUPS,
            "package probe\n\n"
            "internal class Groups {\n"
            "    override suspend fun addMembers(id: String) =\n"
            "        mutate(id) { remote.addMembers(id) }\n"
            "}\n",
        )
        self.write(
            REPO,
            "package probe\n\n"
            "internal fun map(r: Result) = when (r) {\n"
            "    MlsOutgoingCommitResult.CredentialChangeBlocked -> fail()\n"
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

    # --- a reader on the Add path is the box becoming closable -------------

    def test_a_third_consumer_is_noticed(self) -> None:
        self.write(
            GROUPS,
            "package probe\n\n"
            "internal class Groups {\n"
            "    override suspend fun addMembers(id: String) =\n"
            "        mutate(id) { if (checkpoint.hasCredentialReview()) return; "
            "remote.addMembers(id) }\n"
            "}\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("consumers", result.stdout)

    def test_a_replaced_consumer_is_noticed(self) -> None:
        self.write(
            SENDER,
            "package probe\n\ninternal class Sender\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)

    # --- the review flow losing its teeth matters -------------------------

    def test_adding_a_dismiss_is_caught(self) -> None:
        self.edit(
            NOTICE,
            "    fun refuse(a: String): Boolean = true",
            "    fun refuse(a: String): Boolean = true\n"
            "    fun dismiss(a: String) { notices.clear() }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("dismiss", result.stdout)

    def test_weakening_the_approval_guard_is_caught(self) -> None:
        self.edit(
            NOTICE,
            "        if (notice.presentedVersion != version || "
            "notice.presentedFingerprint != reviewedFingerprint) return false",
            "        if (notice.presentedVersion != version) return false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("approval guards", result.stdout)

    # --- an Add path constructing a commit moves the target ---------------

    def test_a_native_call_on_the_add_path_is_noticed(self) -> None:
        self.edit(
            GROUPS,
            "        mutate(id) { remote.addMembers(id) }",
            "        mutate(id) { native.addMembers(id); remote.addMembers(id) }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("native calls", result.stdout)

    def test_a_lost_result_mapping_is_noticed(self) -> None:
        self.edit(
            REPO,
            "    MlsOutgoingCommitResult.CredentialChangeBlocked -> fail()",
            "    else -> fail()",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MessageError", result.stdout)

    # --- the page must keep declaring the mismatch -----------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(PAGE, "it guards the wrong door", "it is fine")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_dropping_the_seat_correction_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("seat", "place"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("seat", result.stdout)

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(PAGE, "**Box:** `P04-027 [IMPL]`", "**Box:** `P04-027 [IMPL]` CLOSED")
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
