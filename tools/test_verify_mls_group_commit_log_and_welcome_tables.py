#!/usr/bin/env python3
"""Mutation suite for `tools/verify-mls-group-commit-log-and-welcome-tables.py` (P04-011).

Builds a lightweight scratch copy of the audited tree once, copies only mutated files per test (or appends synthetic
migrations), and asserts that every rule family F1..F7 catches real regressions while allowing honest negations and
comment-only edits.
"""
from __future__ import annotations

import importlib.util
import io
import shutil
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GATE_PATH = REPO_ROOT / "tools/verify-mls-group-commit-log-and-welcome-tables.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_p04_011", GATE_PATH)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


GATE = _load_gate()


class VerifyMlsGroupCommitLogAndWelcomeTablesTest(unittest.TestCase):
    base_dir: tempfile.TemporaryDirectory[str]
    base_root: Path

    @classmethod
    def setUpClass(cls) -> None:
        cls.base_dir = tempfile.TemporaryDirectory(prefix="p04_011_base_")
        cls.base_root = Path(cls.base_dir.name)
        for rel_dir in (GATE.MIG_DIR, GATE.NATIVE_DIR):
            dst = cls.base_root / rel_dir
            dst.mkdir(parents=True, exist_ok=True)
            for src in sorted((REPO_ROOT / rel_dir).iterdir()):
                if src.is_file():
                    shutil.copy2(src, dst / src.name)
        for idx in sorted((REPO_ROOT / GATE.FN_DIR).glob("*/index.ts")):
            rel = idx.relative_to(REPO_ROOT)
            (cls.base_root / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(idx, cls.base_root / rel)
        for rel in (
            GATE.DOC,
            GATE.ROADMAP,
            GATE.BASELINE,
            GATE.HANDOFF,
            GATE.DIR_SRC,
            GATE.COORD,
            GATE.CONV_NET,
            GATE.GRP_NET,
            GATE.GKEY_NET,
        ):
            dst = cls.base_root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(REPO_ROOT / rel, dst)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.base_dir.cleanup()

    def make_tree(self) -> Path:
        td = tempfile.TemporaryDirectory(prefix="p04_011_case_")
        self.addCleanup(td.cleanup)
        root = Path(td.name)
        shutil.copytree(self.base_root, root, dirs_exist_ok=True, copy_function=shutil.copy)
        return root

    def replace_once(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        txt = path.read_text(encoding="utf-8")
        self.assertEqual(txt.count(old), 1, f"expected unique needle {old!r} in {rel}, found {txt.count(old)}")
        path.write_text(txt.replace(old, new, 1), encoding="utf-8")

    def add_migration(self, root: Path, name: str, sql: str) -> None:
        (root / GATE.MIG_DIR / name).write_text(sql, encoding="utf-8")

    def assert_fails_with(self, root: Path, prefix: str, needle: str = "") -> list[str]:
        findings, _ = GATE.evaluate(root)
        matched = [f for f in findings if f.startswith(prefix) and needle in f]
        self.assertTrue(
            matched,
            f"expected finding with prefix={prefix!r} needle={needle!r}; got {findings!r}",
        )
        return findings

    # ── Control & CLI (3) ────────────────────────────────────────────────────────────────────────────

    def test_01_live_repository_passes_cleanly(self) -> None:
        findings, truth = GATE.evaluate(REPO_ROOT)
        self.assertEqual(findings, [])
        self.assertEqual(
            truth,
            {
                "additive MLS group-lifecycle server tables": 3,
                "total columns across the three group-lifecycle tables": 27,
                "validated CHECK constraints across the three group-lifecycle tables": 12,
                "RLS policies or client table grants on the three group-lifecycle tables": 0,
                "server-side proposal tables columns or functions": 0,
                "winning public functions referencing the three group-lifecycle tables": 8,
                "legacy membership mutations across MLS migrations and group-lifecycle functions": 0,
                "winning non-MLS public functions referencing conversation_participants": 48,
                "winning non-MLS functions or Edge Functions referencing the three group-lifecycle tables": 0,
                "post-20270118120000 CREATE TABLE statements for the three group-lifecycle tables": 0,
            },
        )

    def test_02_scratch_copy_matches_live_repository(self) -> None:
        root = self.make_tree()
        findings, _ = GATE.evaluate(root)
        self.assertEqual(findings, [])

    def test_03_cli_report_mode_and_bad_argument_handling(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            rc = GATE.main([GATE.GATE, "--report"])
        self.assertEqual(rc, 0)
        self.assertEqual(err.getvalue(), "")
        self.assertIn("additive MLS group-lifecycle server tables=3", out.getvalue())
        self.assertIn("PASS: P04-011", out.getvalue())

        out2, err2 = io.StringIO(), io.StringIO()
        with redirect_stdout(out2), redirect_stderr(err2):
            rc2 = GATE.main([GATE.GATE, "--unknown-flag"])
        self.assertEqual(rc2, 2)
        self.assertIn("usage:", err2.getvalue())

    # ── F1: Identity, layout, verbatim clauses, authorities (9) ─────────────────────────────────────

    def test_04_f1_missing_evidence_page_fails(self) -> None:
        root = self.make_tree()
        (root / GATE.DOC).unlink()
        self.assert_fails_with(root, "F1:", "missing evidence page")

    def test_05_f1_fenced_code_block_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\n```sql\nselect 1;\n```\n", encoding="utf-8")
        self.assert_fails_with(root, "F1:", "fenced code block")

    def test_06_f1_indented_leading_backtick_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "\n`group_id`, `created_by`, `leaf_count`",
            "\n  `group_id`, `created_by`, `leaf_count`",
        )
        self.assert_fails_with(root, "F1:", "backtick")

    def test_07_f1_prose_line_over_118_cols_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\n" + ("a" * 119) + "\n", encoding="utf-8")
        self.assert_fails_with(root, "F1:", "118 columns")

    def test_08_f1_unfinished_placeholder_word_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\nA temporary placeholder note.\n", encoding="utf-8")
        self.assert_fails_with(root, "F1:", "unfinished marker")

    def test_09_f1_paraphrased_demand_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "Welcome delivery.",
            "Welcome distribution.",
        )
        self.assert_fails_with(root, "F1:", "verbatim roadmap demand")

    def test_10_f1_paraphrased_acceptance_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "**Acceptance:** legacy membership remains readable",
            "**Acceptance:** old membership stays readable",
        )
        self.assert_fails_with(root, "F1:", "verbatim roadmap acceptance")

    def test_11_f1_missing_section_heading_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "## 4. Three schema limits hidden behind the demand's wording",
            "## 4. Schema caveats",
        )
        self.assert_fails_with(root, "F1:", "missing required section heading")

    def test_12_f1_missing_sibling_authority_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "docs/adr/0077-mls-as-ds-split-and-commit-ordering.md",
            "docs/adr/0000-removed.md",
        )
        self.assert_fails_with(root, "F1:", "0077-mls-as-ds-split-and-commit-ordering.md")

    # ── F2: MEASURED parser & all 10 recomputed figures (17) ─────────────────────────────────────────

    def test_13_f2_missing_measured_block_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.DOC, "MEASURED:", "RECORDED:")
        self.assert_fails_with(root, "F2:", "missing its `MEASURED:` block")

    def test_14_f2_measured_line_over_104_cols_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "  group-lifecycle tables=0\n",
            "  group-lifecycle tables=0; " + ("x" * 80) + "=1\n",
        )
        self.assert_fails_with(root, "F2:", "cap 104")

    def test_15_f2_non_integer_measured_value_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "additive MLS group-lifecycle server tables=3",
            "additive MLS group-lifecycle server tables=three",
        )
        self.assert_fails_with(root, "F2:", "non-integer value")

    def test_16_f2_unknown_and_missing_measured_key_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "additive MLS group-lifecycle server tables=3",
            "invented metric name=3",
        )
        self.assert_fails_with(root, "F2:", "unknown MEASURED key")
        self.assert_fails_with(root, "F2:", "missing MEASURED key")

    def test_17_f2_trailing_semicolon_in_measured_block_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.DOC, "  group-lifecycle tables=0\n", "  group-lifecycle tables=0;\n")
        self.assert_fails_with(root, "F2:", "trailing semicolon")

    def test_18_f2_fourth_mls_welcome_table_moves_table_count_and_trips_f3(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_mls_welcome_mailbox.sql",
            "create table public.mls_group_welcome_mailbox (id uuid primary key);\n",
        )
        self.assert_fails_with(root, "F2:", "additive MLS group-lifecycle server tables")
        self.assert_fails_with(root, "F3:")

    def test_19_f2_added_column_on_commit_events_moves_column_count(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_add_seq.sql",
            "alter table public.mls_group_commit_events add column ds_sequence bigint not null default 1;\n",
        )
        self.assert_fails_with(root, "F2:", "total columns across the three group-lifecycle tables")
        self.assert_fails_with(root, "F5:", "mls_group_commit_events")

    def test_20_f2_dropped_check_constraint_moves_check_count(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_drop_chk.sql",
            "alter table public.mls_group_commit_acknowledgements "
            "drop constraint mls_group_commit_ack_group_nonempty;\n",
        )
        self.assert_fails_with(root, "F2:", "validated CHECK constraints across the three group-lifecycle tables")

    def test_21_f2_policy_added_on_group_table_moves_exposure_count_and_trips_f3(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_open_policy.sql",
            'create policy "Members read commits" on public.mls_group_commit_events '
            "for select to authenticated using (true);\n",
        )
        self.assert_fails_with(root, "F2:", "RLS policies or client table grants")
        self.assert_fails_with(root, "F3:")

    def test_22_f2_client_grant_on_group_table_moves_exposure_count_and_trips_f3(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_grant_ack.sql",
            "grant select on public.mls_group_commit_acknowledgements to authenticated;\n",
        )
        self.assert_fails_with(root, "F2:", "RLS policies or client table grants")
        self.assert_fails_with(root, "F3:")

    def test_23_f2_disabling_rls_on_group_table_moves_exposure_count(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_disable_rls.sql",
            "alter table public.mls_conversation_groups disable row level security;\n",
        )
        self.assert_fails_with(root, "F2:", "RLS policies or client table grants")
        self.assert_fails_with(root, "F3:")

    def test_24_f2_proposal_column_or_param_flips_proposal_zero_while_comment_stays_green(self) -> None:
        # Comment-only mention stays completely green.
        clean_root = self.make_tree()
        self.add_migration(
            clean_root,
            "20270118131700_comment_only.sql",
            "-- No proposal table is created here.\n/* proposal queue intentionally absent */\n",
        )
        findings, _ = GATE.evaluate(clean_root)
        self.assertEqual(findings, [])

        # Real proposal identifier (including underscore-prefixed p_proposal) fires F2 and F3!
        dirty_root = self.make_tree()
        self.add_migration(
            dirty_root,
            "20270118131700_proposal_rpc.sql",
            "create function public.submit_mls_item(p_proposal text) returns boolean "
            "language sql security definer set search_path = '' as $$ select true; $$;\n",
        )
        self.assert_fails_with(dirty_root, "F2:", "server-side proposal tables columns or functions")
        self.assert_fails_with(dirty_root, "F3:", "proposal")

    def test_25_f2_seventh_gateway_function_moves_gateway_count_and_trips_f5(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_mls_peek.sql",
            "create function public.peek_mls_group_count() returns bigint "
            "language sql security definer set search_path = '' as $$ "
            "select count(*) from public.mls_conversation_groups; $$;\n",
        )
        self.assert_fails_with(root, "F2:", "winning public functions referencing the three group-lifecycle tables")
        self.assert_fails_with(root, "F5:", "winning gateway functions")

    def test_26_f2_mls_migration_altering_conversation_participants_fails(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_mls_touch_legacy.sql",
            "alter table public.conversation_participants add column mls_leaf_index integer;\n",
        )
        self.assert_fails_with(root, "F2:", "legacy membership mutations")
        self.assert_fails_with(root, "F3:", "mutates legacy membership")

    def test_27_f2_gateway_function_deleting_from_conversation_participants_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root,
            GATE.SQL_HARD,
            "    return next;",
            "    delete from public.conversation_participants where false;\n    return next;",
        )
        self.assert_fails_with(root, "F2:", "legacy membership mutations")
        self.assert_fails_with(root, "F3:")

    def test_28_f2_direct_vs_signal_helper_non_mls_function_distinction(self) -> None:
        # Calling only signal_conversation_participants moves signal_helper_only (F7), NOT the 48 direct-table figure!
        helper_root = self.make_tree()
        self.add_migration(
            helper_root,
            "20270118131700_helper_caller.sql",
            "create function public.notify_legacy_ping(p_cid uuid) returns void "
            "language plpgsql security definer set search_path = '' as $$ "
            "begin perform public.signal_conversation_participants(p_cid); end; $$;\n",
        )
        f_helper, truth_helper = GATE.evaluate(helper_root)
        self.assertEqual(truth_helper["winning non-MLS public functions referencing conversation_participants"], 48)
        self.assertTrue(any("signal_helper_only = 9" in f for f in f_helper), f_helper)

        # An OUT-parameter non-MLS function querying public.conversation_participants directly moves 48 -> 49!
        out_root = self.make_tree()
        self.add_migration(
            out_root,
            "20270118131700_out_param_reader.sql",
            "create function public.count_legacy_members(p_cid uuid, out n bigint) "
            "language plpgsql stable security definer set search_path = '' as $$ "
            "begin select count(*) into n from public.conversation_participants where conversation_id = p_cid; end; $$;\n",
        )
        self.assert_fails_with(out_root, "F2:", "says 48, but the tree measures 49")

    def test_29_f2_non_mls_function_or_edge_fn_touching_group_table_fails(self) -> None:
        sql_root = self.make_tree()
        self.replace_once(
            sql_root,
            GATE.SQL_GRP_STATE,
            "    where c.id = p_group_id and c.kind = 'group';",
            "    left join public.mls_conversation_groups g on g.conversation_id = c.id\n"
            "    where c.id = p_group_id and c.kind = 'group';",
        )
        self.assert_fails_with(sql_root, "F2:", "winning non-MLS functions or Edge Functions")
        self.assert_fails_with(sql_root, "F3:")
        self.assert_fails_with(sql_root, "F5:", "get_group_e2ee_state")

        edge_root = self.make_tree()
        ef = edge_root / GATE.EF_PUSH
        ef.write_text(ef.read_text(encoding="utf-8") + '\nconst _leak = "mls_group_commit_events";\n', encoding="utf-8")
        self.assert_fails_with(edge_root, "F2:", "winning non-MLS functions or Edge Functions")
        self.assert_fails_with(edge_root, "F3:")

    # ── F3: Bidirectional roadmap coupling, legacy policy/ACL/FK/trigger, replay zero, siblings (8) ─

    def test_30_f3_unchecking_p04_011_while_guards_stand_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.ROADMAP, "- [x] **P04-011 [IMPL]**", "- [ ] **P04-011 [IMPL]**")
        self.assert_fails_with(root, "F3:", "unchecked `[ ]`")

    def test_31_f3_roadmap_note_dropping_gate_reference_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.ROADMAP, GATE.GATE, "tools/verify-wrong-name.py")
        self.assert_fails_with(root, "F3:", GATE.GATE)

    def test_32_f3_dropping_conversation_participants_select_policy_fails(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_drop_cp_policy.sql",
            'drop policy "Participants can read the members of their conversations" '
            "on public.conversation_participants;\n",
        )
        self.assert_fails_with(root, "F3:", "SELECT policy")

    def test_33_f3_revoking_authenticated_select_on_conversation_participants_fails(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_revoke_cp.sql",
            "revoke select on public.conversation_participants from authenticated;\n",
        )
        self.assert_fails_with(root, "F3:", "authenticated SELECT was revoked")

    def test_34_f3_trigger_on_conversation_participants_touching_mls_fails(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_cp_trig.sql",
            "create function public.sync_cp_trigger() returns trigger language plpgsql "
            "security definer set search_path = '' as $$ "
            "begin perform 1 from public.mls_devices; return new; end; $$;\n"
            "create trigger cp_mls_hook after insert on public.conversation_participants "
            "for each row execute function public.sync_cp_trigger();\n",
        )
        self.assert_fails_with(root, "F3:", "cp_mls_hook")

    def test_35_f3_post_restore_create_table_flips_replay_zero_and_demands_doc_update(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_reconcile_replay.sql",
            "create table if not exists public.mls_conversation_groups (\n"
            "    conversation_id uuid primary key references public.conversations (id) on delete cascade,\n"
            "    group_id text not null unique,\n"
            "    created_by uuid not null references public.profiles (id) on delete restrict,\n"
            "    leaf_count integer not null default 1,\n"
            "    created_at timestamptz not null default now()\n"
            ");\n",
        )
        self.assert_fails_with(root, "F2:", "post-20270118120000 CREATE TABLE")
        self.assert_fails_with(root, "F3:", "post-20270118120000")

    def test_36_f3_making_welcome_nullable_demands_section4_update(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270201000000_nullable_welcome.sql",
            "alter table public.mls_group_commit_events alter column welcome drop not null;\n",
        )
        self.assert_fails_with(root, "F3:", "welcome shape moved away from §4")

    def test_36b_f3_reinstating_mandatory_nonempty_welcome_demands_section4_update(self) -> None:
        # The other direction: P04-014 dropped `..._welcome_nonempty`, so a later migration that restores it makes
        # §4's "an empty Welcome is now storable" false. Both halves of the claim are guarded.
        root = self.make_tree()
        self.add_migration(
            root,
            "20270201000000_forbid_welcomeless.sql",
            "alter table public.mls_group_commit_events add constraint "
            "mls_group_commit_events_welcome_nonempty check (welcome <> '');\n",
        )
        self.assert_fails_with(root, "F3:", "welcome shape moved away from §4")

    def test_37_f3_closing_open_sibling_p04_014_demands_deferral_update(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.ROADMAP, "- [ ] **P04-014 [IMPL]**", "- [x] **P04-014 [IMPL]**")
        self.assert_fails_with(root, "F3:", "P04-014")

    # ── F4: Schema table, hop table, line-local cite resolution, and source pins (8) ────────────────

    def test_38_f4_schema_table_column_drift_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.DOC, "| 15 | `PRIMARY KEY (id)`", "| 16 | `PRIMARY KEY (id)`")
        self.assert_fails_with(root, "F4:", "cols=16")

    def test_39_f4_schema_table_check_count_drift_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.DOC, "| **6**: `epoch >= 1`", "| **5**: `epoch >= 1`")
        self.assert_fails_with(root, "F4:", "must start with `**6**:`")

    def test_40_f4_hop_table_dropped_token_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(root, GATE.DOC, "`EM026`", "`EM999`")
        self.assert_fails_with(root, "F4:", "hop 5 no longer mentions `EM026`")

    def test_41_f4_hop_source_losing_for_update_lock_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root,
            GATE.SQL_LIFE,
            "      from public.mls_conversation_groups\n     where conversation_id = p_conversation_id\n     for update;",
            "      from public.mls_conversation_groups\n     where conversation_id = p_conversation_id;",
        )
        self.assert_fails_with(root, "F4:", "hop 1 source")

    def test_42_f4_bare_citation_without_same_line_filename_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nNamed earlier `MlsDeviceDirectorySource.kt`\nand bare `:431` here.\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F4:", "bare citation `:431`")

    def test_43_f4_same_line_inherited_bare_citation_stays_green(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nInline check `MlsDeviceDirectorySource.kt:433` and `:449`.\n",
            encoding="utf-8",
        )
        findings, _ = GATE.evaluate(root)
        self.assertEqual(findings, [])

    def test_44_f4_out_of_bounds_citation_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nBad line `SupabaseGroupKeyRemoteDataSource.kt:999`.\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F4:", "outside 1..")

    def test_45_f4_renumbering_page_without_moving_pin_still_fails(self) -> None:
        root = self.make_tree()
        gkey = root / GATE.GKEY_NET
        gkey.write_text("// shifted\n" + gkey.read_text(encoding="utf-8"), encoding="utf-8")
        self.replace_once(
            root, GATE.DOC,
            "`SupabaseGroupKeyRemoteDataSource.kt:16, 28, 33`",
            "`SupabaseGroupKeyRemoteDataSource.kt:17, 29, 34`",
        )
        self.assert_fails_with(root, "F4:", "dropped pinned citation `SupabaseGroupKeyRemoteDataSource.kt:16`")

    # ── F5: Deep structural contracts (9) ────────────────────────────────────────────────────────────

    def test_46_f5_dropping_sequence_unique_constraint_fails(self) -> None:
        # P04-014 replaced `..._group_matches_conversation (conversation_id, group_id, epoch)` with
        # `..._sequence_unique (conversation_id, group_id, commit_seq)`. The live rule is the sequence one, so that
        # is what a mutation has to drop now.
        root = self.make_tree()
        self.add_migration(
            root,
            "20270201000000_drop_uniq.sql",
            "alter table public.mls_group_commit_events "
            "drop constraint mls_group_commit_events_sequence_unique;\n",
        )
        self.assert_fails_with(root, "F5:", "mls_group_commit_events_sequence_unique")

    def test_47_f5_re_adding_sender_user_profile_fk_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root,
            GATE.SQL_HANDOFF,
            "alter table public.mls_group_commit_events\n"
            "    drop constraint if exists mls_group_commit_events_sender_user_id_fkey;",
            "-- drop skipped",
        )
        self.assert_fails_with(root, "F5:", "surviving FKs on `public.mls_group_commit_events`")

    def test_48_f5_granting_handoff_trigger_to_authenticated_fails(self) -> None:
        root = self.make_tree()
        self.add_migration(
            root,
            "20270118131700_expose_handoff.sql",
            "grant execute on function public.handoff_mls_group_creator_before_profile_delete() to authenticated;\n",
        )
        self.assert_fails_with(root, "F5:", "handoff_mls_group_creator_before_profile_delete")

    def test_49_f5_dropping_security_definer_on_gateway_rpc_fails(self) -> None:
        root = self.make_tree()
        # The winning `get_mls_group_commit_events` lives in the P04-014 sequence migration, so that body is the
        # one that has to stay `security definer`; the older redaction file is history.
        path = root / GATE.SQL_SEQUENCE
        path.write_text(path.read_text(encoding="utf-8").replace("security definer", "security invoker"), encoding="utf-8")
        self.assert_fails_with(root, "F5:", "get_mls_group_commit_events")

    def test_50_f5_dropping_per_device_welcome_redaction_fails(self) -> None:
        root = self.make_tree()
        path = root / GATE.SQL_SEQUENCE
        path.write_text(
            path.read_text(encoding="utf-8").replace("e.recipient_device_ids && my_devices", "true"),
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F5:", "per-device Welcome redaction")

    def test_51_f5_scrubbing_welcome_inside_acknowledge_rpc_demands_doc_update(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root,
            GATE.SQL_ACK,
            "    return true;",
            "    update public.mls_group_commit_events set welcome = 'x' where id = p_receipt_id;\n    return true;",
        )
        self.assert_fails_with(root, "F5:", "acknowledge_mls_group_commit")

    def test_52_f5_direct_postgrest_table_read_in_directory_source_fails(self) -> None:
        root = self.make_tree()
        path = root / GATE.DIR_SRC
        path.write_text(
            path.read_text(encoding="utf-8") + '\n// supabase.from("mls_group_commit_events")\n',
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F5:", 'direct PostgREST `.from("mls_group_commit_events")`')

    def test_53_f5_legacy_group_data_source_referencing_mls_rpc_fails(self) -> None:
        root = self.make_tree()
        path = root / GATE.GRP_NET
        path.write_text(
            path.read_text(encoding="utf-8") + '\nprivate const val LEAK = "get_mls_group_commit_events"\n',
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F5:", "SupabaseGroupRemoteDataSource.kt")

    def test_54_f5_removing_restore_dynamic_drop_loop_demands_section5_update(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root,
            GATE.SQL_RESTORE,
            "execute format('drop table if exists public.%I cascade', item.table_name);",
            "null;",
        )
        self.assert_fails_with(root, "F5:", "dynamic MLS function/table drop loops")

    # ── F6: Six negation-aware overreach rules + negated-claim control (7) ──────────────────────────

    def test_55_f6_overreach_claiming_server_stores_proposals_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\nThe Delivery Service queues proposals per epoch.\n", encoding="utf-8")
        self.assert_fails_with(root, "F6:", "server proposal storage/ordering")

    def test_56_f6_overreach_claiming_welcome_scrubbed_after_ack_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\nEach Welcome is deleted after acknowledgement.\n", encoding="utf-8")
        self.assert_fails_with(root, "F6:", "standalone or post-ack scrubbed Welcome storage")

    def test_57_f6_overreach_claiming_welcomeless_commits_accepted_today_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(doc.read_text(encoding="utf-8") + "\nThe commit table accepts welcomeless Remove commits.\n", encoding="utf-8")
        self.assert_fails_with(root, "F6:", "welcomeless commit admission today")

    def test_58_f6_overreach_claiming_separate_ds_sequence_column_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nThe commit table stores a separate DS sequence column.\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F6:", "separate DS sequence / prior-epoch column")

    def test_59_f6_overreach_claiming_mls_hides_membership_from_ds_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nThe commit log hides group membership from the Delivery Service.\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F6:", "metadata hiding from the Delivery Service")

    def test_60_f6_overreach_claiming_fresh_replay_preserves_three_tables_fails(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        doc.write_text(
            doc.read_text(encoding="utf-8") + "\nA clean filename-order replay installs the three group-lifecycle tables.\n",
            encoding="utf-8",
        )
        self.assert_fails_with(root, "F6:", "clean filename-order replay")

    def test_61_f6_negated_forms_of_all_six_overreach_rules_stay_green(self) -> None:
        root = self.make_tree()
        doc = root / GATE.DOC
        negated = (
            "\nThe server never queues proposals for later aggregation.\n"
            "No Welcome lives in a separate mailbox table or is deleted after acknowledgement.\n"
            "The schema never accepts welcomeless Remove commits today.\n"
            "The commit ledger carries no separate DS sequence column.\n"
            "MLS never hides group membership from the Delivery Service.\n"
            "A fresh replay does not preserve the three group-lifecycle tables today.\n"
        )
        doc.write_text(doc.read_text(encoding="utf-8") + negated, encoding="utf-8")
        findings, _ = GATE.evaluate(root)
        self.assertEqual(findings, [])

    # ── F7: Catalog read-back, layer status pegs, and non-claims block (3) ──────────────────────────

    def test_62_f7_contradictory_or_incomplete_live_read_fails(self) -> None:
        root = self.make_tree()
        self.replace_once(
            root, GATE.DOC,
            "Six read-only `select` queries",
            "No live read was executed; six read-only `select` queries",
        )
        self.assert_fails_with(root, "F7:", "simultaneously reports a live read-back")

    def test_63_f7_rust_test_count_and_baseline_unit_test_pegs_enforce_truth(self) -> None:
        cargo_root = self.make_tree()
        self.replace_once(cargo_root, GATE.DOC, "holds **58**", "holds **99**")
        self.assert_fails_with(cargo_root, "F7:", "cargo")

        ut_root = self.make_tree()
        self.replace_once(ut_root, GATE.DOC, "Ran 1189 tests", "Ran 9999 tests")
        self.assert_fails_with(ut_root, "F7:", "Ran 9999 tests")

    def test_64_f7_claiming_device_ran_or_dropping_nonclaim_fails(self) -> None:
        dev_root = self.make_tree()
        self.replace_once(
            dev_root, GATE.DOC,
            "`device`: not run, and blocked on",
            "`device`: ran on 2026-11-17 and passed on",
        )
        self.assert_fails_with(dev_root, "F7:", "device")

        nc_root = self.make_tree()
        self.replace_once(
            nc_root, GATE.DOC,
            "under `P04-015` are closed here.",
            "under the join box are closed here.",
        )
        self.assert_fails_with(nc_root, "F7:", "P04-015")


if __name__ == "__main__":
    unittest.main()
