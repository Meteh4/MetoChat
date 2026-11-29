"""Tests for tools/verify-mls-welcome-bound-to-winning-commit.py (P04-063).

The premise is that the client's commit-hash check proves integrity and not
authority, and that the DS log reader hands the client superseded rows without
marking them. These tests break the server-derived superseded marker and the client pre-decode
refusal, so a regression cannot leave stale Welcome handling looking complete.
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
GATE = ROOT / "tools/verify-mls-welcome-bound-to-winning-commit.py"

LIFECYCLE = "native/mls-core/src/lifecycle.rs"
SEQ = "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"
ACK = "supabase/migrations/20261114143626_mls_group_welcome_acknowledgements.sql"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
DIRECTORY = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
# P04-059 added the fork receipt's `supersedesSeq` validation: the fixture must carry that
# hit too, or the stub measures 21 against the pin of 22 for the wrong reason.
FORK = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt"
PAGE = "docs/security/mls-welcome-bound-to-winning-commit.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

WATCHED = [LIFECYCLE, SEQ, ACK, COORDINATOR, DIRECTORY, FORK, PAGE, ROADMAP]
PRODUCTION_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_063_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in WATCHED:
            dest = self.tmp / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        # The gate walks all production Kotlin; a placeholder per root keeps the
        # field-reference count honest without copying trees, and a deliberately empty
        # root would make the reference census pass for the wrong reason.
        for root in PRODUCTION_ROOTS:
            (self.tmp / root).mkdir(exist_ok=True)
            (self.tmp / root / "Placeholder.kt").write_text(
                "package placeholder\n\ninternal const val NOTHING = 0\n", encoding="utf-8"
            )
        # The supersede count is carried by one real file; without it the gate
        # would measure a smaller fixture-specific number against a pin of 19 and
        # "pass on the real tree" would be a lie about a different tree.
        self.assertTrue((self.tmp / DIRECTORY).is_file(), "directory fixture missing")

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

    def test_debug_race_fixture_does_not_inflate_production_field_census(self) -> None:
        probe = self.tmp / "core/data/src/androidMain/kotlin/MlsP04WelcomeRaceProbe.kt"
        probe.parent.mkdir(parents=True, exist_ok=True)
        probe.write_text(
            "internal val supersedes_seq = 1L\\n"
            "internal val supersedesSeq = 2L\\n"
            "internal val supersededBySeq = 3L\\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    # --- the reader learning to filter is the box becoming closable --------

    def test_a_supersede_predicate_in_the_reader_is_noticed(self) -> None:
        """This is the fix the page asks for, so it must turn the gate red."""
        self.edit(
            SEQ,
            "          and e.commit_seq > greatest(coalesce(p_after_sequence, 0), 0)",
            "          and e.commit_seq > greatest(coalesce(p_after_sequence, 0), 0)\n"
            "          and e.supersedes_seq is null",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("predicates", result.stdout)

    def test_removing_the_server_superseded_marker_is_noticed(self) -> None:
        self.edit(SEQ, ") as superseded_by_seq,", ") as successor_seq,")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("markers", result.stdout)

    def test_removing_the_client_predecode_guard_is_noticed(self) -> None:
        self.edit(COORDINATOR, "if (event.supersededBySeq != null)", "if (false)")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("before decoding", result.stdout)

    def test_a_dropped_projection_is_noticed(self) -> None:
        self.edit(
            SEQ,
            "select o.id, o.group_id, o.epoch, o.commit_seq, o.claimed_prior_epoch, o.supersedes_seq,",
            "select o.id, o.group_id, o.epoch, o.commit_seq, o.claimed_prior_epoch,",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("occurrences", result.stdout)

    # --- the native binding changing shape matters -------------------------

    def test_a_second_hash_recomputation_is_noticed(self) -> None:
        self.edit(
            LIFECYCLE,
            "        let computed_commit_hash = Sha256::digest(accepted_commit);\n"
            "        if computed_commit_hash.as_slice() != accepted_commit_hash {\n"
            "            return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "        }",
            "        let computed_commit_hash = Sha256::digest(accepted_commit);\n"
            "        if computed_commit_hash.as_slice() != accepted_commit_hash {\n"
            "            return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "        }\n"
            "        let _again = Sha256::digest(accepted_commit);",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("recomputations", result.stdout)

    # --- the receipt binding is a different thing and must stay measured ---

    def test_removing_staged_superseded_receipt_cleanup_is_noticed(self) -> None:
        self.edit(COORDINATOR, "acknowledgements.delete(staged)", "acknowledgements.delete(event)")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("staged superseded Welcome receipt", result.stdout)

    def test_removing_native_commit_welcome_confirmation_binding_is_noticed(self) -> None:
        self.edit(
            LIFECYCLE,
            "if group_confirmation_tag != commit_confirmation_tag",
            "if group_confirmation_tag == commit_confirmation_tag",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("confirmation-tag comparisons", result.stdout)

    def test_a_removed_acknowledgement_check_is_noticed(self) -> None:
        self.edit(
            ACK,
            "       or event_hash <> lower(p_commit_hash)",
            "       or event_epoch <> p_epoch",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("acknowledgement hash checks", result.stdout)

    # --- the page must keep declaring the gap -----------------------------

    def test_deleting_the_gap_marker_is_caught(self) -> None:
        self.edit(PAGE, "a checksum. It cannot detect a substitution", "fine")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("gap", result.stdout.lower())

    def test_removing_the_authorized_closure_status_is_caught(self) -> None:
        self.edit(PAGE, "**Status: CLOSED (2026-11-17).**", "**Status: OPEN**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("authorized P04-063 closure", result.stdout)

    def test_a_page_without_figures_is_caught(self) -> None:
        page = self.tmp / PAGE
        text = page.read_text(encoding="utf-8")
        stripped = re.sub(r"\*\*\d+\*\*", "some", text)
        self.assertNotEqual(stripped, text)
        page.write_text(stripped, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("figure", result.stdout)

    def test_reopening_the_box_in_the_roadmap_is_caught(self) -> None:
        self.edit(ROADMAP, "- [x] **P04-063", "- [ ] **P04-063")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("mark P04-063 closed", result.stdout)


if __name__ == "__main__":
    unittest.main()
