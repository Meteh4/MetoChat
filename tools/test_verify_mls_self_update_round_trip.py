"""Tests for tools/verify-mls-self-update-round-trip.py (P04-068).

Two premises: nothing rotates a leaf, and the methods that would rotate one are
behind a feature this crate does not enable. The second is why the gate exists -
a self-update written against `self_update` would read as done and never build.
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
GATE = ROOT / "tools/verify-mls-self-update-round-trip.py"

LIFECYCLE = "native/mls-core/src/lifecycle.rs"
CARGO = "native/mls-core/Cargo.toml"
ADAPTER = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt"
PAGE = "docs/security/mls-self-update-round-trip.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_068_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)

        src = self.tmp / "native/mls-core/src"
        src.mkdir(parents=True)
        # One production add_members, and a test module after the cfg boundary that
        # also calls it - the gate must count only the first.
        (src / "lifecycle.rs").write_text(
            "pub(crate) fn prepare_group() {\n"
            "    let (commit, welcome, _) = group.add_members(&p, &k, &pk);\n"
            "    group.merge_pending_commit(&p);\n"
            "}\n"
            "#[cfg(test)]\n"
            "mod tests {\n"
            "    fn t() { group.add_members(&p, &k, &pk); }\n"
            "}\n",
            encoding="utf-8",
        )
        (self.tmp / CARGO).write_text(
            "[features]\ndefault = []\n\n"
            '[dependencies]\nopenmls = { version = "=0.9.2", default-features = false, '
            'features = ["fork-resolution"] }\n',
            encoding="utf-8",
        )

        for root in CLIENT_ROOTS:
            (self.tmp / root).mkdir(parents=True)

        self.write(
            ADAPTER,
            "package probe\n\n"
            "public sealed interface MlsProposalIntent {\n"
            "    public data object SelfUpdate : MlsProposalIntent\n"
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

    # --- a self-update appearing is the box becoming closable -------------

    def test_a_production_self_update_is_noticed(self) -> None:
        self.edit(
            LIFECYCLE,
            "    group.merge_pending_commit(&p);",
            "    group.merge_pending_commit(&p);\n"
            "    let _ = group.propose_self_update(&p, &k, params);",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("self_update", result.stdout)

    def test_a_test_only_self_update_is_not_counted(self) -> None:
        """The cfg(test) boundary must keep a fixture from satisfying the pin."""
        self.edit(
            LIFECYCLE,
            "    fn t() { group.add_members(&p, &k, &pk); }",
            "    fn t() { group.propose_self_update(&p, &k, params); }",
        )
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_a_kotlin_caller_is_noticed(self) -> None:
        self.write(
            "core/Caller.kt",
            "package probe\n\ninternal val intent = MlsProposalIntent.SelfUpdate\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("callers", result.stdout)

    def test_cadence_state_is_noticed(self) -> None:
        self.write(
            "core/Cadence.kt",
            "package probe\n\ninternal var selfUpdateDue = false\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("cadence", result.stdout)

    # --- enabling test-utils is a decision, not a fix ---------------------

    def test_enabling_test_utils_is_noticed(self) -> None:
        self.edit(
            CARGO,
            'features = ["fork-resolution"] }',
            'features = ["fork-resolution", "test-utils"] }',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("test-utils", result.stdout)

    def test_moving_add_members_off_the_gated_api_is_noticed(self) -> None:
        self.edit(
            LIFECYCLE,
            "    let (commit, welcome, _) = group.add_members(&p, &k, &pk);",
            "    let (commit, welcome, _) = group.commit_builder().build(&p, &k);",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("add_members", result.stdout)

    # --- the page must keep the open question visible ---------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(PAGE, "it is a feature\nflag the crate does not enable", "it is simple")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_dropping_the_build_command_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("cargo check --all-targets", "a build"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("command", result.stdout)

    def test_claiming_the_box_is_closed_is_caught(self) -> None:
        self.edit(PAGE, "**Box:** `P04-068 [IMPL]`", "**Box:** `P04-068 [IMPL]` CLOSED")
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
