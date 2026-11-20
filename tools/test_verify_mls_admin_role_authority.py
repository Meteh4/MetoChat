"""Mutation cases for the P04-018 admin-role authority verifier."""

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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-admin-role-authority.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_018", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (gate.DOC, gate.ROADMAP, gate.BASELINE, gate.HANDOFF, gate.HANDOVER, gate.GATE, gate.SUITE)


class P04018VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_018_test_"))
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
        self.replace_once(root, gate.DOC, "**Box:** P04-018", "**Box:** P04-999")
        self.assert_fails_with(root, "does not name P04-018")

    def test_07_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "as authenticated group-context/policy updates.", "as role edits.")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_08_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "**Acceptance:** a demoted device cannot authorize a later membership change under the recorded\npolicy.",
                          "**Acceptance:** a demoted device cannot authorize a later change.")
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

    # --- F2 ---

    def test_11_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start, end = text.index("MEASURED:"), text.index("## 1.")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_12_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "last-administrator guards on a demotion = 1;\n", "")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_13_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "native predicates that consult a role or policy identifier = 0",
                          "native predicates that consult a role or policy identifier = 0;\ninvented = 1")
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_14_f2_rejects_a_non_integer(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "participant-admission".replace("-", " "), "x") if False else None
        self.replace_once(root, gate.DOC, "server commit-acceptance paths admitting any participant = 2",
                          "server commit-acceptance paths admitting any participant = two")
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_15_f2_rejects_a_flipped_role_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "server commit-acceptance paths filtering callers by admin role = 0",
                          "server commit-acceptance paths filtering callers by admin role = 1")
        self.assert_fails_with(root, "`server commit-acceptance paths filtering callers by admin role` says 1")

    def test_16_f2_rejects_a_flipped_extension_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC,
                          "admin-policy group-context extensions written at group creation = 0",
                          "admin-policy group-context extensions written at group creation = 2")
        self.assert_fails_with(root, "says 2 but the tree measures 0")

    def test_17_f2_rejects_a_flipped_guard_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "last-administrator guards on a demotion = 1",
                          "last-administrator guards on a demotion = 3")
        self.assert_fails_with(root, "`last-administrator guards on a demotion` says 3")

    # --- F3 ---

    def test_18_f3_refuses_a_tick(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-018", "- [x] **P04-018")
        self.assert_fails_with(root, "is ticked [x] while the acceptance's second clause is denied")

    def test_19_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-018", "- [~] **P04-018")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_20_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-018" in line)
        self.assertTrue(lines[idx + 1].startswith("  * **MEASURED "))
        del lines[idx + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-018")

    def test_21_f3_requires_the_note_to_name_the_page(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP,
                          "Evidence page `docs/security/mls-admin-role-authority.md`, gate",
                          "Evidence page `docs/security/other.md`, gate")
        self.assert_fails_with(root, "MEASURED sub-bullet is missing")

    def test_22_f3_rejects_a_second_anchor_for_the_page(self) -> None:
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

    def test_23_f3_requires_the_page_to_keep_saying_open(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-018 — left OPEN on purpose", "**Box:** P04-018 — closed")
        self.assert_fails_with(root, "dropped 'left OPEN on purpose'")

    def test_24_f3_rejects_a_closed_companion(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-017", "- [x] **P04-017")
        self.assert_fails_with(root, "companion box P04-017 is now [x]")

    def test_25_f3_rejects_a_missing_companion(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-027" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-027 missing")

    def test_26_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 17 | 50 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_27_f3_fires_when_the_server_gate_lands(self) -> None:
        """The closing condition is a *presence*: adding it must demand the page move."""
        root = self.stage_tree()
        self.replace_once(
            root, gate.SQL_SEQ,
            "    if not exists (\n        select 1\n          from public.conversation_participants cp",
            "    if not exists (\n        select 1\n          from public.conversation_participants cp\n"
            "         where cp.role = 'admin'\n           and false",
        )
        self.assertEqual(gate.measured(root)[gate.MEASURED_KEYS[2]], 1)
        findings = gate.findings(root)
        self.assertTrue(
            any("the server now filters commits by admin role" in f for f in findings),
            f"expected the opposite-direction finding; got {findings}",
        )

    def test_28_f3_rejects_a_moved_holding_guard(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_ROLE, "        raise exception 'group_last_administrator' using errcode = 'MC014';",
                          "        raise exception 'noop' using errcode = 'MC014';")
        self.assert_fails_with(root, "a P04-018 holding guard moved")

    # --- F4 ---

    def test_29_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "- `native/mls-core/src/lifecycle.rs:264-276`", "- `lifecycleX.rs:264-276`")
        self.assert_fails_with(root, "cites unknown file")

    def test_30_f4_rejects_a_range_past_eof(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`native/mls-core/src/lifecycle.rs:264-276`",
                          "`native/mls-core/src/lifecycle.rs:9000-9002`")
        self.assert_fails_with(root, "outside")

    def test_31_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "Then see :404 alone.\n\n## 7. References")
        self.assert_fails_with(root, "orphan bare cite")

    def test_32_f4_rejects_a_dropped_pin(self) -> None:
        """Three cites cover this pin — §3's whole-function range, its own range, and §7's.

        Dropping one is not dropping the pin; the case has to narrow every covering range before
        the gate can be expected to notice, which is exactly what the gate's any-span rule means.
        """
        root = self.stage_tree()
        path = root / gate.DOC
        text = path.read_text(encoding="utf-8")
        for old, new in (
            ("`20261015120400_group_conversations.sql:430-480`", "`set_group_member_role` in the same file"),
            ("`supabase/migrations/20261015120400_group_conversations.sql:430-480`",
             "`supabase/migrations/20261015120400_group_conversations.sql:430-454`"),
            ("`20261015120400_group_conversations.sql:470-474`", "the last-admin guard"),
        ):
            text = text.replace(old, new)
        self.assertNotIn(":470-474", text)
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_33_f4_rejects_a_source_that_moved_under_its_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_ROLE, "        raise exception 'group_last_administrator'",
                          "        raise exception 'last_admin'")
        self.assert_fails_with(root, "no longer carries")

    # --- F5: the finding itself must stay true ---

    def test_34_f5_fires_when_the_accept_gate_grows_a_role_filter(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.SQL_SEQ,
            "    if not exists (\n        select 1\n          from public.conversation_participants cp",
            "    if not exists (\n        select 1\n          from public.conversation_participants cp\n"
            "         where cp.role = 'admin'\n           and false",
        )
        self.assert_fails_with(root, "now filters by admin role")

    def test_35_f5_fires_when_native_reads_extensions(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.RS_LIFE,
                          "        let computed_commit_hash = Sha256::digest(accepted_commit);",
                          "        let _ = group.group_context().extensions();\n"
                          "        let computed_commit_hash = Sha256::digest(accepted_commit);")
        self.assert_fails_with(root, "now reads group-context extensions")

    def test_36_f5_fires_when_the_role_update_disappears(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_ROLE,
                          "    update public.conversation_participants\n    set role = p_role\n",
                          "    select 1;\n")
        self.assert_fails_with(root, "no longer updates the role column")

    # --- F6 ---

    def test_37_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "P04-018 is now closed.\n\n## 7. References")
        self.assert_fails_with(root, "claims P04-018 is closed")

    def test_38_f6_rejects_asserting_the_acceptance(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "In practice the demoted device cannot authorize anything.\n\n## 7. References")
        self.assert_fails_with(root, "asserts the acceptance's second clause")

    def test_39_f6_rejects_a_server_enforcement_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The DS enforces the admin role on every commit.\n\n## 7. References")
        self.assert_fails_with(root, "credits the DS with a role check")

    def test_40_f6_rejects_a_group_context_carrier_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The role is carried in the group context extension.\n\n## 7. References")
        self.assert_fails_with(root, "claims the policy is in the group context")

    def test_41_f6_allows_a_negated_sentence(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References",
                          "The DS does not enforce the admin role on any commit.\n\n## 7. References")
        self.assert_clean(root)

    def test_42_f6_does_not_fire_on_the_acceptance_line_itself(self) -> None:
        root = self.stage_tree()
        findings = gate.findings(root)
        self.assertFalse([f for f in findings if "asserts the acceptance" in f], findings)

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
        self.replace_once(root, gate.DOC,
                          "- `cargo`: not run — no Rust toolchain; the absence of a native role predicate is read, not built.\n",
                          "")
        self.assert_fails_with(root, "no verdict for `cargo`")


if __name__ == "__main__":
    unittest.main()
