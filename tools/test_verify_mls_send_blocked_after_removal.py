"""Mutation cases for the P04-026 send-blocked-after-removal verifier.

The finding is an asymmetry between two SQL functions in one migration, so most cases move one
side of that asymmetry: add a device check to the send RPC (which would make the box closable) or
remove one from the accept RPC (which would make it worse than the page says). The remaining cases
guard the client-side half — the classifier that turns a permanent refusal into an unbounded retry.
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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-send-blocked-after-removal.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_026", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04026VerifierMutationTests(unittest.TestCase):
    # ---- staging ----

    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_026_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)
        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)
        for area in ("core", "feature", "supabase"):
            for src in (REPO_ROOT / area).rglob("*"):
                if src.suffix in (".kt", ".sql"):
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
            if line.startswith("  * **MEASURED") and "P04-026:" in line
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
        self.replace_once(root, gate.DOC, "**Box:** P04-026", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-026")

    def test_07_f1_requires_the_open_on_purpose_marker(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "documented here")
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_08_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "**Demand.** Block sending after NotMember or revoked-device refusal.",
            "**Demand.** Block sending after removal.",
        )
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_09_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "**Acceptance.** repeated retry cannot bypass membership removal.",
            "**Acceptance.** retries are safe.",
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
        self.write_rel(root, gate.DOC, text[: text.index("MEASURED:")])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_14_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "; retryable rejections declared=16", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "retryable rejections declared=16",
            "retryable rejections declared=16; invented=0",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "device-lifecycle checks in the send RPC=0",
            "device-lifecycle checks in the send RPC=none",
        )
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_17_f2_rejects_a_softened_zero(self) -> None:
        """The page's central claim is that this count is zero."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "device-lifecycle checks in the send RPC=0",
            "device-lifecycle checks in the send RPC=1",
        )
        self.assert_fails_with(root, "says 1 but the tree measures 0")

    def test_18_f2_rejects_a_stale_accept_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "device-lifecycle checks in the accept RPC=2",
            "device-lifecycle checks in the accept RPC=3",
        )
        self.assert_fails_with(root, "says 3 but the tree measures 2")

    def test_19_f2_rejects_a_stale_unmapped_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "send-RPC refusals with no client mapping=4",
            "send-RPC refusals with no client mapping=2",
        )
        self.assert_fails_with(root, "says 2 but the tree measures 4")

    # ---- F3: the box stays open ----

    def test_20_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-026", "- [x] **P04-026")
        self.assert_fails_with(root, "is ticked, but the send RPC never checks device lifecycle")

    def test_21_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-026", "- [~] **P04-026")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_22_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        del lines[self.note_line_index(root)]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "has no MEASURED sub-bullet for P04-026")

    def test_23_f3_sub_bullet_must_name_the_page_and_the_gate(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace(
            "gate `tools/verify-mls-send-blocked-after-removal.py`",
            "gate `tools/verify-something-else.py`",
        )
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_24_f3_sub_bullet_must_say_open_on_purpose(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = self.note_line_index(root)
        lines[idx] = lines[idx].replace("(left OPEN on purpose)", "(documented)")
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "left OPEN on purpose")

    def test_25_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-027", "- [x] **P04-027")
        self.assert_fails_with(root, "companion box P04-027 is now [x]")

    def test_26_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-025" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-025 missing")

    def test_27_f3_rejects_the_closed_neighbour_reopening(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [x] **P04-019", "- [ ] **P04-019")
        self.assert_fails_with(root, "companion box P04-019 is no longer closed")

    def test_28_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 17 | 50 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_29_f3_closing_condition_must_be_a_list(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        head, sep, tail = text.partition("## 5. Why the box stays open")
        for n in (1, 2):
            tail = tail.replace(f"\n{n}. ", f"\n   - step {n}: ", 1)
        self.write_rel(root, gate.DOC, head + sep + tail)
        self.assert_fails_with(root, "closing condition is not an enumerated list")

    def test_30_f3_names_no_closing_condition(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 5. Why the box stays open, and what would close it",
            "## 5. Notes",
        )
        self.assert_fails_with(root, "names no closing condition")

    # ---- F4 ----

    def test_31_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`20270118131700_mls_group_commit_sequence.sql:435`",
            "`not_a_file.sql:435`",
        )
        self.assert_fails_with(root, "cites unknown file")

    def test_32_f4_rejects_a_cite_past_the_end(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "`MlsCommittedLeafSet.kt:71`",
            "`MlsCommittedLeafSet.kt:71000`",
        )
        self.assert_fails_with(root, "outside")

    def test_33_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "(`MlsRemoteRejection.kt:197` and `MlsRemoteRejection.kt:200`)",
            "(`MlsRemoteRejection.kt:197` and `:200`)",
        )
        findings = gate.findings(root)
        self.assertTrue(
            any("orphan bare cite" in f or "no longer cites pinned witness" in f for f in findings),
            findings,
        )

    def test_34_f4_dropping_a_pinned_cite_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "(`MlsRemoteRejection.kt:197` and `MlsRemoteRejection.kt:200`)", "")
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_35_f4_a_removed_witness_fails(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.SQL_SEQUENCE,
            lambda text: text.replace(
                "raise exception 'device_not_active' using errcode = 'EE025';",
                "raise exception 'device_not_active' using errcode = 'EE026';",
                1,
            ),
        )
        self.assert_fails_with(root, "no longer carries")

    # ---- F5: the asymmetry, both directions ----

    def test_36_f5_adding_a_device_check_to_the_send_rpc_retires_the_page(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.SQL_SEQUENCE,
            lambda text: text.replace(
                "    if conversation_kind is distinct from 'group' or not encryption_enabled then",
                "    if not exists (select 1 from public.mls_devices d where d.device_id = p_sender_device_id) then\n"
                "        raise exception 'device_not_active' using errcode = 'EE025';\n"
                "    end if;\n"
                "    if conversation_kind is distinct from 'group' or not encryption_enabled then",
                1,
            ),
        )
        self.assert_fails_with(root, "now checks mls_devices")

    def test_37_f5_dropping_the_membership_check_is_a_finding(self) -> None:
        root = self.stage_tree()
        send_start = (root / gate.SQL_SEQUENCE).read_text().index("commit_mls_message")
        self.replace_source(
            root,
            gate.SQL_SEQUENCE,
            lambda text: text.replace(
                "      join public.conversation_participants cp on cp.conversation_id = c.id\n",
                "",
                1,
            ),
        )
        findings = gate.findings(root)
        self.assertTrue(
            any("no longer checks participant membership" in f or "but the tree measures" in f for f in findings),
            findings,
        )

    def test_38_f5_mapping_a_send_refusal_is_a_finding(self) -> None:
        """If the client ever maps these codes the retry-loop half of the finding goes stale."""
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REJECTION,
            lambda text: text.replace(
                '    CommitEpochConflict("commit_mls_message", "EM020", MlsFailureCode.StaleEpoch, true),',
                '    CommitNotMember("commit_mls_message", "EE007", MlsFailureCode.NotAMember, false),\n'
                '    CommitEpochConflict("commit_mls_message", "EM020", MlsFailureCode.StaleEpoch, true),',
                1,
            ),
        )
        findings = gate.findings(root)
        self.assertTrue(
            any("now all mapped on the client" in f or "but the tree measures" in f for f in findings),
            findings,
        )

    def test_39_f5_losing_the_retryable_default_is_a_finding(self) -> None:
        root = self.stage_tree()
        self.replace_source(
            root,
            gate.KT_REJECTION,
            lambda text: text.replace(
                'Unclassified("", "", MlsFailureCode.RemoteRefused, true)',
                'Unclassified("", "", MlsFailureCode.RemoteRefused, false)',
                1,
            ),
        )
        self.assert_fails_with(root, "retryable-by-default fallback is gone")

    # ---- F6: overreach ----

    def test_40_f6_rejects_a_blocked_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. What the acceptance actually asks",
            "Sending is now blocked after a removal.\n\n## 1. What the acceptance actually asks",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_41_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. What the acceptance actually asks",
            "P04-026 is now closed.\n\n## 1. What the acceptance actually asks",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_42_f6_rejects_a_classifies_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. What the acceptance actually asks",
            "The client now classifies EE007 as permanent.\n\n## 1. What the acceptance actually asks",
        )
        self.assert_fails_with(root, "claims work the tree does not do")

    def test_43_f6_leaves_a_negated_claim_alone(self) -> None:
        """The page's thesis is a negation; a lint that fires on it would be unusable."""
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "## 1. What the acceptance actually asks",
            "Sending is never blocked after a removal on the device path.\n\n"
            "## 1. What the acceptance actually asks",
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
        self.replace_once(root, gate.BASELINE, "| **P04-026 (open on purpose)**", "| another box")
        self.assert_fails_with(root, "must name both")

    def test_47_f7_requires_the_mutation_suite(self) -> None:
        root = self.stage_tree()
        (root / gate.SUITE).unlink()
        self.assert_fails_with(root, "mutation suite")

    # ---- the measurements really say what the page says ----

    def test_48_the_asymmetry_is_real(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values["device-lifecycle checks in the send RPC"], 0)
        self.assertGreaterEqual(values["device-lifecycle checks in the accept RPC"], 2)

    def test_49_the_client_really_retries(self) -> None:
        values = gate.measured(REPO_ROOT)
        self.assertEqual(values["unclassified-by-default rejection policy"], 1)
        self.assertGreater(values["send-RPC refusals with no client mapping"], 0)


if __name__ == "__main__":
    unittest.main()
