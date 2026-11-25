"""Mutation cases for the P04-023 bounded epoch-refresh verifier.

This box is the series' first case where the *acceptance* is already true and the *demand* is not:
a bounded retry exists and the per-send revalidation exists, but the retry is triggered by a missing
attachment and no epoch is ever refreshed. The cases therefore guard the gap between the two halves —
including several that install the missing mechanism and require the gate to notice.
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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-bounded-epoch-refresh-retry.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_023", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04023VerifierMutationTests(unittest.TestCase):
    # ---- staging ----

    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_023_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        for area in ("core", "feature"):
            for src in (REPO_ROOT / area).rglob("*.kt"):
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

    def replace_source(self, root: Path, rel: str, transform) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        path.unlink()
        path.write_text(transform(text), encoding="utf-8")

    def note_line_index(self, root: Path) -> int:
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        return next(
            i
            for i, line in enumerate(lines)
            if line.startswith("  * **MEASURED") and "P04-023:" in line
        )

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
        self.replace_once(root, gate.DOC, "**Box:** P04-023", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-023")

    def test_07_f1_requires_the_open_on_purpose_marker(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "documented here")
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_08_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "Implement bounded epoch refresh and commit retry only before a message has been durably\nserialized.",
            "Implement bounded commit retry before serialization.",
        )
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_09_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "refresh has a retry limit and revalidates membership/credentials.",
            "refresh is bounded.",
        )
        self.assert_fails_with(root, "does not quote the acceptance clause verbatim")

    def test_10_f1_rejects_a_todo(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 5. Why the box stays open", "TBD\n\n## 5. Why the box stays")
        self.assert_fails_with(root, "TODO/TBD/placeholder")

    def test_11_f1_requires_five_sections(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        for n in (4, 5):
            text = text.replace(f"## {n}. ", f"### {n}. ")
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "needs at least five numbered sections")

    def test_12_f1_rejects_an_overlong_prose_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 5. Why the box stays open", "word " * 40 + "\n\n## 5. Why the box")
        self.assert_fails_with(root, "exceeds 120 columns")

    # ---- F2 ----

    def test_13_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("**Layer status.**")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_14_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "; durable writes that precede the retry loop=1", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "remote retryability classifications in the rejection table=38",
            "remote retryability classifications in the rejection table=38; invented=0",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "bounded commit-retry constants=1", "bounded commit-retry constants=one")
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_17_f2_rejects_a_false_zero(self) -> None:
        """The whole finding is the zero refresh functions; a page that softens it must be caught."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "epoch refresh functions in production Kotlin=0",
            "epoch refresh functions in production Kotlin=1",
        )
        self.assert_fails_with(root, "says 1 but the tree measures 0")

    def test_18_f2_rejects_a_stale_trigger_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "trigger predicates that keep the retry loop going=1",
            "trigger predicates that keep the retry loop going=2",
        )
        self.assert_fails_with(root, "says 2 but the tree measures 1")

    # ---- F3: the epoch half is absent, and the box must stay open until it lands ----

    def test_19_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-023", "- [x] **P04-023")
        self.assert_fails_with(root, "is ticked, but the tree has no epoch-refresh function")

    def test_20_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-023", "- [~] **P04-023")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_21_f3_requires_a_named_closing_condition(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        for n in (1, 2, 3):
            text = text.replace(f"\n{n}. ", f"\n   - bullet {n}: ", 1)
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "names no closing condition")

    def test_22_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        del lines[self.note_line_index(root)]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet")

    def test_23_f3_sub_bullet_must_name_the_box(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace("— P04-023:", "—")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_24_f3_sub_bullet_must_name_the_page_and_the_gate(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace(
            "gate `tools/verify-mls-bounded-epoch-refresh-retry.py`",
            "gate `tools/verify-something-else.py`",
        )
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_25_f3_sub_bullet_must_say_open_on_purpose(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace("(left OPEN on purpose)", "(documented)")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_26_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-024", "- [x] **P04-024")
        self.assert_fails_with(root, "companion box P04-024 is now [x]")

    def test_27_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-025" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-025 missing")

    def test_28_f3_rejects_the_closed_neighbour_going_open_again(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "companion box P04-019 is no longer closed")

    def test_29_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 21 | 46 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_30_f3_fires_when_an_epoch_refresh_function_lands(self) -> None:
        """The other direction: land the demand and the page's central zero must go stale."""
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_SENDER,
            lambda text: text
            + "\n\ninternal fun refreshEpoch(groupId: ByteArray): Boolean = groupId.isNotEmpty()\n",
        )
        self.assert_fails_with(root, "an epoch-refresh function or an epoch-driven retry now exists")

    def test_31_f3_fires_when_a_retry_loop_covers_a_stale_epoch(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text + (
                "\n\nprivate inline fun retryEpoch(block: () -> Unit) {\n"
                "    repeat(2) {\n"
                "        block()\n"
                "        logSlug(\"stale_epoch\")\n"
                "    }\n"
                "}\n"
                "private fun logSlug(value: String) {\n"
                "    check(value == \"stale_epoch\" || value == MlsFailureCode.StaleEpoch.value)\n"
                "}\n"
            ),
        )
        self.assert_fails_with(root, "an epoch-refresh function or an epoch-driven retry now exists")

    # ---- F4 ----

    def test_32_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`OfflineFirstMessageRepository.kt:1600`", "`NotAFile.kt:1582`")
        self.assert_fails_with(root, "cites unknown file")

    def test_33_f4_rejects_a_cite_past_the_end(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`OfflineFirstMessageRepository.kt:1600`",
            "`OfflineFirstMessageRepository.kt:16000`",
        )
        self.assert_fails_with(root, "outside")

    def test_34_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "- membership — `MlsOutgoingMessageSender.kt:539` calls `lifecycle.validateCommittedLeafSet(...)`",
            "- membership — see `:999` for the other one",
        )
        self.assert_fails_with(root, "orphan bare cite")

    def test_35_f4_dropping_a_pinned_cite_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "The constant is `MAX_COMMIT_ATTEMPTS = 2` at `OfflineFirstMessageRepository.kt:2481`.",
            "The constant is `MAX_COMMIT_ATTEMPTS = 2`.",
        )
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_36_f4_a_moved_witness_fails(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.KT_REPO).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if "repeat(MAX_COMMIT_ATTEMPTS)" in line)
        lines.insert(idx, "// shifted by one line")
        self.write_rel(root, gate.KT_REPO, "\n".join(lines))
        self.assert_fails_with(root, "no longer carries")

    # ---- F5: the absences held individually ----

    def test_37_f5_an_epoch_refresh_verb_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_SENDER,
            lambda text: text + "\n\ninternal fun catchUpEpoch(): Long = 0L\n",
        )
        self.assert_fails_with(root, "an epoch-refresh function now exists")

    def test_38_f5_the_retry_keying_off_something_else_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text.replace("!error.isAttachmentMissing()", "!error.isRetryWorthwhile()", 1),
        )
        self.assert_fails_with(root, "no longer keys on a missing attachment")

    def test_39_f5_a_removed_bound_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text.replace("private const val MAX_COMMIT_ATTEMPTS = 2", "private const val UNBOUNDED = 0", 1),
        )
        self.assert_fails_with(root, "MAX_COMMIT_ATTEMPTS is gone")

    # ---- F6: overreach ----

    def test_40_f6_rejects_an_implemented_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. There is no epoch refresh anywhere in the tree",
            "The bounded epoch refresh is now implemented.\n\n"
            "## 1. There is no epoch refresh anywhere in the tree",
        )
        self.assert_fails_with(root, "claims an epoch refresh exists")

    def test_41_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. There is no epoch refresh anywhere in the tree",
            "P04-023 is now closed by this page.\n\n"
            "## 1. There is no epoch refresh anywhere in the tree",
        )
        self.assert_fails_with(root, "claims the box is closed")

    def test_42_f6_rejects_a_retried_stale_epoch_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. There is no epoch refresh anywhere in the tree",
            "A stale-epoch refusal is retried in the send path.\n\n"
            "## 1. There is no epoch refresh anywhere in the tree",
        )
        self.assert_fails_with(root, "claims a stale-epoch refusal is retried")

    def test_43_f6_leaves_a_negated_claim_alone(self) -> None:
        """The page's thesis is a negation; a lint that fires on it would be unusable."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. There is no epoch refresh anywhere in the tree",
            "The tree does not implement a bounded epoch refresh.\n\n"
            "## 1. There is no epoch refresh anywhere in the tree",
        )
        self.assert_clean(root)

    # ---- F7: registration ----

    def test_44_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        del lines[idx]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "not registered as an exit-0 entry point")

    def test_45_f7_requires_a_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "- `device`: not run", "- `hardware`: not run")
        self.assert_fails_with(root, "carries no verdict for `device`")

    def test_46_f7_baseline_row_must_name_box_and_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.BASELINE, "| **P04-023 (open on purpose)**", "| another box")
        self.assert_fails_with(root, "must name both")

    # ---- the measurements really are what the page claims ----

    def test_47_no_epoch_refresh_verb_exists_in_production(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(0)], 0)

    def test_48_the_retry_is_attachment_driven_and_bounded(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(1)], 1)
        self.assertEqual(values[self.measured_key(2)], 1)
        self.assertEqual(values[self.measured_key(6)], 0)

    def test_49_the_acceptance_half_really_does_hold(self) -> None:
        """The page's distinction rests on these being non-zero: the acceptance is already satisfied."""
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(4)], 1)
        self.assertEqual(values[self.measured_key(5)], 1)


if __name__ == "__main__":
    unittest.main()
