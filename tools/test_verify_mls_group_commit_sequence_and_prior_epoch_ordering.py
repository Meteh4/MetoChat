"""64 mutation cases for the P04-014 sequence-versus-epoch verifier."""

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
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-group-commit-sequence-and-prior-epoch-ordering.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_014", GATE_PATH)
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
    gate.TEST_FILE,
    gate.PGLITE,
    *gate.RELATED_DOCS,
)


class P04014VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        """Build a small hard-linked source checkout so each mutation is isolated."""
        tmp = Path(tempfile.mkdtemp(prefix="p04_014_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)

        for rel in dict.fromkeys(COPY_FILES):
            src = REPO_ROOT / rel
            self.assertTrue(src.is_file(), f"missing fixture input {rel}")
            self.copy_file(src, tmp / rel)

        for rel_dir, suffixes in (
            (gate.MIG_DIR, (".sql",)),
            (gate.NATIVE_DIR, (".rs",)),
            (gate.KOTLIN_MAIN, (".kt",)),
        ):
            source = REPO_ROOT / rel_dir
            for src in source.rglob("*"):
                if not src.is_file() or (suffixes and src.suffix not in suffixes):
                    continue
                self.link_file(src, tmp / src.relative_to(REPO_ROOT))

        for rel in (gate.KT_CATCH_TEST, gate.KT_REJECT_TEST):
            self.copy_file(REPO_ROOT / rel, tmp / rel)

        # The verifier checks repository-wide entry-point counts as well as its own registration.
        for src in sorted((REPO_ROOT / "tools").glob("verify-*.py")):
            self.copy_file(src, tmp / src.relative_to(REPO_ROOT))
        for src in sorted((REPO_ROOT / "scripts").glob("verify-*")):
            if src.is_file():
                self.copy_file(src, tmp / src.relative_to(REPO_ROOT))
        self.copy_file(
            REPO_ROOT / "tools" / "design-system-reuse-check.py",
            tmp / "tools" / "design-system-reuse-check.py",
        )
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
            path.unlink()  # Break a hard link before mutating the staged fixture.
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

    def remove_line_start(self, root: Path, rel: str, prefix: str) -> None:
        path = root / rel
        lines = path.read_text(encoding="utf-8").splitlines()
        matches = [i for i, line in enumerate(lines) if line.startswith(prefix)]
        self.assertEqual(len(matches), 1, f"expected one line starting {prefix!r}; found {matches}")
        del lines[matches[0]]
        self.write_rel(root, rel, "\n".join(lines) + "\n")

    def replace_section(self, root: Path, rel: str, number: int, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        start = re.search(rf"(?m)^## {number}\. ", text)
        self.assertIsNotNone(start, f"missing section {number} in {rel}")
        next_section = re.search(r"(?m)^## \d+\. ", text[start.end():])
        end = start.end() + next_section.start() if next_section else len(text)
        section_text = text[start.start():end]
        self.assertEqual(section_text.count(old), 1, f"expected one {old!r} in section {number}")
        section_text = section_text.replace(old, new, 1)
        self.write_rel(root, rel, text[:start.start()] + section_text + text[end:])

    def append_to_section(self, root: Path, rel: str, number: int, content: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        start = re.search(rf"(?m)^## {number}\. ", text)
        self.assertIsNotNone(start, f"missing section {number} in {rel}")
        next_section = re.search(r"(?m)^## \d+\. ", text[start.end():])
        end = start.end() + next_section.start() if next_section else len(text)
        self.write_rel(root, rel, text[:end].rstrip() + "\n\n" + content.strip() + "\n\n" + text[end:].lstrip())

    def assert_fails_with(self, root: Path, token: str) -> list[str]:
        findings, _, _ = gate.verify_repo(root)
        self.assertTrue(
            any(token in finding for finding in findings),
            f"expected finding containing {token!r}; got {findings}",
        )
        return findings

    def assert_clean(self, root: Path) -> None:
        findings, _, _ = gate.verify_repo(root)
        self.assertEqual(findings, [])

    # --- Control, report, and source-tree copy ---

    def test_01_live_repository_passes_without_findings(self) -> None:
        self.assert_clean(REPO_ROOT)

    def test_02_staged_hard_link_copy_passes_without_findings(self) -> None:
        self.assert_clean(self.stage_tree())

    def test_03_cli_report_lists_all_ten_live_measurements(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(REPO_ROOT), "--report"])
        self.assertEqual(code, 0)
        self.assertEqual(err.getvalue(), "")
        for key in gate.MEASURED_KEYS:
            self.assertIn(f"  {key}=", out.getvalue())
        self.assertIn("mutation_case_count=64", out.getvalue())

    def test_04_cli_fails_when_the_evidence_page_is_missing(self) -> None:
        root = self.stage_tree()
        (root / gate.DOC).unlink()
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 1)
        self.assertIn("F1: missing document", err.getvalue())

    # --- F1: page envelope, section shape, and source formatting ---

    def test_05_f1_requires_a_title_and_the_p04_banner(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8")
        lines = doc.splitlines()
        lines[0] = "P04-014 evidence"
        self.write_rel(root, gate.DOC, "\n".join(lines) + "\n")
        self.replace_once(root, gate.DOC, "**Box:** P04-014", "**Box:** P04-999")
        findings, _, _ = gate.verify_repo(root)
        self.assertTrue(any("document must begin with a level-1 title" in f for f in findings))
        self.assertTrue(any("missing '**Box:** P04-014'" in f for f in findings))

    def test_06_f1_rejects_a_paraphrased_roadmap_demand(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "single authoritative per-group commit", "single per-group commit")
        self.assert_fails_with(root, "F1: roadmap demand is not reproduced verbatim")

    def test_07_f1_rejects_a_paraphrased_acceptance(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "ordering is linear", "ordering is serialized")
        self.assert_fails_with(root, "F1: roadmap acceptance is not reproduced verbatim")

    def test_08_f1_requires_the_executable_gate_reference(self) -> None:
        root = self.stage_tree()
        self.replace_all(root, gate.DOC, gate.GATE, "tools/verify-other-box.py")
        self.assert_fails_with(root, "F1: page must name its gate")

    def test_09_f1_requires_related_authorities_to_be_named(self) -> None:
        root = self.stage_tree()
        self.replace_all(
            root,
            gate.DOC,
            gate.ADR_0077,
            "docs/adr/other-ordering.md",
        )
        self.assert_fails_with(root, f"F1: missing related authority {gate.ADR_0077}")

    def test_10_f1_requires_all_companion_open_boxes(self) -> None:
        root = self.stage_tree()
        self.replace_all(root, gate.DOC, "P04-065", "P04-999")
        self.assert_fails_with(root, "F1: missing companion open-box reference P04-065")

    def test_11_f1_rejects_non_contiguous_section_numbers(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. Last read-only corroboration", "## 8. Last read-only corroboration")
        self.assert_fails_with(root, "F1: expected contiguous sections 1..7")

    def test_12_f1_rejects_fenced_code_blocks(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\n```\ntext\n```\n")
        self.assert_fails_with(root, "F1: fenced code block prohibited")

    def test_13_f1_rejects_a_line_led_by_inline_code(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\n  `bad line`\n")
        self.assert_fails_with(root, "line-leading backtick prohibited")

    def test_14_f1_rejects_unbalanced_backtick_spans(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nThis span is `unclosed.\n")
        self.assert_fails_with(root, "unbalanced backticks")

    def test_15_f1_rejects_overlong_prose_lines(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\n" + ("x" * 119) + "\n")
        self.assert_fails_with(root, "UTF-8 columns (> 118)")

    def test_16_f1_rejects_unfinished_markers(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nTODO: verify this later.\n")
        self.assert_fails_with(root, "unfinished marker")

    # --- F2: strict MEASURED parsing and independent source-derived figures ---

    def test_17_f2_requires_exactly_one_measured_block(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.DOC).read_text(encoding="utf-8").splitlines()
        start = next(i for i, line in enumerate(lines) if line.startswith("MEASURED:"))
        end = next(i for i in range(start + 1, len(lines)) if not lines[i].strip())
        del lines[start:end]
        parsed, findings = gate.parse_measured("\n".join(lines))
        self.assertIsNone(parsed)
        self.assertIn("F2: missing MEASURED: block", findings)

    def test_18_f2_rejects_duplicate_measured_blocks(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8")
        start = doc.index("MEASURED:")
        end = doc.index("\n\n", start)
        block = doc[start:end]
        self.write_rel(root, gate.DOC, doc + "\n" + block + "\n")
        self.assert_fails_with(root, "more than one MEASURED: block")

    def test_19_f2_rejects_malformed_and_semicolon_terminated_values(self) -> None:
        mutations = (
            (
                "winning SQL functions locking mls_conversation_groups for update=4",
                "winning SQL functions locking mls_conversation_groups for update=four",
                "malformed MEASURED chunk",
            ),
            (
                "commit supersede or invalid-commit skip paths across SQL and client=5",
                "commit supersede or invalid-commit skip paths across SQL and client=5;",
                "MEASURED block must not end with a semicolon",
            ),
        )
        for old, new, finding in mutations:
            with self.subTest(finding=finding):
                root = self.stage_tree()
                self.replace_once(root, gate.DOC, old, new)
                self.assert_fails_with(root, finding)

    def test_20_f2_detects_a_documented_count_drift(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "winning SQL functions locking mls_conversation_groups for update=4",
            "winning SQL functions locking mls_conversation_groups for update=3",
        )
        self.assert_fails_with(root, "says 3 but source measures 4")

    def test_21_f2_recounts_a_removed_group_row_lock(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.SQL_LIFE,
            "     where conversation_id = p_conversation_id\n     for update;",
            "     where conversation_id = p_conversation_id\n     for share;",
        )
        self.assert_fails_with(root, "winning SQL functions locking mls_conversation_groups for update")

    def test_22_f2_counts_a_new_event_row_update(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.SQL_SEQUENCE,
            "    insert into public.mls_group_commit_events (",
            "    update public.mls_group_commit_events set epoch = epoch;\n    insert into public.mls_group_commit_events (",
        )
        self.assert_fails_with(root, "winning SQL updates or deletes on mls_group_commit_events")

    def test_23_f2_recounts_replay_order_and_catchup_entry_points(self) -> None:
        mutations = (
            (
                gate.SQL_SEQUENCE,
                "order by o.commit_seq asc;",
                "order by o.commit_seq desc;",
                "get_mls_group_commit_events must order all three windows/results by commit_seq ASC",
            ),
            (
                gate.KT_IN,
                "if (!lifecycle.synchronizeAcceptedEvents(row.conversationId))",
                "if (true)",
                "client synchronizeAcceptedEvents catch-up entry points",
            ),
        )
        for rel, old, new, key in mutations:
            with self.subTest(key=key):
                root = self.stage_tree()
                self.replace_once(root, rel, old, new)
                self.assert_fails_with(root, key)

    # --- F3: open-on-purpose coupling and reverse-direction closure guards ---

    def test_24_f3_p04_063_closure_alone_does_not_close_p04_014(self) -> None:
        root = self.stage_tree()
        roadmap = (root / gate.ROADMAP).read_text(encoding="utf-8")
        self.assertIn("- [x] **P04-063 [IMPL]**", roadmap)
        self.assertIn("- [x] **P04-064 [IMPL]**", roadmap)
        self.assertIn("- [ ] **P04-065 [IMPL]**", roadmap)
        self.assertIn("- [ ] **P04-066 [OWNER]**", roadmap)
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-014 [IMPL]**", "- [x] **P04-014 [IMPL]**")
        findings = self.assert_fails_with(root, "P04-014 is ticked [x] while closing preconditions remain unmet")
        self.assertTrue(
            any("outstanding dependencies P04-065, P04-066" in finding for finding in findings),
            findings,
        )

    def test_25_f3_refuses_an_na_state(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-014 [IMPL]**", "- [~] **P04-014 [IMPL]**")
        self.assert_fails_with(root, "P04-014 cannot be marked [~] N/A")

    def test_26_f3_requires_the_page_to_say_it_is_deliberately_open(self) -> None:
        root = self.stage_tree()
        self.replace_all(root, gate.DOC, "left OPEN on purpose", "kept unfinished")
        self.assert_fails_with(root, "dropped 'left OPEN on purpose'")

    def test_27_f3_requires_the_measured_note_immediately_beneath_the_box(self) -> None:
        root = self.stage_tree()
        roadmap = (root / gate.ROADMAP).read_text(encoding="utf-8").splitlines()
        index = next(i for i, line in enumerate(roadmap) if line.startswith("- [ ] **P04-014 [IMPL]**"))
        self.assertTrue(roadmap[index + 1].startswith("  * **MEASURED "))
        del roadmap[index + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(roadmap) + "\n")
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-014")

    def test_28_f3_requires_the_64_case_mutation_registration_on_the_roadmap(self) -> None:
        root = self.stage_tree()
        roadmap = (root / gate.ROADMAP).read_text(encoding="utf-8").splitlines()
        index = next(i for i, line in enumerate(roadmap) if line.startswith("- [ ] **P04-014 [IMPL]**"))
        note = roadmap[index + 1]
        self.assertIn("64 mutation", note)
        roadmap[index + 1] = note.replace("64 mutation", "64 cases", 1)
        self.write_rel(root, gate.ROADMAP, "\n".join(roadmap) + "\n")
        self.assert_fails_with(root, "MEASURED sub-bullet must report 64 mutation cases")

    def test_29_f3_reopens_review_when_a_companion_box_closes(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-065 [IMPL]**", "- [x] **P04-065 [IMPL]**")
        self.assert_fails_with(root, "companion box P04-065 is now [x]")

    def test_30_f3_checks_both_roadmap_census_rows(self) -> None:
        mutations = (
            ("| P04 | 67 | 21 | 46 |", "| P04 | 67 | 14 | 53 |", "P04 census differs"),
            ("| **Total** | **819** | 308 | 510 |", "| **Total** | **819** | 301 | 517 |", "Total census differs"),
        )
        for old, new, finding in mutations:
            with self.subTest(finding=finding):
                root = self.stage_tree()
                self.replace_once(root, gate.ROADMAP, old, new)
                self.assert_fails_with(root, finding)

    def test_31_f3_fires_in_reverse_when_every_closing_precondition_lands(self) -> None:
        root = self.stage_tree()
        roadmap = (root / gate.ROADMAP).read_text(encoding="utf-8")
        for dependency in ("P04-063", "P04-064", "P04-065", "P04-066"):
            roadmap = roadmap.replace(f"- [ ] **{dependency}", f"- [x] **{dependency}", 1)
        self.write_rel(root, gate.ROADMAP, roadmap)
        text = (root / gate.DOC).read_text(encoding="utf-8")
        measured = dict(zip(gate.MEASURED_KEYS, (4, 1, 0, 0, 2, 1, 1, 0, 0, 1)))
        aux = {
            "commit_seq_order_clauses": 3,
            "commit_seq_receipt_references": 1,
            "catchup_kotlin_test_count": 6,
        }
        findings = gate.check_f3(root, text, measured, aux)
        self.assertTrue(
            any("all P04-014 closing preconditions now measure present" in item for item in findings),
            findings,
        )

    # --- F4: evidence hops, citation resolution, and fixed source pins ---

    def test_32_f4_requires_all_ten_ordering_hops(self) -> None:
        root = self.stage_tree()
        self.remove_line_start(root, gate.DOC, "| 6 | message epoch non-gate |")
        self.assert_fails_with(root, "F4: expected 10 hop rows in §1, found 9")

    def test_33_f4_rejects_a_mislabelled_hop(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "| 1 | group-row lock |", "| 1 | event-row lock |")
        self.assert_fails_with(root, "F4: hop 1 expected stage='group-row lock'")

    def test_34_f4_requires_each_hop_evidence_token(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8").splitlines()
        index = next(i for i, line in enumerate(doc) if line.startswith("| 4 | DS sequence allocation |"))
        self.assertIn("max(e.commit_seq)", doc[index])
        doc[index] = doc[index].replace("max(e.commit_seq)", "latest_sequence")
        self.write_rel(root, gate.DOC, "\n".join(doc) + "\n")
        self.assert_fails_with(root, "F4: hop 4 omits evidence token 'max(e.commit_seq)'")

    def test_35_f4_rejects_out_of_bounds_line_citations(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nOut of range: `lifecycle.rs:999999`.\n")
        self.assert_fails_with(root, "citation native/mls-core/src/lifecycle.rs:999999-999999 out of bounds")

    def test_36_f4_rejects_a_bare_citation_without_a_filename(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nUnanchored: `:77`.\n")
        self.assert_fails_with(root, "bare cite `:77` has no filename on the same line")

    def test_37_f4_requires_the_page_to_cite_each_pinned_source_range(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`operational_policy.rs:97-98`", "the policy comment source")
        self.assert_fails_with(root, "page no longer cites pinned range native/mls-core/src/operational_policy.rs:97-98")

    def test_38_f4_detects_a_source_pin_whose_needle_disappears(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.RS_POLICY, "The DS needs to order", "The DS is asked to order")
        self.assert_fails_with(root, "pin native/mls-core/src/operational_policy.rs:97-98 no longer holds")

    def test_39_f4_does_not_reanchor_a_pin_when_the_source_shifts(self) -> None:
        root = self.stage_tree()
        life = (root / gate.RS_LIFE).read_text(encoding="utf-8")
        self.write_rel(root, gate.RS_LIFE, "// inserted line shifts every source pin\n" + life)
        self.assert_fails_with(root, "pin native/mls-core/src/lifecycle.rs:839-839 no longer holds")

    def test_40_f4_rejects_a_citation_to_an_unresolved_file(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nMissing source: `not-a-real-file.rs:1`.\n")
        self.assert_fails_with(root, "has unresolved file not-a-real-file.rs")

    # --- F5: SQL, client, native, wire-policy, and PGlite structural witnesses ---

    def test_41_f5_requires_server_hash_validation_to_remain_in_the_accept_rpc(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.SQL_SEQUENCE, "decode(p_commit, 'base64')", "decode(p_commit, 'hex')")
        self.assert_fails_with(root, "accept_mls_group_commit lost structural token \"decode(p_commit, 'base64')\"")

    def test_42_f5_keeps_the_event_table_rls_private(self) -> None:
        mutations = (
            (
                "supabase/migrations/20261114143610_mls_group_lifecycle.sql",
                "alter table public.mls_group_commit_events enable row level security;",
                "alter table public.mls_group_commit_events disable row level security;",
                "RLS enablement disappeared",
            ),
            (
                "supabase/migrations/20991231235958_p04_014_test_policy.sql",
                "",
                "create policy p04_014_test_policy on public.mls_group_commit_events using (true);",
                "an RLS policy now exposes mls_group_commit_events",
            ),
            (
                "supabase/migrations/20991231235959_p04_014_test_grant.sql",
                "",
                "grant select on public.mls_group_commit_events to authenticated;",
                "client table grant now exposes mls_group_commit_events",
            ),
        )
        for rel, old, new, finding in mutations:
            with self.subTest(finding=finding):
                root = self.stage_tree()
                if old:
                    self.replace_once(root, rel, old, new)
                else:
                    self.write_rel(root, rel, new + "\n")
                self.assert_fails_with(root, finding)

    def test_43_f5_rejects_a_new_event_table_column(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            "supabase/migrations/20991231235957_p04_014_test_column.sql",
            "alter table public.mls_group_commit_events add column audit_marker text;\n",
        )
        self.assert_fails_with(root, "mls_group_commit_events expected 15 effective columns, found 16")

        # Inline references have Postgres catalog names. Replay must see both the
        # historical sender-FK drop and a later drop/re-add of the group-id FK.
        root = self.stage_tree()
        table = "mls_group_commit_events"
        self.assertEqual(gate.table_state(root, table)[1], 14)
        migration = "supabase/migrations/20991231235958_p04_014_test_fk.sql"
        drop = "alter table public.mls_group_commit_events drop constraint mls_group_commit_events_group_id_fkey;\n"
        add = ("alter table public.mls_group_commit_events add constraint "
               "mls_group_commit_events_group_id_fkey foreign key (group_id) "
               "references public.mls_conversation_groups (group_id);\n")
        self.write_rel(root, migration, drop)
        self.assertEqual(gate.table_state(root, table)[1], 13)
        self.write_rel(root, migration, drop + add)
        self.assertEqual(gate.table_state(root, table)[1], 14)
        self.write_rel(root, migration, drop + add +
                       "alter table public.mls_group_commit_events add constraint "
                       "mls_group_commit_events_sender_user_id_fkey foreign key (sender_user_id) "
                       "references public.profiles (id);\n")
        self.assertEqual(gate.table_state(root, table)[1], 15)

    def test_44_f5_keeps_the_full_canonical_projection_join_width_visible(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.SQL_PROJECTION,
            "m.client_id = new.client_id",
            "m.group_id = new.group_id",
        )
        self.assert_fails_with(root, "require_mls_canonical_ledger_row join fields changed")

    def test_45_f5_requires_catchup_to_fail_when_rejections_remain_unresolved(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_COORD,
            "return !hasUnresolvedRejectedCandidate",
            "return true",
        )
        self.assert_fails_with(root, "sequence catch-up lost 'return !hasUnresolvedRejectedCandidate'")

    def test_46_f5_requires_the_committer_receipt_guard_before_native_merge(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "if accepted_epoch != pending.epoch || accepted_commit_hash != pending.commit_hash.as_slice()",
            "if accepted_epoch == pending.epoch && accepted_commit_hash == pending.commit_hash.as_slice()",
        )
        self.assert_fails_with(root, "commit_group_pending missing ordered step 'accepted_epoch != pending.epoch'")

    def test_47_f5_detects_a_changed_wire_format_policy(self) -> None:
        root = self.stage_tree()
        self.replace_all(
            root,
            gate.RS_POLICY,
            "MIXED_PLAINTEXT_WIRE_FORMAT_POLICY",
            "PURE_CIPHERTEXT_WIRE_FORMAT_POLICY",
        )
        self.assert_fails_with(root, "shipped MIXED wire policy / ADR PURE policy divergence changed")

    def test_48_f5_requires_the_opaque_non_mls_pglite_witness(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.PGLITE, "Buffer.alloc(32, 7)", "Buffer.alloc(32, 8)")
        self.assert_fails_with(root, "PGlite sequence/supersede witness lost 'Buffer.alloc(32, 7)'")

    def test_49_f5_requires_the_verbatim_policy_comment_quote(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "The DS needs to order", "The Delivery Service needs to order")
        self.assert_fails_with(root, "page no longer carries verbatim quote from")

    # --- F6: six negation-aware overreach rules ---

    def test_50_f6_rejects_closed_box_and_server_validation_claims(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            gate.DOC,
            (root / gate.DOC).read_text(encoding="utf-8")
            + "\nP04-014 is closed. The server verifies the MLS commit.\n",
        )
        findings, _, _ = gate.verify_repo(root)
        self.assertTrue(any("F6 (box-closed)" in f for f in findings), findings)
        self.assertTrue(any("F6 (DS-validates-commit)" in f for f in findings), findings)

    def test_51_f6_rejects_a_client_skip_path_claim(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nRecipients can skip an invalid commit.\n")
        self.assert_fails_with(root, "F6 (clients-skip-rejected-commit)")

    def test_52_f6_rejects_a_separate_cursor_claim(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nThe schema contains a claimed_prior_epoch field.\n")
        self.assert_fails_with(root, "F6 (schema-has-separate-cursors)")

    def test_53_f6_rejects_an_impossible_deadlock_claim(self) -> None:
        root = self.stage_tree()
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\nThe deadlock is impossible.\n")
        self.assert_fails_with(root, "F6 (deadlock-claimed-impossible)")

    def test_54_f6_rejects_claiming_the_mixed_policy_matches_the_pure_policy(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            gate.DOC,
            (root / gate.DOC).read_text(encoding="utf-8")
            + "\nMIXED_PLAINTEXT_WIRE_FORMAT_POLICY matches PURE_CIPHERTEXT_WIRE_FORMAT_POLICY.\n",
        )
        self.assert_fails_with(root, "F6 (mixed-policy-claimed-aligned)")

    def test_55_f6_keeps_negated_versions_of_all_six_claims_clean(self) -> None:
        root = self.stage_tree()
        addition = (
            "P04-014 is not closed. The server does not verify the MLS commit.\n"
            "Recipients will not skip an invalid commit. The schema has no prior_epoch field.\n"
            "The deadlock is not impossible. MIXED_PLAINTEXT_WIRE_FORMAT_POLICY matches no\n"
            "PURE_CIPHERTEXT_WIRE_FORMAT_POLICY.\n"
        )
        self.write_rel(root, gate.DOC, (root / gate.DOC).read_text(encoding="utf-8") + "\n" + addition)
        findings = gate.check_f6((root / gate.DOC).read_text(encoding="utf-8"))
        self.assertEqual(findings, [])

    # --- F7: catalog, layers, tests, baseline, owner handoff, and series registration ---

    def test_56_f7_requires_dated_select_only_catalog_evidence(self) -> None:
        root = self.stage_tree()
        self.replace_section(root, gate.DOC, 6, "Five `select`-only catalog reads", "Five catalog reads")
        self.assert_fails_with(root, "§6 missing select-only constraint")

    def test_57_f7_rejects_a_claim_that_the_live_catalog_read_mutated_data(self) -> None:
        root = self.stage_tree()
        self.append_to_section(root, gate.DOC, 6, "We ran an INSERT against the live project.")
        self.assert_fails_with(root, "§6 describes a mutating live catalog query")

    def test_58_f7_rejects_an_unrun_gradle_layer_reported_as_passed(self) -> None:
        root = self.stage_tree()
        self.replace_section(root, gate.DOC, 7, "`gradle`: not re-run", "`gradle`: passed")
        self.assert_fails_with(root, "invalid or missing `gradle` verdict")

    def test_59_f7_pegs_the_cargo_verdict_to_the_live_rust_test_count(self) -> None:
        root = self.stage_tree()
        self.replace_section(root, gate.DOC, 7, "current Rust source census is **56** `#[test]` functions", "current Rust source census is **35** `#[test]` functions")
        self.assert_fails_with(root, "invalid or missing owner-reported `cargo` verdict / live #[test] count (56)")

    def test_60_f7_recounts_the_mutation_methods_in_the_registered_suite(self) -> None:
        root = self.stage_tree()
        staged_suite = root / gate.TEST_FILE
        lines = staged_suite.read_text(encoding="utf-8").splitlines()
        matches = [
            index for index, line in enumerate(lines)
            if line.startswith("    def test_05_f1_requires_a_title_and_the_p04_banner(")
        ]
        self.assertEqual(len(matches), 1, f"expected one test method declaration, found {matches}")
        lines[matches[0]] = lines[matches[0]].replace("    def test_05_", "    def check_05_", 1)
        self.write_rel(root, gate.TEST_FILE, "\n".join(lines) + "\n")
        self.assert_fails_with(root, "§7 must report the live 64-case mutation suite; source count=63")

    def test_61_f7_requires_the_gate_registration_in_the_baseline(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.BASELINE,
            f"| `python3 {gate.GATE}` | 0 |",
            "| `python3 tools/verify-unregistered.py` | 0 |",
        )
        self.assert_fails_with(root, "missing the P04-014 gate row")

    def test_62_f7_rechecks_baseline_verifier_entry_point_counts(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.BASELINE, "**97 separate verifier entry points**", "**90 separate verifier entry points**")
        self.assert_fails_with(root, "baseline entry-point figures must be 97 total and 91 tools verifiers")

    def test_63_f7_requires_current_unittest_counts_in_baseline_and_page(self) -> None:
        variants = (
            (
                gate.BASELINE,
                "**1994 tests**",
                "**1316 tests**",
                "baseline tools unittest row must record 1994",
            ),
            (
                gate.DOC,
                "`Ran 1994 tests`, OK",
                "`Ran 1316 tests`, OK",
                "§7 unit-test verdict must peg the recorded baseline",
            ),
        )
        for rel, old, new, finding in variants:
            with self.subTest(rel=rel):
                root = self.stage_tree()
                self.replace_once(root, rel, old, new)
                self.assert_fails_with(root, finding)

    def test_64_f7_owner_handoff_and_series_state_are_registered(self) -> None:
        variants = (
            (
                gate.HANDOFF,
                gate.GATE,
                "tools/verify-another-box.py",
                "owner handoff missing AUDIT-407 registration token",
            ),
            (
                gate.HANDOVER,
                "**Next box:** P04-027 (`MetoChat_E2EE_Remediation_Roadmap.md:1478`)",
                "**Next box:** P04-025 (`MetoChat_E2EE_Remediation_Roadmap.md:1469`)",
                "must advance its next-box pin to P04-027",
            ),
        )
        for rel, old, new, finding in variants:
            with self.subTest(rel=rel):
                root = self.stage_tree()
                self.replace_once(root, rel, old, new)
                self.assert_fails_with(root, finding)


if __name__ == "__main__":
    unittest.main()
