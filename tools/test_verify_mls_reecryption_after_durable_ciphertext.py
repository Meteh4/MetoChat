"""Mutation cases for the P04-024 re-encryption verifier.

The box is unusual: the guard it asks for is not missing. The durable MLS envelope cannot be
re-encrypted because it is never cleared and never re-derived — so most of these cases mutate the
*structural* facts that make that true, not a check. The cases that matter most are the ones that
install a way to clear the envelope (F5) and the ones that try to close the box by deleting the
edit path (which would remove the finding rather than fix it).
"""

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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-reecryption-after-durable-ciphertext.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_024", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04024VerifierMutationTests(unittest.TestCase):
    # ---- staging ----

    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_024_test_"))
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
            if line.startswith("  * **MEASURED") and "P04-024:" in line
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
        self.replace_once(root, gate.DOC, "**Box:** P04-024", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-024")

    def test_07_f1_requires_the_open_on_purpose_marker(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "documented here")
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_08_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "Prevent re-encryption under a new epoch after the exact ciphertext enters the durable outbox.",
            "Prevent re-encryption after the ciphertext is durable.",
        )
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_09_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "Unknown delivery uses confirmation/retry of the same bytes.",
            "Unknown delivery retries.",
        )
        self.assert_fails_with(root, "does not quote the acceptance clause verbatim")

    def test_10_f1_rejects_a_todo(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 5. Why the box stays open", "TBD\n\n## 5. Why the box")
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
        start, end = text.index("MEASURED:"), text.index("## Layer status") if False else len(text)
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_14_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "; local retry entry points=1", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "local retry entry points=1", "local retry entry points=1; invented=0")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "sites that write a durable MLS envelope=3", "sites that write a durable MLS envelope=three")
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_17_f2_rejects_a_false_zero(self) -> None:
        """The acceptance rests on this zero; a page that softens it must be caught."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "sites that clear a durable MLS envelope=0",
            "sites that clear a durable MLS envelope=1",
        )
        self.assert_fails_with(root, "says 1 but the tree measures 0")

    def test_18_f2_rejects_a_stale_reseal_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "epoch-dependent re-seal sites=1", "epoch-dependent re-seal sites=2")
        self.assert_fails_with(root, "says 2 but the tree measures 1")

    def test_19_f2_rejects_a_stale_confirm_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "confirm-before-submit sites=9", "confirm-before-submit sites=8")
        self.assert_fails_with(root, "says 8 but the tree measures 9")

    # ---- F3: the box stays open ----

    def test_20_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-024", "- [x] **P04-024")
        self.assert_fails_with(root, "is ticked, but the tree re-seals an edited message")

    def test_21_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-024", "- [~] **P04-024")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_22_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        del lines[self.note_line_index(root)]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "has no MEASURED sub-bullet for P04-024")

    def test_23_f3_sub_bullet_must_name_the_box(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace("— P04-024:", "—")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        # Without the box id the note is not attributable to this box at all.
        self.assert_fails_with(root, "has no MEASURED sub-bullet for P04-024")

    def test_24_f3_sub_bullet_must_name_the_page_and_the_gate(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace(
            "gate `tools/verify-mls-reecryption-after-durable-ciphertext.py`",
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
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-025", "- [x] **P04-025")
        self.assert_fails_with(root, "companion box P04-025 is now [x]")

    def test_27_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-023" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-023 missing")

    def test_28_f3_rejects_the_closed_neighbour_reopening(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "companion box P04-019 is no longer closed")

    def test_29_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 21 | 46 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_30_f3_rewriting_the_heading_is_not_a_closing_condition(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        head, sep, tail = text.partition("## 5. Why the box stays open")
        for n in (1, 2):
            tail = tail.replace(f"\n{n}. ", f"\n   - step {n}: ", 1)
        self.write_rel(root, gate.DOC, head + sep + tail)
        self.assert_fails_with(root, "closing condition is not an enumerated list")

    def test_31_f3_names_no_closing_condition(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 5. Why the box stays open, and what would close it", "## 5. Notes")
        self.assert_fails_with(root, "names no closing condition")

    # ---- F4 ----

    def test_32_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`MlsAtomicCommit.kt:375`", "`NotAFile.kt:373`")
        self.assert_fails_with(root, "cites unknown file")

    def test_33_f4_rejects_a_cite_past_the_end(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`MlsAtomicCommit.kt:375`", "`MlsAtomicCommit.kt:37300`")
        self.assert_fails_with(root, "outside")

    def test_34_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "Room transaction as the native group state (`MlsAtomicCommit.kt:375`)",
            "Room transaction as the native group state, see `:373`",
        )
        self.assert_fails_with(root, "orphan bare cite")

    def test_35_f4_dropping_a_pinned_cite_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "(`OfflineFirstMessageRepository.kt:1983`)",
            "(the retry flag)",
        )
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_36_f4_a_removed_witness_fails(self) -> None:
        """A pin proves a line exists where the page says it does; deleting it must be caught."""
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_ATOMIC,
            lambda text: text.replace("mlsEnvelope = MlsOutboxEnvelope(", "mlsEnvelope = build(", 1),
        )
        self.assert_fails_with(root, "no longer carries")

    # ---- F5: the structural facts that make the acceptance true ----

    def test_37_f5_clearing_the_envelope_is_a_finding(self) -> None:
        """The acceptance is structural: allow an envelope to be dropped and it evaporates."""
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text.replace(
                "store.updateDelivery(clientId) { delivery ->",
                "store.updateDelivery(clientId) { delivery ->\n                if (false) return@updateDelivery delivery.copy(mlsEnvelope = null)",
                1,
            ),
        )
        self.assert_fails_with(root, "a durable MLS envelope can now be cleared")

    def test_38_f5_losing_the_edit_reseal_removes_the_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text.replace("val sealed = session.seal(groupId", "val sealed = session.sealElsewhere(groupId", 1),
        )
        findings = gate.findings(root)
        self.assertTrue(
            any("edit path no longer re-seals" in f or "no longer carries" in f or "but the tree measures" in f for f in findings),
            findings,
        )

    def test_39_f5_dropping_an_atomic_guard_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_ATOMIC,
            lambda text: text.replace("existing != null && !existing.matches(", "existing == null && !existing.matches(", 1),
        )
        findings = gate.findings(root)
        self.assertTrue(
            any("atomic commit no longer refuses" in f or "but the tree measures" in f for f in findings),
            findings,
        )

    def test_40_f5_an_extra_envelope_writer_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REPO,
            lambda text: text + "\n\ninternal fun rewrite(d: Delivery) = d.copy(mlsEnvelope = null)\n",
        )
        self.assert_fails_with(root, "a durable MLS envelope can now be cleared")

    # ---- F6: overreach ----

    def test_41_f6_rejects_a_prevented_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. Why the outbox envelope cannot be replaced",
            "Re-encryption is now prevented.\n\n## 1. Why the outbox envelope cannot be replaced",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_42_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. Why the outbox envelope cannot be replaced",
            "P04-024 is now closed.\n\n## 1. Why the outbox envelope cannot be replaced",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_43_f6_rejects_a_blocked_edit_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. Why the outbox envelope cannot be replaced",
            "The edit path also refuses a stale epoch.\n\n## 1. Why the outbox envelope cannot be replaced",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_44_f6_leaves_a_negated_claim_alone(self) -> None:
        """The page's thesis is a negation; a lint that fires on it would be unusable."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. Why the outbox envelope cannot be replaced",
            "Re-encryption is not prevented on the edit path.\n\n## 1. Why the outbox envelope cannot be replaced",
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
        self.replace_once(root, gate.DOC, "- `cargo`: not run", "- `rust`: not run")
        self.assert_fails_with(root, "carries no verdict for `cargo`")

    def test_47_f7_baseline_row_must_name_box_and_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.BASELINE, "| **P04-024 (open on purpose)**", "| another box")
        self.assert_fails_with(root, "must name both")

    def test_48_f7_requires_the_mutation_suite(self) -> None:
        root = self.stage_tree()
        (root / gate.SUITE).unlink()
        self.assert_fails_with(root, "mutation suite")

    # ---- the measurements really say what the page says ----

    def test_49_the_acceptance_is_structural_and_the_demand_is_not_decided(self) -> None:
        values = gate.measured(REPO_ROOT)
        # No envelope can ever be cleared ...
        self.assertEqual(values["sites that clear a durable MLS envelope"], 0)
        # ... while an edited message is sealed again under the live epoch ...
        self.assertEqual(values["epoch-dependent re-seal sites"], 1)
        # ... and the retry path never prepares new plaintext for a durable row.
        self.assertEqual(values["sites that write a durable MLS envelope"], 3)


if __name__ == "__main__":
    unittest.main()
