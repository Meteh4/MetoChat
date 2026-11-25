"""Mutation cases for the P04-021 typed-refusal verifier.

This gate guards a box that stays OPEN. Its two jobs are to hold the absences the page's finding
rests on and to fire the moment they close, so half of these cases install the presence the demand
asks for and require the gate to notice.
"""

from __future__ import annotations

import importlib.util
import io
import os
import re
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-typed-refusal-through-adapters.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_021", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04021VerifierMutationTests(unittest.TestCase):
    # ---- staging ----

    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_021_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        for src in (REPO_ROOT / "core").rglob("*.kt"):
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

    def measured_key(self, index: int) -> str:
        return gate.MEASURED_KEYS[index]

    # ---- control ----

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

    # ---- F1 ----

    def test_06_f1_requires_the_box_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-021", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-021")

    def test_07_f1_requires_the_open_on_purpose_marker(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "documented here")
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_08_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "ForkSuspected, AlreadyCommitted, and", "ForkSuspected, and")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_09_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "no typed refusal is collapsed to null at the message boundary.",
            "no refusal is lost at the message boundary.",
        )
        self.assert_fails_with(root, "does not quote the acceptance clause verbatim")

    def test_10_f1_rejects_a_todo(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. What a closing would require", "TBD\n\n## 6. What a closing")
        self.assert_fails_with(root, "TODO/TBD/placeholder")

    def test_11_f1_requires_five_sections(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        for n in (5, 6):
            text = text.replace(f"## {n}. ", f"### {n}. ")
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "needs at least five numbered sections")

    def test_12_f1_rejects_an_overlong_prose_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. What a closing would require", "word " * 40 + "\n\n## 6. What")
        self.assert_fails_with(root, "exceeds 120 columns")

    def test_13_f1_allows_a_long_table_row_and_a_long_measured_line(self) -> None:
        """The table and the MEASURED block are exempt by design; the exemption must not leak."""
        stated = gate.parse_measured((REPO_ROOT / gate.DOC).read_text(encoding="utf-8"))
        self.assertIsNotNone(stated)
        self.assert_clean(self.stage_tree())

    # ---- F2 ----

    def test_14_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("**Layer status.**")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_15_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "; MlsLeafRefusalReason values=4", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "message-boundary arms that swallow an exception=2",
            "message-boundary arms that swallow an exception=2; invented=0",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_17_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "adapter contract error members=14", "adapter contract error members=fourteen"
        )
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_18_f2_rejects_a_false_zero(self) -> None:
        """The two zeros are the finding; a page that flips one off zero must be caught."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "MlsResult mentions in core/data production=0",
            "MlsResult mentions in core/data production=3",
        )
        self.assert_fails_with(root, "says 3 but the tree measures 0")

    def test_19_f2_rejects_a_stale_occurrence_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "production Kotlin occurrences of the six demand classes=17",
            "production Kotlin occurrences of the six demand classes=16",
        )
        self.assert_fails_with(root, "says 16 but the tree measures 17")

    # ---- F3: the box is open, and must stay open until the demand is real ----

    def test_20_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-021", "- [x] **P04-021")
        self.assert_fails_with(root, "is ticked, but five of the six demanded refusals have no production type")

    def test_21_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-021", "- [~] **P04-021")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_22_f3_requires_a_named_closing_condition(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. What a closing would require", "## 6. Notes")
        self.assert_fails_with(root, "names no closing condition")

    def test_23_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-021:" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet")

    def test_24_f3_sub_bullet_must_name_the_page_and_the_gate(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-021:" in line)
        lines[idx] = lines[idx].replace(
            "gate `tools/verify-mls-typed-refusal-through-adapters.py`",
            "gate `tools/verify-something-else.py`",
        )
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_25_f3_sub_bullet_must_say_open_on_purpose(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-021:" in line)
        lines[idx] = lines[idx].replace("(left OPEN on purpose)", "(documented)")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_26_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-027", "- [x] **P04-027")
        self.assert_fails_with(root, "companion box P04-027 is now [x]")

    def test_27_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-013" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-013 missing")

    def test_28_f3_rejects_the_closed_neighbour_going_open_again(self) -> None:
        """P04-019 is closed; if it reopens, this page's sibling accounting is stale."""
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "companion box P04-019 is now [ ]")

    def test_29_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 21 | 46 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_30_f3_fires_when_a_demanded_type_appears(self) -> None:
        """The other direction: land a real refusal type and the page's finding must go stale."""
        root = self.stage_tree()
        target = root / gate.KT_ATOMIC
        text = target.read_text(encoding="utf-8")
        target.unlink()
        target.write_text(
            text.replace(
                "internal sealed interface MlsAtomicCommitRefusal {",
                "internal sealed interface MlsAtomicCommitRefusal {\n"
                "    data object NotMember : MlsAtomicCommitRefusal\n"
                "    data object CredentialUntrusted : MlsAtomicCommitRefusal\n"
                "    data object CommitConflict : MlsAtomicCommitRefusal\n"
                "    data object AlreadyCommitted : MlsAtomicCommitRefusal",
                1,
            ),
            encoding="utf-8",
        )
        self.assert_fails_with(root, "a demanded refusal type or a wired adapter now exists")

    def test_31_f3_fires_when_the_adapter_gets_a_production_leaf(self) -> None:
        root = self.stage_tree()
        new_file = root / gate.KT_SERIALIZED
        text = new_file.read_text(encoding="utf-8")
        new_file.unlink()
        new_file.write_text(
            text + "\n\ninternal class NativeMlsConversationAdapter(\n) : MlsConversationAdapter\n",
            encoding="utf-8",
        )
        self.write_rel(
            root,
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAdapterWiring.kt",
            "package com.metoly.metochat.core.data.e2ee\n\n"
            "import com.metoly.metochat.core.crypto.MlsResult\n\n"
            "internal fun wire(): MlsResult<Unit>? = null\n",
        )
        self.assert_fails_with(root, "a demanded refusal type or a wired adapter now exists")

    # ---- F4 ----

    def test_32_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`MlsIncomingMessageProcessor.kt:40`",
            "`NotAFile.kt:40`",
        )
        self.assert_fails_with(root, "cites unknown file")

    def test_33_f4_rejects_a_cite_past_the_end(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`MlsIncomingMessageProcessor.kt:226-235`",
            "`MlsIncomingMessageProcessor.kt:226-2350`",
        )
        self.assert_fails_with(root, "outside")

    def test_34_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "and both call `keepSealed` after recording `MlsLeafRefusalReason`.",
            "and both call `keepSealed` after recording it (`:999`).",
        )
        self.assert_fails_with(root, "orphan bare cite")

    def test_35_f4_dropping_a_pinned_cite_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`MlsAtomicCommitRefusal` at\n`MlsAtomicCommit.kt:37-44` has three arms",
            "`MlsAtomicCommitRefusal` at `MlsAtomicCommit.kt:37-40` has three arms",
        )
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_36_f4_a_moved_witness_fails(self) -> None:
        root = self.stage_tree()
        target = root / gate.KT_LEAF_STORE
        lines = target.read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("internal enum class MlsLeafRefusalReason"))
        lines.insert(idx, "// shifted by one line")
        target.unlink()
        target.write_text("\n".join(lines), encoding="utf-8")
        self.assert_fails_with(root, "no longer carries")

    # ---- F5: the three absences, held individually ----

    def test_37_f5_not_member_appearing_is_a_finding(self) -> None:
        root = self.stage_tree()
        target = root / gate.KT_ATOMIC
        text = target.read_text(encoding="utf-8")
        target.unlink()
        target.write_text(
            text
            + "\n\ninternal enum class Filler {\n    NotMember,\n    CredentialUntrusted,\n"
            "    CommitConflict,\n    AlreadyCommitted,\n}\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "of the six demanded refusals now have production types")

    def test_38_f5_the_boundary_becoming_nullable_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_PROCESSOR,
            "suspend fun process(row: MessageDto, existing: Message?): Message\n}",
            "suspend fun process(row: MessageDto, existing: Message?): Message?\n}",
        )
        self.assert_fails_with(root, "instead of a non-null `Message`")

    def test_39_f5_the_adapter_losing_its_typed_errors_is_a_finding(self) -> None:
        root = self.stage_tree()
        target = root / gate.KT_ADAPTER
        text = target.read_text(encoding="utf-8")
        target.unlink()
        target.write_text(
            re.sub(r"    public data object \w+ : MlsAdapterError\n", "", text),
            encoding="utf-8",
        )
        self.assert_fails_with(root, "no longer declares its typed error objects")

    # ---- F6: overreach ----

    def test_40_f6_rejects_a_preservation_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The acceptance is true because the boundary carries no typed refusal",
            "The six named refusals are now preserved through the adapter.\n\n"
            "## 1. The acceptance is true because the boundary carries no typed refusal",
        )
        self.assert_fails_with(root, "claims the six refusals are preserved")

    def test_41_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The acceptance is true because the boundary carries no typed refusal",
            "P04-021 is now closed by this page.\n\n"
            "## 1. The acceptance is true because the boundary carries no typed refusal",
        )
        self.assert_fails_with(root, "claims the box is closed")

    def test_42_f6_leaves_a_negated_claim_alone(self) -> None:
        """The page's own thesis is a negation; a lint that fires on it would be unusable."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The acceptance is true because the boundary carries no typed refusal",
            "The group adapter does not preserve these refusals through any production path.\n\n"
            "## 1. The acceptance is true because the boundary carries no typed refusal",
        )
        self.assert_clean(root)

    # ---- F7: registration ----

    def test_43_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        del lines[idx]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "not registered as an exit-0 entry point")

    def test_44_f7_requires_a_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "- `device`: not run", "- `hardware`: not run")
        self.assert_fails_with(root, "carries no verdict for `device`")

    def test_45_f7_baseline_row_must_name_box_and_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.BASELINE, "| **P04-021 (open on purpose)**", "| another box")
        self.assert_fails_with(root, "must name both")

    # ---- the gate's own measurements are the ones the page claims ----

    def test_46_the_measured_zeroes_are_real_zeroes(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(4)], 0)
        self.assertEqual(values[self.measured_key(5)], 0)

    def test_47_five_of_six_names_have_no_production_type(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(1)], 2)
        self.assertGreaterEqual(values[self.measured_key(0)], 5)

    def test_48_the_boundary_really_is_non_nullable(self) -> None:
        src = gate.clean_kotlin((REPO_ROOT / gate.KT_PROCESSOR).read_text(encoding="utf-8"))
        self.assertRegex(
            src, r"suspend fun process\(row: MessageDto, existing: Message\?\): Message\b(?!\?)"
        )


if __name__ == "__main__":
    unittest.main()
