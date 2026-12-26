"""Mutation suite for tools/verify-mls-staged-commit-credential-and-roster-verification.py."""

from __future__ import annotations

import importlib.util
import io
import os
import shutil
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-staged-commit-credential-and-roster-verification.py"

SPEC = importlib.util.spec_from_file_location("verify_p04_013", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(gate)

COPY_FILES = (
    gate.DOC,
    gate.ROADMAP,
    gate.BASELINE,
    gate.HANDOFF,
    gate.TEST_FILE,
    *gate.RELATED_DOCS,
    gate.KT_COORD,
    gate.KT_LEAF,
    gate.KT_NATIVE,
    gate.KT_OUT,
    gate.KT_DIR,
    gate.KT_LEDGER,
    f"{gate.KT_DEV}/DeviceKeyHistory.kt",
    gate.KT_IN,
    gate.KT_LEAF_TEST,
    gate.KT_CATCH_TEST,
)


class P04013VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        tmp = Path(tempfile.mkdtemp(prefix="p04_013_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)

        for rel in COPY_FILES:
            src = REPO_ROOT / rel
            dst = tmp / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)

        # Stage all native Rust files and SQL migrations via hardlinks (copy-on-write before edit).
        for sub in (gate.NATIVE_DIR, gate.MIG_DIR):
            src_dir = REPO_ROOT / sub
            dst_dir = tmp / sub
            dst_dir.mkdir(parents=True, exist_ok=True)
            for child in sorted(src_dir.iterdir()):
                if child.is_file():
                    os.link(child, dst_dir / child.name)
        return tmp

    def replace_once(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        count = text.count(old)
        self.assertEqual(count, 1, f"expected 1 match for {old!r} in {rel}, found {count}")
        updated = text.replace(old, new, 1)
        # Break hardlink before writing so REPO_ROOT is never touched.
        path.unlink()
        path.write_text(updated, encoding="utf-8")

    def replace_all(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"missing {old!r} in {rel}")
        path.unlink()
        path.write_text(text.replace(old, new), encoding="utf-8")

    def write_rel(self, root: Path, rel: str, content: str) -> None:
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            path.unlink()
        path.write_text(content, encoding="utf-8")

    def assert_fails_with(self, root: Path, token: str) -> list[str]:
        findings, _, _ = gate.verify_repo(root)
        self.assertTrue(
            any(token in f for f in findings),
            f"expected finding containing {token!r}, got {findings}",
        )
        return findings

    def assert_clean(self, root: Path) -> None:
        findings, _, _ = gate.verify_repo(root)
        self.assertEqual(findings, [])

    # --- Control and CLI ---

    def test_01_live_repository_passes_with_zero_findings(self) -> None:
        self.assert_clean(REPO_ROOT)

    def test_02_staged_copy_passes_with_zero_findings(self) -> None:
        self.assert_clean(self.stage_tree())

    def test_03_cli_report_prints_all_ten_keys_and_exits_zero(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(REPO_ROOT), "--report"])
        self.assertEqual(code, 0)
        self.assertEqual(err.getvalue(), "")
        for key in gate.MEASURED_KEYS:
            self.assertIn(f"  {key}=", out.getvalue())

    def test_04_cli_returns_nonzero_when_document_missing(self) -> None:
        root = self.stage_tree()
        (root / gate.DOC).unlink()
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 1)
        self.assertIn("F1: missing document", err.getvalue())

    # --- F1: Document envelope and house layout ---

    def test_05_f1_missing_box_banner_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-013", "**Box:** P04-999")
        self.assert_fails_with(root, "F1: missing '**Box:** P04-013'")

    def test_06_f1_altered_demand_sentence_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "resulting member set client-side before",
            "resulting group list client-side before",
        )
        self.assert_fails_with(root, "F1: verbatim P04-013 demand")

    def test_07_f1_altered_acceptance_clause_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "silently rewrite the cryptographic roster.",
            "quietly change the group roster.",
        )
        self.assert_fails_with(root, "F1: verbatim P04-013 acceptance")

    def test_08_f1_missing_guard_script_reference_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, gate.GATE, "tools/verify-other.py")
        self.assert_fails_with(root, "F1: document must name its guard")

    def test_09_f1_missing_related_authority_doc_reference_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "docs/security/mls-membership-policy-carriers.md",
            "docs/security/other.md",
        )
        self.assert_fails_with(root, "F1: missing related-authority reference")

    def test_10_f1_missing_companion_box_reference_fails(self) -> None:
        root = self.stage_tree()
        self.replace_all(root, gate.DOC, "P04-027", "P04-999")
        self.assert_fails_with(root, "F1: missing companion open-box reference P04-027")

    def test_11_f1_non_contiguous_section_numbering_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 6. Corroboration", "## 8. Corroboration")
        self.assert_fails_with(root, "F1: expected contiguous sections 1..7")

    def test_12_f1_fenced_code_block_rejected(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\n```\nhello\n```\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F1: fenced code block prohibited")

    def test_13_f1_leading_space_backtick_rejected(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\n  `indented`\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F1: leading-space backtick line prohibited")

    def test_14_f1_unbalanced_backtick_rejected(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nBroken `span here.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F1: unbalanced backtick")

    def test_15_f1_overlong_prose_line_rejected(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\n" + ("a" * 119) + ".\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "cols (> 118)")

    def test_16_f1_unfinished_marker_placeholder_rejected(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nLeft as a placeholder note.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F1: unfinished marker")

    # --- F2: MEASURED block parsing and all 10 live source counts ---

    def test_17_f2_trailing_semicolon_on_measured_rejected(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "unit tests invoking recipient commit or Welcome entry points=9",
            "unit tests invoking recipient commit or Welcome entry points=9;",
        )
        self.assert_fails_with(root, "F2: MEASURED: block ends with a trailing semicolon")

    def test_18_f2_non_integer_measured_chunk_rejected(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "peer signature-key-to-fingerprint checks=2",
            "peer signature-key-to-fingerprint checks=none",
        )
        self.assert_fails_with(root, "F2: malformed MEASURED chunk")

    def test_19_f2_overlong_measured_line_rejected(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "  parse_device_binding=10; sender identity fields compared by binding_matches_sender=2;\n"
            "  pre-merge proposal or member inspections on StagedCommit=4;",
            "  parse_device_binding=10; sender identity fields compared by binding_matches_sender=2; "
            "pre-merge proposal or member inspections on StagedCommit=4;",
        )
        self.assert_fails_with(root, "cols (> 104)")

    def test_20_f2_dropping_sender_binding_check_in_rust_changes_count_1(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    if !binding_matches_sender(\n"
            "        &sender_binding,\n"
            "        expected_sender_account_id,\n"
            "        expected_sender_device_id,\n"
            "    ) {\n"
            "        sender_binding.fill(0);\n"
            "        accepted_tag.fill(0);\n"
            "        return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "    }",
            "    if sender_binding.is_empty() {\n"
            "        sender_binding.fill(0);\n"
            "        accepted_tag.fill(0);\n"
            "        return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "    }\n"
            "    let _ = expected_sender_account_id;\n"
            "    let _ = expected_sender_device_id;\n"
            "    // removed",
        )
        self.assert_fails_with(
            root, "MEASURED 'client commit and Welcome sender-binding checks' says 4 but tree measures 3"
        )

    def test_21_f2_dropping_kotlin_sender_binding_check_changes_count_1(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_COORD,
            "                bindingMatchesSender(\n"
            "                    binding = lifecycleResult.senderBinding,\n"
            "                    accountId = event.senderAccountId,\n"
            "                    deviceId = event.senderDeviceId,\n"
            "                )",
            "                lifecycleResult.senderBinding.isNotEmpty()\n"
            "                // removed\n"
            "                // removed\n"
            "                // removed\n"
            "                // removed",
        )
        self.assert_fails_with(
            root, "MEASURED 'client commit and Welcome sender-binding checks' says 4 but tree measures 3"
        )

    def test_22_f2_dropping_parse_device_binding_predicate_changes_count_2(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "        || fingerprint.len() != 71",
            "        // dropped",
        )
        self.assert_fails_with(
            root, "MEASURED 'structural predicates in parse_device_binding' says 10 but tree measures 9"
        )

    def test_23_f2_adding_key_version_check_in_binding_matches_sender_changes_count_3(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "parsed.account_id == account_id.as_bytes() && parsed.device_id == device_id.as_bytes()",
            "parsed.account_id == account_id.as_bytes() && parsed.device_id == device_id.as_bytes() && parsed.key_version == 1",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'sender identity fields compared by binding_matches_sender' says 2 but tree measures 3",
        )

    def test_24_f2_adding_staged_commit_add_proposals_flips_zero_count_4(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    if staged_commit.epoch().as_u64() != accepted_epoch",
            "    if staged_commit.self_removed() || staged_commit.epoch().as_u64() != accepted_epoch",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'pre-merge proposal or member inspections on StagedCommit' says 4 but tree measures 5",
        )

    def test_25_f2_walking_staged_welcome_members_flips_zero_count_4(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "            || staged.members().count()",
            "            || staged.members().any(|_| false) || staged.members().count()",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'pre-merge proposal or member inspections on StagedCommit' says 4 but tree measures 5",
        )

    def test_26_f2_comment_mentioning_staged_commit_add_proposals_stays_ignored(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    if staged_commit.epoch().as_u64() != accepted_epoch",
            "    if /* staged_commit.add_proposals() */ staged_commit.epoch().as_u64() != accepted_epoch",
        )
        self.assert_clean(root)

    def test_27_f2_dropping_recipient_encode_committed_leaf_set_changes_count_5(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    if group_tag != accepted_tag {\n"
            "        sender_binding.fill(0);\n"
            "        group_tag.fill(0);\n"
            "        accepted_tag.fill(0);\n"
            "        return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "    }\n"
            "    let mut committed_leaf_set = encode_committed_leaf_set(&group)?;",
            "    if group_tag != accepted_tag {\n"
            "        sender_binding.fill(0);\n"
            "        group_tag.fill(0);\n"
            "        accepted_tag.fill(0);\n"
            "        return Err(MlsNativeOutgoingError::WrongGroup);\n"
            "    }\n"
            "    let mut committed_leaf_set = vec![1_u8];",
        )
        self.assert_fails_with(
            root, "MEASURED 'recipient encode_committed_leaf_set gates' says 3 but tree measures 2"
        )

    def test_28_f2_adding_peer_fingerprint_call_in_decode_key_packages_flips_zero_count_6(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "            account_id: binding.account_id,",
            "            account_id: { let _ = fingerprint(package.leaf_node().signature_key().as_slice()); binding.account_id },",
        )
        self.assert_fails_with(
            root, "MEASURED 'peer signature-key-to-fingerprint checks' says 2 but tree measures 3"
        )

    def test_29_f2_selecting_binding_signature_in_load_directory_flips_zero_count_6(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_DIR,
            '                        "user_id",',
            '                        "user_id", "binding_signature",',
        )
        self.assert_fails_with(
            root, "MEASURED 'peer signature-key-to-fingerprint checks' says 2 but tree measures 3"
        )

    def test_30_f2_reading_committed_leaf_set_in_join_accepted_event_flips_zero_count_7(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_COORD,
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext MlsAcceptedGroupCommitResult.Skipped",
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext "
            "if (joinedLifecycle?.committedLeafSet != null) "
            "MlsAcceptedGroupCommitResult.Applied(0) else MlsAcceptedGroupCommitResult.Skipped",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'commit-apply or Welcome-join consumers of committedLeafSet' says 0 but tree measures 1",
        )

    def test_31_f2_reading_directory_in_join_accepted_event_flips_zero_count_8(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_COORD,
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext MlsAcceptedGroupCommitResult.Skipped",
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext "
            "if (source.loadConversationDevices(conversationId) is AppResult.Success) "
            "MlsAcceptedGroupCommitResult.Applied(0) else MlsAcceptedGroupCommitResult.Skipped",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'commit-apply or Welcome-join directory or key-history reads' says 0 but tree measures 1",
        )

    def test_32_f2_dropping_validate_committed_leaf_set_history_call_changes_count_9(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.KT_COORD,
            "            val credentialReviewDeviceIds = try {\n"
            "                observeDirectoryKeyHistory(directory)\n"
            "            } catch (cancelled: CancellationException) {\n"
            "                throw cancelled\n"
            "            } catch (_: Throwable) {\n"
            "                return@withLifecycleLock false\n"
            "            }",
            "            val credentialReviewDeviceIds = try {\n"
            "                emptySet<String>()\n"
            "            } catch (cancelled: CancellationException) {\n"
            "                throw cancelled\n"
            "            } catch (_: Throwable) {\n"
            "                return@withLifecycleLock false\n"
            "            }",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'outgoing-only directory and key-history checkpoints' says 2 but tree measures 1",
        )

    def test_33_f2_adding_rust_test_for_process_existing_group_commit_flips_zero_count_10(self) -> None:
        root = self.stage_tree()
        life = (root / gate.RS_LIFE).read_text(encoding="utf-8")
        self.write_rel(
            root,
            gate.RS_LIFE,
            life.rstrip() + "\n    fn helper_call() { let _ = apply_existing_group_commit(todo!()); }\n}\n",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'unit tests invoking recipient commit or Welcome entry points' says 9 but tree measures 10",
        )

    def test_34_f2_adding_kotlin_test_calling_join_group_flips_zero_count_10(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            f"{gate.KT_TEST_E2EE}/ExtraRecipientCommitTest.kt",
            "package x\nclass ExtraRecipientCommitTest { suspend fun t(n: Any) { joinGroup() } }\n",
        )
        self.assert_fails_with(
            root,
            "MEASURED 'unit tests invoking recipient commit or Welcome entry points' says 9 but tree measures 10",
        )

    # --- F3: Bidirectional roadmap checkbox, open siblings, and census ---

    def test_35_f3_ticking_p04_013_while_zeroes_hold_is_refused(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.ROADMAP,
            "- [ ] **P04-013 [IMPL]**",
            "- [x] **P04-013 [IMPL]**",
        )
        self.assert_fails_with(root, "F3: P04-013 is ticked [x] while closing preconditions remain unmet")

    def test_36_f3_marking_p04_013_na_is_refused(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.ROADMAP,
            "- [ ] **P04-013 [IMPL]**",
            "- [~] **P04-013 [IMPL]**",
        )
        self.assert_fails_with(root, "F3: P04-013 cannot be marked [~] N/A")

    def test_37_f3_reverse_direction_fires_when_all_five_zeroes_and_leaf_cap_land(self) -> None:
        root = self.stage_tree()
        # Satisfy all 5 closing zeroes while leaving doc & roadmap open; the 64->150 leaf cap is
        # already met in the real tree (P04-013 item 4).
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    if staged_commit.epoch().as_u64() != accepted_epoch",
            "    if staged_commit.self_removed() || staged_commit.epoch().as_u64() != accepted_epoch",
        )
        self.replace_once(
            root,
            gate.RS_LIFE,
            "            account_id: binding.account_id,",
            "            account_id: { let _ = fingerprint(package.leaf_node().signature_key().as_slice()); binding.account_id },",
        )
        self.replace_once(
            root,
            gate.KT_COORD,
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext MlsAcceptedGroupCommitResult.Skipped",
            "        if (localEpoch == null && !targetedToThisDevice) return@withContext "
            "if (joinedLifecycle?.committedLeafSet != null && "
            "source.loadConversationDevices(conversationId) is AppResult.Success) "
            "MlsAcceptedGroupCommitResult.Applied(0) else MlsAcceptedGroupCommitResult.Skipped",
        )
        self.write_rel(
            root,
            f"{gate.KT_TEST_E2EE}/ClosedPreconditionTest.kt",
            "package x\nclass ClosedPreconditionTest { fun t() { processExistingGroupCommit() } }\n",
        )
        self.assert_fails_with(root, "F3: all five P04-013 closing zeroes are now > 0")

    def test_38_f3_dropping_left_open_on_purpose_in_doc_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "left OPEN on purpose", "measured today")
        self.assert_fails_with(root, "F3: docs/security/mls-staged-commit-credential-and-roster-verification.md dropped 'left OPEN on purpose'")

    def test_39_f3_missing_measured_subbullet_under_p04_013_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.ROADMAP,
            "  * **MEASURED 2026-11-17 — left OPEN on purpose (`[ ]` retained; sender signature",
            "  * Note: sender signature",
        )
        self.assert_fails_with(root, "F3: missing MEASURED sub-bullet directly beneath P04-013")

    def test_40_f3_closing_companion_box_p02_056_triggers_reevaluation(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P02-056", "- [x] **P02-056")
        self.assert_fails_with(root, "F3: companion box P02-056 is now [x]")

    def test_41_f3_p04_census_drift_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 21 | 46 |", "| P04 | 67 | 13 | 54 |")
        self.assert_fails_with(root, "F3: roadmap §1.3 P04 census drifted")

    def test_42_f3_total_census_drift_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.ROADMAP,
            "| **Total** | **819** | 308 | 510 |",
            "| **Total** | **819** | 300 | 518 |",
        )
        self.assert_fails_with(root, "F3: roadmap §1.3 Total census drifted")

    # --- F4: §1 hop table and line-local source-pinned citations ---

    def test_43_f4_dropping_a_hop_row_in_section_1_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "| 6 | in-memory merge | `lifecycle.rs:1451` | `group.merge_staged_commit(&staged_provider, *staged_commit)` applies the new epoch and roster into the in-memory `group` handle and buffers provider writes inside `StagedMlsStorageBackend` | `ProviderUnavailable`; foreign storage is still untouched until hop 8 |\n",
            "",
        )
        self.assert_fails_with(root, "F4: expected 10 hop rows in §1, found 9")

    def test_44_f4_altering_hop_timing_label_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "| 7 | post-merge, pre-flush |", "| 7 | pre-merge |"
        )
        self.assert_fails_with(root, "F4: hop 7 expected timing='post-merge, pre-flush'")

    def test_45_f4_bare_cite_without_same_line_filename_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "at `lifecycle.rs:1269`", "at `:292`")
        self.assert_fails_with(root, "lacks unambiguous line-local file")

    def test_46_f4_out_of_bounds_line_citation_fails(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nSee `operational_policy.rs:9999`.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "out of bounds")

    def test_47_f4_shifting_lifecycle_rs_breaks_pinned_needle(self) -> None:
        root = self.stage_tree()
        src = (root / gate.RS_LIFE).read_text(encoding="utf-8")
        self.write_rel(root, gate.RS_LIFE, "\n\n\n" + src)
        self.assert_fails_with(root, "no longer holds needle")

    # --- F5: Ordered code-path witnesses and winning SQL replay ---

    def test_48_f5_moving_flush_before_encode_committed_leaf_set_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    staged_storage\n"
            "        .flush()\n"
            "        .map_err(|_| MlsNativeOutgoingError::ProviderUnavailable)?;\n"
            "    Ok(encoded)",
            "    let _ = staged_storage;\n    // moved\n    // moved\n    Ok(encoded)",
        )
        self.assert_fails_with(root, "F5: apply_existing_group_commit missing ordered step '.flush()'")

    def test_49_f5_adding_flush_to_already_applied_group_commit_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.RS_LIFE,
            "    committed_leaf_set.fill(0);\n    encoded",
            "    committed_leaf_set.fill(0); group.flush(); encoded",
        )
        self.assert_fails_with(root, "F5: already_applied_group_commit must not flush")

    def test_50_f5_changing_kotlin_max_leaves_projection_cap_fails(self) -> None:
        # P04-013 item 4: the cap was raised to the 150-leaf group ceiling; lowering it again would
        # brick any group grown past it, so the gate must refuse that regression.
        root = self.stage_tree()
        self.replace_once(root, gate.KT_LEAF, "internal const val MAX_LEAVES = 150", "internal const val MAX_LEAVES = 64")
        self.assert_fails_with(root, "F5: MAX_LEAVES projection cap changed")

    def test_51_f5_later_migration_adding_fingerprint_col_to_commit_events_rpc_fails(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            f"{gate.MIG_DIR}/20270118139900_add_sender_fp.sql",
            "create or replace function public.get_mls_group_commit_events(p_conversation_id uuid)\n"
            "returns table (receipt_id uuid, signing_key_fingerprint text)\n"
            "language plpgsql as $$ begin return; end; $$;\n",
        )
        self.assert_fails_with(root, "F5: public.get_mls_group_commit_events return columns drifted")

    def test_52_f5_dropping_accept_mls_group_commit_in_later_migration_fails(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            f"{gate.MIG_DIR}/20270118139901_drop_accept.sql",
            "drop function if exists public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[]);\n",
        )
        self.assert_fails_with(root, "F5: winning public.accept_mls_group_commit missing")

    def test_53_f5_publish_mls_key_package_inspecting_fingerprint_fails(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            f"{gate.MIG_DIR}/20270118139902_pub_check.sql",
            "create or replace function public.publish_mls_key_package(p_device_id text)\n"
            "returns uuid language plpgsql as $$ begin perform signing_key_fingerprint from public.mls_devices; return null; end; $$;\n",
        )
        self.assert_fails_with(root, "F5: publish_mls_key_package now references key/signature/fingerprint")

    def test_54_f5_removing_register_mls_device_no_ed25519_comment_fails(self) -> None:
        root = self.stage_tree()
        self.write_rel(
            root,
            f"{gate.MIG_DIR}/20270118139903_reword_comment.sql",
            "comment on function public.register_mls_device(text, integer, text, text, text, text, text, text) is 'Registers a device.';\n",
        )
        self.assert_fails_with(root, "F5: winning register_mls_device comment no longer carries quoted sentence")

    # --- F6: Bidirectional negation-aware overreach lint ---

    def test_55_f6_claiming_p04_013_is_closed_fails(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nTherefore P04-013 is satisfied today.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F6 (box-closed-or-satisfied)")

    def test_56_f6_claiming_server_verifies_ed25519_signatures_fails(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nThe server verifies Ed25519 signatures on upload.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F6 (server-verifies-ed25519-or-keypackage)")

    def test_57_f6_claiming_client_verifies_peer_fingerprint_binding_fails(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nThe client already verifies peer signature-key-to-fingerprint equality.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F6 (client-verifies-peer-fingerprint-binding)")

    def test_58_f6_claiming_commit_apply_checks_roster_against_directory_fails(self) -> None:
        root = self.stage_tree()
        doc = (root / gate.DOC).read_text(encoding="utf-8") + "\nEvery commit apply verifies the resulting roster against the device directory.\n"
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F6 (inbound-checks-directory-before-merge)")

    def test_59_f6_claiming_passive_server_forges_honest_member_signature_fails(self) -> None:
        root = self.stage_tree()
        doc = (
            (root / gate.DOC).read_text(encoding="utf-8")
            + "\nThe Delivery Service can forge a valid Ed25519 signature for an existing honest leaf.\n"
        )
        self.write_rel(root, gate.DOC, doc)
        self.assert_fails_with(root, "F6 (server-forges-honest-member-commit-signature)")

    def test_60_f6_negated_sentences_using_same_vocabulary_stay_green(self) -> None:
        root = self.stage_tree()
        doc = (
            (root / gate.DOC).read_text(encoding="utf-8")
            + "\nThe server never verifies Ed25519 signatures, the client does not verify peer\n"
            "signature-key-to-fingerprint equality, and commit apply never checks the resulting\n"
            "roster against the device directory.\n"
        )
        self.write_rel(root, gate.DOC, doc)
        self.assert_clean(root)

    # --- F7: §6 live catalog read-back, §7 layer verdicts, and baseline wiring ---

    def test_61_f7_dropping_select_only_or_project_ref_in_section_6_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "Three `select`-only catalog queries", "Three catalog queries")
        self.assert_fails_with(root, "F7: §6 must state `select`-only")

    def test_62_f7_mutating_audit_398_quote_in_handoff_breaks_cross_check(self) -> None:
        root = self.stage_tree()
        self.replace_all(
            root,
            gate.HANDOFF,
            "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)",
            "TOTAL 583 tests 1 failed 0 errors 0 skipped (76 classes)",
        )
        self.assert_fails_with(root, "F7: quoted AUDIT-398 summary missing")

    def test_63_f7_adding_rust_unit_test_drifts_cargo_layer_count(self) -> None:
        root = self.stage_tree()
        life = (root / gate.RS_LIFE).read_text(encoding="utf-8")
        self.write_rel(
            root,
            gate.RS_LIFE,
            life.rstrip() + "\n    #[test]\n    fn extra_pure_test() { assert_eq!(1, 1); }\n}\n",
        )
        self.assert_fails_with(root, "F7: §7 missing or invalid `cargo` layer verdict")

    def test_64_f7_removing_gate_row_from_baseline_fails(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.BASELINE,
            f"| `python3 {gate.GATE}` | 0 |",
            "| `python3 tools/verify-other-gate.py` | 0 |",
        )
        self.assert_fails_with(root, f"F7: {gate.BASELINE} missing table row for {gate.GATE}")


if __name__ == "__main__":
    unittest.main()
