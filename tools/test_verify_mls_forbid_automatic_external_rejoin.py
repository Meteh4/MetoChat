"""Tests for tools/verify-mls-forbid-automatic-external-rejoin.py (P04-065).

Both halves of this acceptance hold vacuously, which is exactly the state a gate
has to guard: the box is not "done", it is "unreachable", and that changes the
moment an external-join capability or a recovery action appears. Each test
breaks one of those in one direction.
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
GATE = ROOT / "tools/verify-mls-forbid-automatic-external-rejoin.py"

ATOMIC = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt"
PAGE = "docs/security/mls-forbid-automatic-external-rejoin.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_065_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)

        # A minimal but real Rust tree: the gate reads every .rs under this path,
        # so an empty directory would make the "no external join" assertions pass
        # for the wrong reason.
        src = self.tmp / "native/mls-core/src"
        src.mkdir(parents=True)
        (src / "lifecycle.rs").write_text(
            "// join path\n"
            "pub(crate) fn join_group() {\n"
            "    let staged = StagedWelcome::new_from_welcome(&p, &c, w, t);\n"
            "    group.process_message(&provider, protocol);\n"
            "}\n",
            encoding="utf-8",
        )

        for root in CLIENT_ROOTS:
            (self.tmp / root).mkdir(parents=True)
            (self.tmp / root / "Placeholder.kt").write_text(
                "package placeholder\n", encoding="utf-8"
            )

        # One file supplies every Kotlin figure the gate reads, so each count has
        # a real source and a mutation has somewhere to land.
        self.atomic = self.tmp / ATOMIC
        self.atomic.parent.mkdir(parents=True, exist_ok=True)
        self.atomic.write_text(
            "package com.metoly.metochat.core.data.e2ee\n\n"
            "internal sealed interface MlsAtomicCommitRefusal {\n"
            "    data object InvalidInput : MlsAtomicCommitRefusal\n"
            "    data object GroupState : MlsAtomicCommitRefusal\n"
            "    data object Write : MlsAtomicCommitRefusal\n"
            "}\n"
            # Five abort raises live in this same file in the real tree, which is
            # where the gate reads them from.
            + "\n".join(f"internal fun abort{i}() = AtomicCommitAbort(x)" for i in range(5))
            + "\n",
            encoding="utf-8",
        )
        # Twelve screens that share the name and mean nothing here.
        (self.tmp / "feature" / "Screens.kt").write_text(
            "package probe\n\n"
            # `GroupInfoScreen(` and not `GroupInfoScreen0`: the gate's boundary is
            # `\bGroupInfoScreen\b`, which does not match before a digit.
            + "\n".join("internal fun GroupInfoScreen() = Unit" for _ in range(12))
            + "\n",
            encoding="utf-8",
        )

        for rel in (PAGE, ROADMAP):
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def test_gate_passes_on_the_fixture(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- an external-join capability appearing is the box moving -----------

    def test_a_group_info_reference_is_noticed(self) -> None:
        rust = self.tmp / "native/mls-core/src/lifecycle.rs"
        rust.write_text(
            rust.read_text() + "\nfn x(gi: GroupInfo) {}\n", encoding="utf-8"
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("GroupInfo", result.stdout)

    def test_a_staged_external_join_is_noticed(self) -> None:
        rust = self.tmp / "native/mls-core/src/lifecycle.rs"
        rust.write_text(
            rust.read_text() + "\nfn y() { StagedExternalJoin::new(); }\n", encoding="utf-8"
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("external-join", result.stdout)

    def test_a_third_entry_path_is_noticed(self) -> None:
        rust = self.tmp / "native/mls-core/src/lifecycle.rs"
        rust.write_text(
            "// join path\npub(crate) fn join_group() { }\n", encoding="utf-8"
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("entry paths", result.stdout)

    # --- a recovery action appearing makes the positive clause meetable ----

    def test_a_ui_recovery_action_is_noticed(self) -> None:
        (self.tmp / "feature" / "Repair.kt").write_text(
            "package probe\n\ninternal fun recoverGroup() = Unit\n", encoding="utf-8"
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("recovery action", result.stdout)

    def test_an_mls_group_info_carrier_in_kotlin_is_noticed(self) -> None:
        (self.tmp / "core" / "Carrier.kt").write_text(
            "package probe\n\ninternal val mlsGroupInfo = 0\n", encoding="utf-8"
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Kotlin MLS GroupInfo", result.stdout)

    def test_a_changed_refusal_shape_is_noticed(self) -> None:
        text = self.atomic.read_text(encoding="utf-8")
        self.atomic.write_text(
            text.replace(
                "    data object Write : MlsAtomicCommitRefusal",
                "    data object Write : MlsAtomicCommitRefusal\n"
                "    data object Recoverable : MlsAtomicCommitRefusal",
            ),
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsAtomicCommitRefusal", result.stdout)

    def test_a_changed_abort_count_is_noticed(self) -> None:
        text = self.atomic.read_text(encoding="utf-8")
        self.atomic.write_text(
            "\n".join(l for l in text.splitlines() if "abort4" not in l) + "\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("AtomicCommitAbort", result.stdout)

    # --- the page must keep declaring the vacuum --------------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("both hold vacuously", "this holds"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_dropping_the_screen_disclaimer_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("GroupInfoScreen", "the screen"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("disclaim", result.stdout)

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(
            text.replace("**Box:** `P04-065 [IMPL]`", "**Box:** `P04-065 [IMPL]` CLOSED"),
            encoding="utf-8",
        )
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
