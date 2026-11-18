"""Mutation cases for the P04-016 member-remove and epoch-rotation verifier."""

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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-member-remove-and-epoch-rotation.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_016", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (
    gate.DOC,
    gate.ROADMAP,
    gate.BASELINE,
    gate.HANDOFF,
    gate.HANDOVER,
    gate.GATE,
    gate.SUITE,
)


class P04016VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_016_test_"))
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

    def replace_all(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"missing {old!r} in {rel}")
        self.write_rel(root, rel, text.replace(old, new))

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

    def test_05_every_measured_figure_matches_a_recomputation(self) -> None:
        stated = gate.parse_measured((REPO_ROOT / gate.DOC).read_text(encoding="utf-8"))
        self.assertIsNotNone(stated)
        self.assertEqual(stated, gate.measured(REPO_ROOT))

    # --- F1 ---

    def test_06_f1_requires_the_box_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-016", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-016")

    def test_07_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "with the resulting epoch rotation.", "with rotation.")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_08_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "the removed account/device cannot derive the next epoch's secrets.",
            "the removed device is excluded.",
        )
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

    def test_11_f1_rejects_a_missing_box_in_the_roadmap(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-016" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "P04-016 is missing from")

    # --- F2 ---

    def test_12_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("## 1.")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_13_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "client remove entry points that reach the MLS layer = 0;\n", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_14_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "server functions that advance an MLS epoch without a client commit = 0",
            "server functions that advance an MLS epoch without a client commit = 0;\ninvented figure = 2",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "past MLS epochs retained for delayed application messages = 5",
            "past MLS epochs retained for delayed application messages = five",
        )
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_16_f2_rejects_a_flipped_remove_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "production native Remove proposals constructed = 0",
                          "production native Remove proposals constructed = 2")
        self.assert_fails_with(root, "`production native Remove proposals constructed` says 2")

    def test_17_f2_rejects_a_flipped_lifecycle_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "commit-log readers filtering mls_devices by lifecycle = 0",
                          "commit-log readers filtering mls_devices by lifecycle = 3")
        self.assert_fails_with(root, "`commit-log readers filtering mls_devices by lifecycle` says 3")

    def test_18_f2_rejects_a_flipped_epoch_cap(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "past MLS epochs retained for delayed application messages = 5",
                          "past MLS epochs retained for delayed application messages = 7")
        self.assert_fails_with(root, "`past MLS epochs retained for delayed application messages` says 7")

    # --- F3 ---

    def test_19_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-016", "- [x] **P04-016")
        self.assert_fails_with(root, "is ticked [x] while closing preconditions remain unmet")

    def test_20_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-016", "- [~] **P04-016")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_21_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-016" in line)
        self.assertTrue(lines[idx + 1].startswith("  * **MEASURED "))
        del lines[idx + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-016")

    def test_22_f3_requires_the_note_to_name_the_page_and_gate(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP,
                          "Evidence page `docs/security/mls-member-remove-and-epoch-rotation.md`, gate",
                          "Evidence page `docs/security/other.md`, gate")
        self.assert_fails_with(root, "MEASURED sub-bullet is missing `docs/security/mls-member-remove-and-epoch-rotation.md`")

    def test_23_f3_requires_the_open_reason_in_the_note(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "left OPEN on purpose (`[ ]` retained; the rotation holds",
                          "kept open (`[ ]` retained; the rotation holds")
        self.assert_fails_with(root, "must say 'left OPEN on purpose'")

    def test_24_f3_requires_the_page_to_keep_saying_open(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-016 — left OPEN on purpose", "**Box:** P04-016 — closed")
        self.assert_fails_with(root, "dropped 'left OPEN on purpose'")

    def test_25_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-010", "- [x] **P04-010")
        self.assert_fails_with(root, "companion box P04-010 is now [x]")

    def test_26_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-022" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-022 missing")

    def test_27_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 14 | 53 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_28_f3_accepts_a_tick_once_both_zeroes_close(self) -> None:
        root = self.stage_tree()
        # Land a production Remove path and a lifecycle filter, then close the note and tick.
        self.replace_once(
            root, gate.RS_LIFE,
            "            Ok(staged) => staged,",
            "            let _ = group.remove_members(&provider, &[LeafNodeIndex::new(0)]);\n"
            "            Ok(staged) => staged,",
        )
        self.replace_once(
            root, gate.SQL_SEQ,
            "     where d.user_id = me;",
            "     where d.user_id = me and d.lifecycle = 'active';",
        )
        self.assertEqual(gate.measured(root)[gate.MEASURED_KEYS[0]], 1)
        self.assertEqual(gate.measured(root)[gate.MEASURED_KEYS[4]], 1)
        findings = gate.findings(root)
        self.assertTrue(
            any("every P04-016 closing precondition now measures present" in f for f in findings),
            f"expected the opposite-direction finding; got {findings}",
        )

    def test_29_f3_rejects_a_moved_holding_guard(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.RS_POLICY, "const MAX_PAST_EPOCHS: usize = 5;",
                          "const MAX_PAST_EPOCHS: usize = 0;")
        self.assert_fails_with(root, "a P04-016 holding guard moved")

    # --- F4 ---

    def test_30_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "- `native/mls-core/src/lifecycle.rs:424-431`",
            "- `lifecycleX.rs:424-431`",
        )
        self.assert_fails_with(root, "cites unknown file")

    def test_31_f4_rejects_a_range_past_eof(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`operational_policy.rs:15-16`", "`operational_policy.rs:9000-9002`")
        self.assert_fails_with(root, "outside")

    def test_32_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "Then see :404 alone.\n\n## 7. References")
        self.assert_fails_with(root, "orphan bare cite")

    def test_33_f4_rejects_a_dropped_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`operational_policy.rs:62-68`", "`operational_policy.rs:62-67`")
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_34_f4_rejects_a_source_that_moved_under_its_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_REMOVE,
                          "    delete from public.conversation_participants\n"
                          "    where conversation_id = p_conversation_id and user_id = p_member_id;",
                          "    delete from public.conversation_members\n"
                          "    where conversation_id = p_conversation_id and user_id = p_member_id;")
        self.assert_fails_with(root, "no longer carries")

    # --- F5 ---

    def test_35_f5_fires_when_a_remove_path_lands(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.RS_LIFE, "            Ok(staged) => staged,",
            "            let _ = group.remove_members(&provider, &[]);\n            Ok(staged) => staged,",
        )
        self.assert_fails_with(root, "a production Remove path now exists in native")

    def test_36_f5_fires_when_the_reader_filters_lifecycle(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_SEQ, "     where d.user_id = me;",
                          "     where d.user_id = me and d.lifecycle = 'active';")
        self.assert_fails_with(root, "the commit-log reader now filters device lifecycle")

    def test_37_f5_fires_when_the_reader_stops_admitting_participants(self) -> None:
        root = self.stage_tree()
        self.replace_all(root, gate.SQL_SEQ,
                         "        select 1 from public.conversation_participants cp",
                         "        select 1 from public.conversation_members cp")
        findings = gate.findings(root)
        self.assertTrue(
            any("no longer admits conversation participants" in f or "participant admit" in f for f in findings),
            f"expected the participant-admit finding; got {findings}",
        )

    # --- F6 ---

    def test_38_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "P04-016 is now closed.\n\n## 7. References")
        self.assert_fails_with(root, "claims P04-016 is closed")

    def test_39_f6_rejects_a_server_eviction_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The server removes the leaf from the group.\n\n## 7. References")
        self.assert_fails_with(root, "credits the server with an MLS eviction")

    def test_40_f6_rejects_a_log_denial_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "Removed devices cannot read the commit log.\n\n## 7. References")
        self.assert_fails_with(root, "claims the DS denies a removed device the commit log")

    def test_41_f6_rejects_an_enforced_guarantee(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "This guarantees the removed leaf is excluded.\n\n## 7. References")
        self.assert_fails_with(root, "claims an enforced guarantee")

    def test_42_f6_allows_a_negated_sentence(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "## 7. References",
            "The server never removes the leaf from the group; that is the whole gap.\n\n## 7. References",
        )
        self.assert_clean(root)

    # --- F7 ---

    def test_43_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        lines = [line for line in lines if not line.startswith(f"| `python3 {gate.GATE}` |")]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "is not registered as an exit-0 entry point")

    def test_44_f7_requires_the_row_to_name_box_and_page(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        lines[idx] = lines[idx].replace(f"`{gate.DOC}`", "`docs/security/other.md`")
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "must name both")

    def test_45_f7_requires_the_layer_section(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Layer status.**", "Layers.")
        self.assert_fails_with(root, "missing `**Layer status.**`")

    def test_46_f7_requires_every_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "- `cargo`: not run — no Rust toolchain, so the absence of a Remove path is read, not proved by a build.\n",
            "",
        )
        self.assert_fails_with(root, "no verdict for `cargo`")

    # --- the gate must not be blind to a stale page ---

    def test_47_a_page_describing_a_landed_remove_path_is_caught_before_the_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.RS_LIFE, "            Ok(staged) => staged,",
            "            let _ = group.remove_members(&provider, &[]);\n            Ok(staged) => staged,",
        )
        findings = gate.findings(root)
        self.assertTrue(any("F5:" in f for f in findings))
        self.assertTrue(any("says 0" in f for f in findings))

    def test_48_f3_rejects_a_second_page_anchor_in_the_roadmap(self) -> None:
        """The same lesson from the sibling gate: a duplicated path is not an anchor."""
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


if __name__ == "__main__":
    unittest.main()
