"""Mutation cases for the P04-022 refusal-class mapping verifier.

This gate guards a box that stays OPEN. Its argument is a fold: six diagnostic codes collapse into
one fieldless `Refused`, which the repository renders as the irreversible `EncryptionFailed`. Half of
these cases therefore install the mapping the demand asks for and require the gate to notice that the
page has gone stale.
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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-refusal-class-ui-mapping.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_022", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04022VerifierMutationTests(unittest.TestCase):
    # ---- staging ----

    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_022_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        # The producer count spans core/ and feature/: the UI translation layer is the box's subject.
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
        self.replace_once(root, gate.DOC, "**Box:** P04-022", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-022")

    def test_07_f1_requires_the_open_on_purpose_marker(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "documented here")
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_08_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "Map refusal classes to distinct domain/UI outcomes.",
                          "Map refusal classes to outcomes.")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_09_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "a temporary epoch race is not shown as an irreversible encryption defect.",
            "a temporary epoch race is handled differently.",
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

    def test_13_f1_exempts_a_fenced_code_block(self) -> None:
        """The quoted Kotlin arm is intentionally long; the exemption is what keeps the page honest."""
        text = (REPO_ROOT / gate.DOC).read_text(encoding="utf-8")
        fenced = [line for line in text.split("\n") if line.strip().startswith("MlsOutgoingCommitResult.Refused")]
        self.assertTrue(fenced, "the page must quote the mapping arm verbatim")
        self.assert_clean(REPO_ROOT)

    # ---- F2 ----

    def test_14_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("**Layer status.**")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_15_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "; retryability booleans in MlsRemoteRejection entries=38", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "callers of the Refused arm in the message repository=1",
            "callers of the Refused arm in the message repository=1; invented=0",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_17_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "MessageError members=27", "MessageError members=many")
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_18_f2_rejects_a_false_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "MessageError members naming a transient epoch race=0",
            "MessageError members naming a transient epoch race=1",
        )
        self.assert_fails_with(root, "says 1 but the tree measures 0")

    def test_19_f2_rejects_a_stale_producer_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "MessageError.EncryptionFailed production producers=26",
            "MessageError.EncryptionFailed production producers=24",
        )
        self.assert_fails_with(root, "MessageError.EncryptionFailed production producers` says 24")

    def test_20_f2_rejects_a_stale_fold_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "MlsOutgoingCommitResult.Refused return sites=13",
            "MlsOutgoingCommitResult.Refused return sites=12",
        )
        self.assert_fails_with(root, "says 12 but the tree measures 13")

    # ---- F3: the fold stands, and must stand until the mapping lands ----

    def test_21_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-022", "- [x] **P04-022")
        self.assert_fails_with(root, "is ticked, but `Refused` is still a fieldless object")

    def test_22_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-022", "- [~] **P04-022")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_23_f3_requires_a_named_closing_condition(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. What a closing would require", "## 6. Notes")
        self.assert_fails_with(root, "names no closing condition")

    def test_24_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-022:" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet")

    def test_25_f3_sub_bullet_must_name_the_page_and_the_gate(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-022:" in line)
        lines[idx] = lines[idx].replace(
            "gate `tools/verify-mls-refusal-class-ui-mapping.py`",
            "gate `tools/verify-something-else.py`",
        )
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_26_f3_sub_bullet_must_say_open_on_purpose(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("  * **MEASURED") and "P04-022:" in line)
        lines[idx] = lines[idx].replace("(left OPEN on purpose)", "(documented)")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_27_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-027", "- [x] **P04-027")
        self.assert_fails_with(root, "companion box P04-027 is now [x]")

    def test_28_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-013" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-013 missing")

    def test_29_f3_rejects_the_closed_neighbour_going_open_again(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "companion box P04-019 is no longer closed")

    def test_30_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 17 | 50 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_31_f3_fires_when_refused_gains_a_reason(self) -> None:
        """The other direction: land the mapping and the page's one-word finding must go stale."""
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_SENDER,
            lambda text: text.replace(
                "    data object Refused : MlsOutgoingCommitResult",
                "    data class Refused(val code: MlsFailureCode) : MlsOutgoingCommitResult",
                1,
            ),
        )
        self.assert_fails_with(root, "now carries a reason")

    def test_32_f3_fires_when_a_transient_seat_appears(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_ERROR,
            lambda text: text.replace(
                "    /** E2EE: the content could not be encrypted, so nothing was sent (never send plaintext). */",
                "    /** MLS: the group moved under this attempt; a retry re-resolves and succeeds. */\n"
                "    @Serializable\n"
                "    public data object EpochChanged : MessageError\n\n"
                "    /** E2EE: the content could not be encrypted, so nothing was sent (never send plaintext). */",
                1,
            ),
        )
        self.assert_fails_with(root, "has a transient seat")

    # ---- F4 ----

    def test_33_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "MlsOutgoingMessageSender.kt:221`", "NotAFile.kt:221`")
        self.assert_fails_with(root, "cites unknown file")

    def test_34_f4_rejects_a_cite_past_the_end(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`MlsOutgoingMessageSender.kt:475-482`",
            "`MlsOutgoingMessageSender.kt:475-48200`",
        )
        self.assert_fails_with(root, "outside")

    def test_35_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "- `EncryptionFailed` reads permanent.",
            "- `EncryptionFailed` reads permanent (`:999`).",
        )
        self.assert_fails_with(root, "orphan bare cite")

    def test_36_f4_dropping_a_pinned_cite_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`data object Refused` at\n`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:221`",
            "`data object Refused` in the sender",
        )
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_37_f4_a_moved_witness_fails(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.KT_REPO).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if "MlsOutgoingCommitResult.Refused ->" in line)
        lines.insert(idx, "// shifted by one line")
        # The pin covers 1986-1989, so the arm must move out from under it for the mutation to matter.
        self.write_rel(root, gate.KT_REPO, "\n".join(lines))
        self.assert_fails_with(root, "no longer carries")

    # ---- F5: the three absences, held individually ----

    def test_38_f5_refused_carrying_a_field_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_SENDER,
            lambda text: text.replace(
                "    data object Refused : MlsOutgoingCommitResult",
                "    data class Refused(val reason: String) : MlsOutgoingCommitResult",
                1,
            ),
        )
        self.assert_fails_with(root, "now carries a field")

    def test_39_f5_the_repository_mapping_changing_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text.replace(
                "MlsOutgoingCommitResult.Refused -> {\n"
                "                            fail(store, clientId, MessageError.EncryptionFailed)",
                "MlsOutgoingCommitResult.Refused -> {\n"
                "                            fail(store, clientId, MessageError.GroupUnresolved)",
                1,
            ),
        )
        # The other five Refused-fold sites keep EncryptionFailed, but this specific arm must be checked.
        findings = gate.findings(root)
        self.assertTrue(
            any("no longer maps the bare `Refused`" in f or "no longer maps" in f for f in findings),
            f"expected the repository-mapping absence to be reported; got {findings}",
        )

    def test_40_f5_a_removed_encryption_failed_member_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_ERROR,
            lambda text: text.replace("public data object EncryptionFailed : MessageError", "", 1),
        )
        self.assert_fails_with(root, "no longer exists")

    # ---- F6: overreach ----

    def test_41_f6_rejects_a_mapped_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The information exists and is thrown away one line later",
            "Every distinct refusal class is now mapped to its own outcome.\n\n"
            "## 1. The information exists and is thrown away one line later",
        )
        self.assert_fails_with(root, "claims the refusal classes are mapped")

    def test_42_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The information exists and is thrown away one line later",
            "P04-022 is now closed by this page.\n\n"
            "## 1. The information exists and is thrown away one line later",
        )
        self.assert_fails_with(root, "claims the box is closed")

    def test_43_f6_rejects_a_retryable_epoch_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The information exists and is thrown away one line later",
            "A temporary epoch race is shown as a distinct retryable outcome.\n\n"
            "## 1. The information exists and is thrown away one line later",
        )
        self.assert_fails_with(root, "claims the epoch race has its own outcome")

    def test_44_f6_leaves_a_negated_claim_alone(self) -> None:
        """The page's thesis is a negation; a lint that fires on it would be unusable."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. The information exists and is thrown away one line later",
            "The tree does not map the refusal classes to distinct outcomes.\n\n"
            "## 1. The information exists and is thrown away one line later",
        )
        self.assert_clean(root)

    # ---- F7: registration ----

    def test_45_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        del lines[idx]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "not registered as an exit-0 entry point")

    def test_46_f7_requires_a_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "- `device`: not run", "- `hardware`: not run")
        self.assert_fails_with(root, "carries no verdict for `device`")

    def test_47_f7_baseline_row_must_name_box_and_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.BASELINE, "| **P04-022 (open on purpose)**", "| another box")
        self.assert_fails_with(root, "must name both")

    # ---- the measurements really are what the page claims ----

    def test_48_the_transient_seat_is_absent(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values[self.measured_key(4)], 0)
        self.assertEqual(values[self.measured_key(7)], 1)

    def test_49_the_fold_is_one_fieldless_object(self) -> None:
        src = gate.clean_kotlin((REPO_ROOT / gate.KT_SENDER).read_text(encoding="utf-8"))
        self.assertIn("data object Refused : MlsOutgoingCommitResult", src)
        self.assertNotRegex(src, r"data\s+class\s+Refused\s*\(")


if __name__ == "__main__":
    unittest.main()
