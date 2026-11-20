"""Mutation cases for the P04-017 voluntary-leave and local-retirement verifier."""

from __future__ import annotations

import importlib.util
import io
import os
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-voluntary-leave-and-local-retirement.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_017", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04017VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_017_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        for rel_dir, suffixes in (
            (gate.SQL_DIR, (".sql",)),
            (gate.NATIVE_DIR, (".rs",)),
            ("core/data/src", (".kt",)),
        ):
            for src in (REPO_ROOT / rel_dir).rglob("*"):
                if not src.is_file() or (suffixes and src.suffix not in suffixes):
                    continue
                self.link_file(src, tmp / src.relative_to(REPO_ROOT))
        for src in sorted((REPO_ROOT / "tools").glob("verify-*.py")):
            self.copy_file(src, tmp / src.relative_to(REPO_ROOT))
        return tmp

    @staticmethod
    def copy_file(src: Path, dst: Path) -> None:
        dst.parent.mkdir(parents=True, exist_ok=True)
        if not dst.exists():
            shutil.copy2(src, dst)

    @staticmethod
    def link_file(src: Path, dst: Path) -> None:
        dst.parent.mkdir(parents=True, exist_ok=True)
        if not dst.exists():
            os.link(src, dst)

    def write_rel(self, root: Path, rel: str, content: str) -> None:
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            path.unlink()
        path.write_text(content, encoding="utf-8")

    def replace_once(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        count = text.count(old)
        self.assertEqual(count, 1, f"expected one {old!r} in {rel}; found {count}")
        self.write_rel(root, rel, text.replace(old, new, 1))

    def assert_fails_with(self, root: Path, token: str) -> list[str]:
        findings = gate.findings(root)
        self.assertTrue(
            any(token in finding for finding in findings),
            f"expected a finding containing {token!r}; got {findings}",
        )
        return findings

    def assert_clean(self, root: Path) -> None:
        self.assertEqual(gate.findings(root), [])

    # --- control ---

    def test_01_live_repository_passes(self) -> None:
        self.assert_clean(REPO_ROOT)

    def test_02_staged_copy_passes(self) -> None:
        self.assert_clean(self.stage_tree())

    def test_03_cli_report_lists_every_measurement(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(REPO_ROOT), "--report"])
        self.assertEqual(code, 0)
        self.assertEqual(err.getvalue(), "")
        for key in gate.MEASURED_KEYS:
            self.assertIn(key, out.getvalue())

    def test_04_cli_fails_when_the_page_is_missing(self) -> None:
        root = self.stage_tree()
        (root / gate.DOC).unlink()
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 1)
        self.assertIn("F1: missing security page", err.getvalue())

    def test_05_every_figure_matches_a_recomputation(self) -> None:
        stated = gate.parse_measured((REPO_ROOT / gate.DOC).read_text(encoding="utf-8"))
        self.assertIsNotNone(stated)
        self.assertEqual(stated, gate.measured(REPO_ROOT))

    # --- F1 ---

    def test_06_f1_requires_the_box_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-017", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-017")

    def test_07_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "with local state retirement.", "with retirement.")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_08_f1_requires_the_acceptance_verbatim_including_per_policy(self) -> None:
        """`per policy` is the part a paraphrase drops first, and it is the operative qualifier."""
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "deleted per policy.", "deleted.")
        self.assert_fails_with(root, "does not quote the acceptance clause verbatim")

    def test_09_f1_rejects_a_todo(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "TBD\n\n## 7. References")
        self.assert_fails_with(root, "TODO/TBD/placeholder")

    def test_10_f1_requires_five_sections(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        for n in (5, 6, 7):
            text = text.replace(f"## {n}. ", f"### {n}. ")
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "needs at least five numbered sections")

    def test_11_f1_rejects_an_overlong_prose_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "word " * 40 + "\n\n## 7. References")
        self.assert_fails_with(root, "exceeds 120 columns")

    # --- F2 ---

    def test_12_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("## 1.")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_13_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "nullable coordinator parameters defaulting to null = 1;\n", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_14_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "groups whose deletion tombstone a late callback still meets = 5",
            "groups whose deletion tombstone a late callback still meets = 5;\ninvented = 1",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "cached stores cleared inside the retirement transaction = 6",
            "cached stores cleared inside the retirement transaction = six",
        )
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_16_f2_rejects_a_flipped_leave_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "production native Leave proposals constructed = 0",
                          "production native Leave proposals constructed = 1")
        self.assert_fails_with(root, "`production native Leave proposals constructed` says 1")

    def test_17_f2_rejects_a_flipped_nullable_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "nullable coordinator parameters defaulting to null = 1",
                          "nullable coordinator parameters defaulting to null = 0")
        self.assert_fails_with(root, "`nullable coordinator parameters defaulting to null` says 0")

    def test_18_f2_rejects_a_flipped_store_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "cached stores cleared inside the retirement transaction = 6",
                          "cached stores cleared inside the retirement transaction = 5")
        self.assert_fails_with(root, "`cached stores cleared inside the retirement transaction` says 5")

    # --- F3 ---

    def test_19_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-017", "- [x] **P04-017")
        self.assert_fails_with(root, "is ticked [x] while closing preconditions remain unmet")

    def test_20_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-017", "- [~] **P04-017")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_21_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-017" in line)
        self.assertTrue(lines[idx + 1].startswith("  * **MEASURED "))
        del lines[idx + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-017")

    def test_22_f3_requires_the_note_to_name_the_page_and_gate(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP,
                          "Evidence page `docs/security/mls-voluntary-leave-and-local-retirement.md`, gate",
                          "Evidence page `docs/security/other.md`, gate")
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_23_f3_rejects_a_second_anchor_for_the_page(self) -> None:
        root = self.stage_tree()
        path = root / gate.ROADMAP
        text = path.read_text(encoding="utf-8")
        self.assertEqual(text.count(f"Evidence page `{gate.DOC}`"), 1)
        self.write_rel(
            root, gate.ROADMAP,
            text.replace("## 6. Change and blocker log",
                         f"| 2026-11-17 | X | Evidence page `{gate.DOC}` duplicated | y | z |\n\n"
                         "## 6. Change and blocker log", 1),
        )
        self.assert_fails_with(root, "anchors; the note must be the only one a mutation can edit")

    def test_24_f3_requires_the_page_to_keep_saying_open(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-017 — left OPEN on purpose", "**Box:** P04-017 — closed")
        self.assert_fails_with(root, "dropped 'left OPEN on purpose'")

    def test_25_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-016", "- [x] **P04-016")
        self.assert_fails_with(root, "companion box P04-016 is now [x]")

    def test_26_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-068" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-068 missing")

    def test_27_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 17 | 50 |", "| P04 | 68 | 14 | 53 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_28_f3_accepts_a_tick_once_the_leave_lands_and_the_weaknesses_close(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.RS_LIFE, "            Ok(staged) => staged,",
            "            let _ = group.propose_leave(&provider);\n            Ok(staged) => staged,",
        )
        # close both weaknesses: a required coordinator and a checked result
        self.replace_once(
            root, gate.KT_REPO,
            "    private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null,",
            "    private val groupStateDeletion: MlsGroupStateDeletionCoordinator,",
        )
        self.replace_once(
            root, gate.KT_REPO,
            "        val retired = groupStateDeletion?.deleteConversationGroup(conversationId)",
            "        check(groupStateDeletion?.deleteConversationGroup(conversationId) == true)",
        )
        got = gate.measured(root)
        self.assertEqual(got[gate.MEASURED_KEYS[0]], 1)
        self.assertEqual(got[gate.MEASURED_KEYS[3]], 0)
        self.assertEqual(got[gate.MEASURED_KEYS[4]], 0)
        findings = gate.findings(root)
        self.assertTrue(
            any("every P04-017 closing precondition now measures present" in f for f in findings),
            f"expected the opposite-direction finding; got {findings}",
        )

    def test_29_f3_rejects_a_moved_holding_guard(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_REPO, "            outbox.deleteConversation(conversationId)\n", "")
        self.assert_fails_with(root, "a P04-017 holding guard moved")

    # --- F4 ---

    def test_30_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "- `native/mls-core/src/receive.rs:270`", "- `receiveX.rs:270`")
        self.assert_fails_with(root, "cites unknown file")

    def test_31_f4_rejects_a_range_past_eof(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`native/mls-core/src/receive.rs:270`",
                          "`native/mls-core/src/receive.rs:9000-9002`")
        self.assert_fails_with(root, "outside")

    def test_32_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "Then see :404 alone.\n\n## 7. References")
        self.assert_fails_with(root, "orphan bare cite")

    def test_33_f4_rejects_a_dropped_pin(self) -> None:
        """A pin survives as long as *any* cite still covers it, so the case must drop them all."""
        root = self.stage_tree()
        path = root / gate.DOC
        text = path.read_text(encoding="utf-8")
        long_form = ("`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/"
                     "OfflineFirstGroupRepository.kt:466-478`")
        short_form = "`OfflineFirstGroupRepository.kt:466-478`"
        self.assertEqual(text.count(long_form), 1)
        # §2's prose cite and §7's full-path line both cover the pin; the case drops every form.
        self.assertIn(short_form, text)
        text = text.replace(long_form, "`retireGroup` in the same file")
        text = text.replace(short_form, "`retireGroup` in the same file")
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_34_f4_rejects_a_source_that_moved_under_its_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_REPO,
                          "        val retired = groupStateDeletion?.deleteConversationGroup(conversationId)",
                          "        val retired = groupStateDeletion?.deleteGroup(conversationId)")
        self.assert_fails_with(root, "no longer carries")

    # --- F5 ---

    def test_35_f5_fires_when_a_leave_path_lands(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.RS_LIFE, "            Ok(staged) => staged,",
                          "            let _ = group.propose_leave(&provider);\n            Ok(staged) => staged,")
        self.assert_fails_with(root, "a production Leave path now exists in native")

    def test_36_f5_fires_when_leave_stops_retiring(self) -> None:
        root = self.stage_tree()
        path = root / gate.KT_REPO
        text = path.read_text(encoding="utf-8")
        # `retireGroup` has more than one caller; only the one inside leaveGroup is the leave path.
        # Slice the leaveGroup body exactly, because removeMember also retires (it self-removes).
        start = text.index("override suspend fun leaveGroup(")
        end = text.index("private suspend fun mutate(", start)
        body = text[start:end]
        self.assertEqual(body.count("retireGroup(conversationId.value)"), 1)
        self.write_rel(root, gate.KT_REPO,
                       text[:start] + body.replace("        retireGroup(conversationId.value)\n", "", 1) + text[end:])
        self.assert_fails_with(root, "no longer retires local group state")

    def test_37_f5_fires_when_the_retirement_call_changes_shape(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_REPO,
                          "        val retired = groupStateDeletion?.deleteConversationGroup(conversationId)",
                          "        val retired = groupStateDeletion?.deleteConversation(conversationId)")
        self.assert_fails_with(root, "the retirement call changed shape")

    # --- F6 ---

    def test_38_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "P04-017 is now closed.\n\n## 7. References")
        self.assert_fails_with(root, "claims P04-017 is closed")

    def test_39_f6_rejects_a_roster_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The leaving device leaves the group.\n\n## 7. References")
        self.assert_fails_with(root, "credits a Leave that the codebase never constructs")

    def test_40_f6_rejects_an_unconditional_deletion_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "Local secrets are always deleted.\n\n## 7. References")
        self.assert_fails_with(root, "claims an unconditional deletion")

    def test_41_f6_rejects_a_server_eviction_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The server evicts the leaf from the epoch.\n\n## 7. References")
        self.assert_fails_with(root, "credits the server with an MLS transition")

    def test_42_f6_allows_a_negated_sentence(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The server never evicts the leaf from the epoch.\n\n## 7. References")
        self.assert_clean(root)

    def test_43_f6_does_not_fire_on_the_acceptance_line_itself(self) -> None:
        """The acceptance is the claim under test; quoting it cannot be overreach."""
        root = self.stage_tree()
        findings = gate.findings(root)
        self.assertFalse([f for f in findings if "unconditional deletion" in f], findings)

    # --- F7 ---

    def test_44_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        lines = [line for line in lines if not line.startswith(f"| `python3 {gate.GATE}` |")]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "is not registered as an exit-0 entry point")

    def test_45_f7_requires_the_row_to_name_box_and_page(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        lines[idx] = lines[idx].replace(f"`{gate.DOC}`", "`docs/security/other.md`")
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "must name both")

    def test_46_f7_requires_the_layer_section(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Layer status.**", "Layers.")
        self.assert_fails_with(root, "missing `**Layer status.**`")

    def test_47_f7_requires_every_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "- `cargo`: not run — no Rust toolchain; `delete_group_state` is read, not exercised.\n", "")
        self.assert_fails_with(root, "no verdict for `cargo`")

    def test_48_a_pin_survives_a_second_cite_of_the_same_range(self) -> None:
        """Dropping one of two cites that cover a pin is not dropping the pin."""
        root = self.stage_tree()
        path = root / gate.DOC
        text = path.read_text(encoding="utf-8")
        short_form = "`OfflineFirstGroupRepository.kt:466-478`"
        self.assertIn(short_form, text)
        self.write_rel(root, gate.DOC, text.replace(short_form, "`retireGroup` here", 1))
        findings = gate.findings(root)
        self.assertFalse(
            [f for f in findings if "466-470" in f and "no longer cites" in f],
            f"the full-path cite in §7 still covers the pin; got {findings}",
        )



if __name__ == "__main__":
    unittest.main()
