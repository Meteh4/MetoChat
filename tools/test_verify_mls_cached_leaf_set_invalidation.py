"""Mutation cases for the P04-019 cached-leaf-set verifier."""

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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-cached-leaf-set-invalidation.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_019", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04019VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_019_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        for rel_dir, suffixes in (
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
        self.replace_once(root, gate.DOC, "**Box:** P04-019", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-019")

    def test_07_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "on membership/credential changes.", "on changes.")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_08_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "subsequent sends use the newly committed epoch rather than a stale",
                          "later sends use a fresh epoch rather than a stale")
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
        self.replace_once(root, gate.DOC, "post-preparation checkpoint revalidations = 1;\n", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_14_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "credential-review carriers on the checkpoint = 9",
                          "credential-review carriers on the checkpoint = 9;\ninvented = 0")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "per-send checkpoint resolutions at the sender = 1",
                          "per-send checkpoint resolutions at the sender = one")
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_16_f2_rejects_a_false_zero(self) -> None:
        """The page's whole argument is two zeros; a nonzero one must be caught."""
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "cached leaf-set or checkpoint fields across the outgoing path = 0",
                          "cached leaf-set or checkpoint fields across the outgoing path = 2")
        self.assert_fails_with(root, "says 2 but the tree measures 0")

    def test_17_f2_rejects_a_flipped_guard_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "checkpoint helpers that compare the epoch, not only the leaves = 2",
                          "checkpoint helpers that compare the epoch, not only the leaves = 1")
        self.assert_fails_with(root, "says 1 but the tree measures 2")

    # --- F3 ---

    def test_18_f3_refuses_an_unticked_box(self) -> None:
        """This gate closes a box, so the failure mode is the opposite: an untick is a finding."""
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "closing condition holds but P04-019 is not ticked")

    def test_19_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [~] **P04-019")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_20_f3_requires_the_page_to_say_closed_by_measurement(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "closed by measurement (the acceptance holds",
                          "pending (the acceptance holds")
        self.assert_fails_with(root, "does not say 'closed by measurement'")

    def test_21_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-019" in line)
        self.assertTrue(lines[idx + 1].startswith("  * **MEASURED "))
        del lines[idx + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-019")

    def test_22_f3_requires_the_note_to_name_the_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP,
                          "Evidence page `docs/security/mls-cached-leaf-set-invalidation.md`, gate",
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

    def test_24_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 21 | 46 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_25_f3_rejects_a_moved_guard(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_SENDER,
                          "            if (candidate.epoch != conversation.checkpoint.epoch) {",
                          "            if (false) {")
        self.assert_fails_with(root, "a P04-019 holding guard moved")

    # --- F5: the absences must stay absences, in both directions ---

    def test_26_f5_fires_when_a_cache_field_appears(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_SENDER, "private val ready =",
                          "private val leafSetCache = mutableMapOf<String, Any>()\n    private val ready =")
        self.assert_fails_with(root, "a cached leaf-set field now exists")

    def test_27_f5_fires_when_an_invalidation_verb_appears(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_COORD, "    suspend fun validateCommittedLeafSet(",
                          "    fun invalidateLeafSetForTest() = Unit\n\n    suspend fun validateCommittedLeafSet(")
        self.assert_fails_with(root, "an invalidation verb now exists")

    def test_28_f5_fires_when_the_epoch_comparison_disappears(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_SENDER,
                          "if (candidate.epoch != conversation.checkpoint.epoch) {",
                          "if (candidate.epoch < 0) {")
        self.assert_fails_with(root, "no longer compares the candidate epoch")

    def test_29_f3_and_f5_both_fire_on_the_same_cache(self) -> None:
        """A cache is both a stale page and a real regression; one mutation, two findings."""
        root = self.stage_tree()
        self.replace_once(root, gate.KT_LEAF, "internal class MlsNativeCommittedLeafSet(",
                          "internal class cachedCheckpoint(\n    internal class MlsNativeCommittedLeafSet(")
        findings = gate.findings(root)
        self.assertTrue(any("F3:" in f and "cache" in f for f in findings), findings)
        self.assertTrue(any("F5:" in f and "cached leaf-set field" in f for f in findings), findings)

    # --- F4 ---

    def test_30_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:35-39`",
                          "`MlsCommittedLeafSetX.kt:35-39`")
        self.assert_fails_with(root, "cites unknown file")

    def test_31_f4_rejects_a_range_past_eof(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:35-39`",
                          "`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:9000-9002`")
        self.assert_fails_with(root, "outside")

    def test_32_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "Then see :404 alone.\n\n## 7. References")
        self.assert_fails_with(root, "orphan bare cite")

    def test_33_f4_rejects_a_source_that_moved_under_its_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.KT_LEAF,
                          "    fun sameMembership(other: MlsCommittedLeafSetCheckpoint): Boolean =\n"
                          "        epoch == other.epoch && leaves == other.leaves",
                          "    fun sameMembership(other: MlsCommittedLeafSetCheckpoint): Boolean =\n"
                          "        leaves == other.leaves")
        self.assert_fails_with(root, "no longer carries")

    # --- F6 ---

    def test_34_f6_rejects_an_open_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "P04-019 is left open.\n\n## 7. References")
        self.assert_fails_with(root, "claims the box is open")

    def test_35_f6_rejects_a_phantom_invalidation(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The leaf-set cache is invalidated on every change.\n\n## 7. References")
        self.assert_fails_with(root, "describes an invalidation the tree performs")

    def test_36_f6_rejects_a_cached_authorization_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "A send is authorized against a cached roster.\n\n## 7. References")
        self.assert_fails_with(root, "claims a cached snapshot authorizes sends")

    def test_37_f6_allows_a_negated_sentence(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "No leaf-set cache is invalidated, because none exists.\n\n## 7. References")
        self.assert_clean(root)

    # --- F7 ---

    def test_38_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        lines = [line for line in lines if not line.startswith(f"| `python3 {gate.GATE}` |")]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "is not registered as an exit-0 entry point")

    def test_39_f7_requires_the_row_to_name_box_and_page(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        lines[idx] = lines[idx].replace(f"`{gate.DOC}`", "`docs/security/other.md`")
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "must name both")

    def test_40_f7_requires_the_layer_section(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Layer status.**", "Layers.")
        self.assert_fails_with(root, "missing `**Layer status.**`")

    def test_41_f7_requires_every_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "- `cargo`: not run — no Rust toolchain; this box turns entirely on Kotlin, so that is not a gap here.\n",
                          "")
        self.assert_fails_with(root, "no verdict for `cargo`")


if __name__ == "__main__":
    unittest.main()
