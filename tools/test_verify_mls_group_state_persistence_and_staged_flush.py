"""Mutation cases for the P04-007 gate (group state, the proposal queue, and the staged flush).

Same discipline as the P04-006 case file, with one extra obligation because this box stays **open**: the
gate must challenge a tick that appears without the code having earned it, and it must challenge the page
and the roadmap *together* when a future flush transaction flips the two measured zeroes.

  * break a guard in a copy of the tree and expect the page (and possibly the tick) to be challenged (F2, F3, F4);
  * edit only the page and expect the stale figure, the missing clause, or the overreach to be named (F1, F2, F5, F6, F7);
  * turn a measured *absence* into a presence and expect both sides to move: wrap the flush in the existing
    `writeWithinTransaction` idiom in the bridge, and every open-worded sentence becomes a finding.

The witnesses at the end matter as much as the reds: an honest re-wording, a test added to the crate (which moves
the cargo census and therefore the page's peg), and a primitives call that mentions `transactions.write` in a
comment must all leave the gate green on the copied page as written. A check that fires on those is not measuring
the tree.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-group-state-persistence-and-staged-flush.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_group_state_persistence_and_staged_flush", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (guard.DOC, guard.ROADMAP, guard.STORAGE, guard.RECEIVE, guard.LIFECYCLE, guard.SEND,
           guard.ATOMIC, guard.PRIMITIVES, guard.GSTATE, guard.ASTORE, guard.JOURNAL, guard.JSTORE,
           guard.LOCALTX, guard.BRIDGE, guard.A_STORE_TEST, guard.BASELINE)
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-staged-flush-"))
    for rel in SOURCES:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / "native/mls-core/src/lib.rs").parent.mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / "native/mls-core/src").glob("*.rs")):
        shutil.copy2(extra, root / "native/mls-core/src" / extra.name)
    STAGED.append(root)
    return root


def _write(root: Path, rel: str, text: str) -> Path:
    (root / rel).write_text(text, encoding="utf-8")
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:70]!r}"
    return _write(root, rel, text.replace(old, new, 1))


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:70]!r}"
    return _write(root, rel, text.replace(old, new))


def replace_line(root: Path, rel: str, marker: str, new: str) -> Path:
    lines = (root / rel).read_text(encoding="utf-8").split("\n")
    hits = [n for n, line in enumerate(lines) if marker in line]
    assert len(hits) == 1, f"marker {marker!r} matches {len(hits)} lines in {rel}"
    lines[hits[0]] = new
    return _write(root, rel, "\n".join(lines))


def insert_after(root: Path, rel: str, marker: str, new: str) -> Path:
    lines = (root / rel).read_text(encoding="utf-8").split("\n")
    hits = [n for n, line in enumerate(lines) if marker in line]
    assert len(hits) == 1, f"marker {marker!r} matches {len(hits)} lines in {rel}"
    lines.insert(hits[0] + 1, new)
    return _write(root, rel, "\n".join(lines))


def doc_edit(root: Path, old: str, new: str) -> Path:
    return edit(root, guard.DOC, old, new)


def keys(root: Path = ROOT) -> dict[str, int]:
    return guard.measured(root)


def fnd(root: Path) -> list[str]:
    return guard.findings(root)


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- baseline --------------------------------------------------------------------------------------------

    def test_the_real_page_passes_the_real_gate(self) -> None:
        self.assertEqual([], fnd(ROOT))

    def test_measured_values_are_the_nine_the_page_prints(self) -> None:
        got = keys()
        self.assertEqual([7, 38, 18, 5, 6, 4, 2, 0, 0], [got[k] for k in guard.MEASURED_KEYS])

    def test_the_gate_and_the_page_use_the_same_keys(self) -> None:
        raw = (ROOT / guard.DOC).read_text(encoding="utf-8")
        stated = guard.parse_measured(raw)
        self.assertIsNotNone(stated)
        self.assertEqual(set(guard.MEASURED_KEYS), set(stated or {}))

    # ---- F1: the page's own clauses ---------------------------------------------------------------------------

    def test_closing_the_wording_is_a_finding_while_the_zeros_hold(self) -> None:
        root = stage()
        doc_edit(root, "left open on purpose on 2026-11-17; this page does not tick it.",
                 "closed by measurement on 2026-11-17 as the accepted design.")
        self.assertTrue(any("F1" in f and ("closed" in f or "left open" in f) for f in fnd(root)),
                        fnd(root))

    def test_dropping_the_staged_view_clause_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "behaves like a transaction *while it is in memory*", "reads and writes the rows")
        self.assertTrue(any("F1" in f and "staged view" in f for f in fnd(root)), fnd(root))

    def test_dropping_the_what_closes_the_box_paragraph_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        start = text.index("**What closes the box.**")
        end = text.index("## 6.")
        _write(root, guard.DOC, text[:start] + text[end:])
        self.assertTrue(any("F1" in f and "one measured fact" in f for f in fnd(root)), fnd(root))

    def test_every_borrowed_source_must_be_cited(self) -> None:
        root = stage()
        doc_edit(root, "core/database/LocalTransactions.kt:13-36`,", "core/database/TxContract.kt:13-36`,")
        self.assertTrue(any("F1" in f and "LocalTransactions.kt" in f for f in fnd(root)), fnd(root))

    # ---- F2: stale figures -------------------------------------------------------------------------------------

    def test_a_batch_the_binding_cannot_reach_is_a_finding(self) -> None:
        # The seam that a green gate hid once already: Rust hands the flush to the generic `commit_batch`; the
        # foreign callback trait and generated Kotlin binding have no batch method, so the adapter inherits the
        # replay default and the flush still commits per record. The page's marker records that known defect.
        root = stage()
        doc = root / guard.DOC
        text = doc.read_text(encoding="utf-8")
        self.assertIn(guard.BINDING_MISSING_MARK, text)
        _write(root, guard.DOC, text.replace(guard.BINDING_MISSING_MARK, "a stale binding"))
        self.assertTrue(any("F4" in f and "commitBatch" in f for f in fnd(root)), fnd(root))

    def test_foreign_uniffi_trait_cannot_gain_a_default_batch_body(self) -> None:
        root = stage()
        path = root / guard.STORAGE
        text = path.read_text(encoding="utf-8")
        marker = "\n}\n\n/// Adapts the UniFFI trait object to the generic OpenMLS provider backend."
        self.assertIn(marker, text)
        invalid_method = (
            "\n    fn commit_batch(\n"
            "        &self,\n"
            "        _mutations: Vec<StorageMutation>,\n"
            "    ) -> Result<StorageBatchOutcome, MlsStorageBridgeError> {\n"
            "        Ok(StorageBatchOutcome::Replayed)\n"
            "    }\n"
        )
        _write(root, guard.STORAGE, text.replace(marker, invalid_method + marker, 1))
        self.assertTrue(any("foreign callback surface" in f and "default bodies" in f for f in fnd(root)), fnd(root))

    def test_the_live_binding_is_checked_not_assumed(self) -> None:
        # If the binding is ever regenerated the gate must say so, because the page's claim would then be stale.
        binding = (ROOT / guard.BINDING).read_text(encoding="utf-8")
        degraded = guard.BINDING_READY not in binding
        marker_on_page = guard.BINDING_MISSING_MARK in " ".join(
            (ROOT / guard.DOC).read_text(encoding="utf-8").split()
        )
        self.assertEqual(degraded, marker_on_page, "the page and the generated binding disagree")

    def test_a_stale_trait_arity_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "durable storage=7;", "durable storage=6;")
        self.assertTrue(any("F2" in f and "storage trait" in f for f in fnd(root)), fnd(root))

    def test_a_stale_mutation_call_count_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "provider implementation=38;", "provider implementation=36;")
        self.assertTrue(any("F2" in f and "38" in f for f in fnd(root)), fnd(root))

    def test_a_stale_part_count_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "one Room transaction=4;", "one Room transaction=3;")
        self.assertTrue(any("F2" in f and "receive commit" in f for f in fnd(root)), fnd(root))

    def test_a_zero_recorded_as_one_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "wrapped around one staged flush=0;", "wrapped around one staged flush=1;")
        self.assertTrue(any("F2" in f and "staged flush" in f for f in fnd(root)), fnd(root))

    def test_a_non_numeric_measured_chunk_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "begin-transaction tokens in the four files a flush crosses=0",
                 "begin-transaction tokens in the four files a flush crosses=none")
        self.assertTrue(any("F2" in f and "parsable" in f for f in fnd(root)), fnd(root))

    def test_dropping_the_measured_line_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        start = text.index("MEASURED:")
        end = text.index("\n\n", start)
        _write(root, guard.DOC, text[:start] + text[end + 2:])
        self.assertTrue(any("F2" in f and "MEASURED" in f for f in fnd(root)), fnd(root))

    # ---- F3: the tick and the code must agree -------------------------------------------------------------------

    def test_a_tick_without_a_wrapped_flush_is_a_finding(self) -> None:
        root = stage()
        replace_line(root, guard.ROADMAP, "**P04-007 [IMPL]**",
                     "- [x] **P04-007 [IMPL]** Persist group state, pending proposals, and staged commits "
                     "through the encrypted MLS storage provider. **Acceptance:** state and consumed-proposal "
                     "markers commit atomically.")
        # The Kotlin `applyBatch` definition is not reachable from the current six-callback UniFFI bridge.
        # A checked-in function body is not atomic host acceptance, so ticking P04-007 must fail.
        self.assertTrue(any("F3" in f and "per key" in f for f in fnd(root)), fnd(root))

    def test_wrap_token_moves_the_counts_and_finds_the_stale_page(self) -> None:
        root = stage()
        insert_after(root, guard.BRIDGE, "    override fun delete(label: ByteArray, key: ByteArray) {",
                     "        database.withWriteTransaction { }")
        got = keys(root)
        # The reachable bridge transaction changes the measured count from 0 to 1; the page must not be able to
        # retain its old zero. A transaction in the bridge is a meaningful boundary only if an actual batch
        # callback can reach it, which the separate F4 binding checks continue to enforce.
        self.assertEqual(1, got[guard.MEASURED_KEYS[7]])
        self.assertTrue(any("F2" in f and "wrapped" in f for f in fnd(root)), fnd(root))

    def test_missing_checkbox_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.ROADMAP).read_text(encoding="utf-8")
        _write(root, guard.ROADMAP, text.replace("**P04-007 [IMPL]**", "**P04-0NN [IMPL]**"))
        self.assertTrue(any("F3" in f and "neither open nor closed" in f for f in fnd(root)), fnd(root))

    # ---- F4: structural facts and absences ----------------------------------------------------------------------

    def test_a_host_call_back_in_the_flush_loop_is_a_finding(self) -> None:
        # The flush used to issue one host call per key; that is what the batch replaced. A host call reappearing
        # inside it is the regression, so the mutation adds one rather than expecting one to be there.
        root = stage()
        text = (root / guard.RECEIVE).read_text(encoding="utf-8")
        needle = "        let _outcome = self.host.commit_batch(&mutations)?;"
        self.assertIn(needle, text)
        _write(root, guard.RECEIVE, text.replace(
            needle,
            "        self.host.delete(&label, &key)?;\n" + needle, 1))
        self.assertTrue(any("F4" in f and "flush" in f for f in fnd(root)), fnd(root))

    def test_losing_the_in_progress_fence_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "fence_marker(1, &staged.storage.post_digest())",
             "staged.post_marker.clone()")
        self.assertTrue(any("F4" in f and "in-progress fence" in f for f in fnd(root)), fnd(root))

    def test_losing_the_bootstrap_guard_comment_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.LIFECYCLE, "// epoch-0 bootstrap, but never flush a group that contains an unaccepted Add commit.",
             "// epoch-0 bootstrap.")
        self.assertTrue(any("F4" in f and "bootstrap" in f for f in fnd(root)), fnd(root))

    def test_swap_of_the_remove_order_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.STORAGE).read_text(encoding="utf-8")
        old = ("        self.delete_list::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &queue_key, &queue_value)?;\n"
               "        let proposal_key = serde_json::to_vec(&(group_id, proposal_ref))?;\n"
               "        self.delete::<CURRENT_VERSION>(QUEUED_PROPOSAL_LABEL, &proposal_key)")
        self.assertIn(old, text)
        swapped = ("        let proposal_key = serde_json::to_vec(&(group_id, proposal_ref))?;\n"
                   "        self.delete::<CURRENT_VERSION>(QUEUED_PROPOSAL_LABEL, &proposal_key)?;\n"
                   "        self.delete_list::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &queue_key, &queue_value)")
        _write(root, guard.STORAGE, text.replace(old, swapped, 1))
        self.assertTrue(any("F4" in f and "remove_proposal" in f for f in fnd(root)), fnd(root))

    def test_losing_the_missing_value_refusal_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.STORAGE, ".ok_or(MlsStorageError::<B::Error>::MissingRequiredValue)?;",
             ".unwrap_or_default();")
        self.assertTrue(any("F4" in f and "queued_proposals" in f for f in fnd(root)), fnd(root))

    def test_a_nested_tx_in_the_store_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ASTORE, "This class never opens another transaction: group state uses the transaction-aware",
             "This class retries with its own transaction when the state write is refused; group state uses")
        self.assertTrue(any("F4" in f and "never opens another transaction" in f for f in fnd(root)), fnd(root))

    def test_losing_the_nested_tx_assertion_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.A_STORE_TEST, ", \"the group-state writer must not open a nested transaction\"", "")
        self.assertTrue(any("F4" in f and "nested-transaction test" in f for f in fnd(root)), fnd(root))

    def test_a_journal_transaction_of_its_own_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.JSTORE, "internal class RoomMlsCommitJournalStore(",
             "internal class RoomMlsCommitJournalStoreX(\n    private var unused: usize = 0,")
        text = (root / guard.JSTORE).read_text(encoding="utf-8")
        _write(root, guard.JSTORE, text + "\n// transactions.write { }\n")  # comment only — witness below
        # The comment form must NOT fire; a real call must.
        self.assertEqual([], [f for f in fnd(root) if "RoomMlsCommitJournalStore" in f])
        text = (root / guard.JSTORE).read_text(encoding="utf-8")
        _write(root, guard.JSTORE, text.replace("// transactions.write { }", "transactions.write { }"))
        self.assertTrue(any("F4" in f and "RoomMlsCommitJournalStore" in f for f in fnd(root)), fnd(root))

    def test_a_sixth_part_in_the_receive_commit_moves_the_count(self) -> None:
        root = stage()
        body_marker = "deleteJournalOrAbort(journalStore, key)"
        # commitInsideAdmission deletes with `key` — add a fourth part beside the journal removal.
        edit(root, guard.ATOMIC, "                journalKey?.let { key ->",
             "                writeOrAbort(MlsAtomicCommitPart.Outbox) { store.writeDedupeMarker(request.dedupeMarker) }\n"
             "                journalKey?.let { key ->")
        got = keys(root)
        self.assertEqual(5, got[guard.MEASURED_KEYS[5]])
        self.assertTrue(body_marker in (root / guard.ATOMIC).read_text(encoding="utf-8"))
        self.assertTrue(any("F2" in f and "receive commit" in f for f in fnd(root)), fnd(root))

    def test_moving_the_fence_token_into_the_flush_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "    pub(crate) fn flush(&self) -> Result<(), crate::storage::MlsStorageBridgeError> {",
             "    pub(crate) fn flush(&self) -> Result<(), crate::storage::MlsStorageBridgeError> {\n"
             "        let _guard = database.withWriteTransaction;")
        got = keys(root)
        self.assertGreater(got[guard.MEASURED_KEYS[7]], 0)
        self.assertTrue(any("F4" in f and "transaction-shaped" in f for f in fnd(root)), fnd(root))

    def test_unproven_prestate_cannot_be_turned_into_rollback(self) -> None:
        root = stage()
        edit(root, guard.JOURNAL,
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPreStateUnproven)",
             "MlsRecoveryOutcome.RolledBack(key)")
        self.assertTrue(any("F4" in f and "unproven PREPARED pre-state" in f for f in fnd(root)), fnd(root))

    def test_unproven_prestate_cannot_delete_then_still_claim_to_block(self) -> None:
        root = stage()
        edit(root, guard.JOURNAL,
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPreStateUnproven)",
             "{ journal.delete(key); MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPreStateUnproven) }")
        self.assertTrue(any("F4" in f and "unproven PREPARED pre-state" in f for f in fnd(root)), fnd(root))

    def test_unproven_poststate_cannot_be_declared_recovered(self) -> None:
        root = stage()
        edit(root, guard.JOURNAL,
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven)",
             "MlsRecoveryOutcome.Recovered(key)")
        self.assertTrue(any("F4" in f and "unproven post-state" in f for f in fnd(root)), fnd(root))

    def test_unproven_poststate_cannot_repair_then_claim_to_block(self) -> None:
        root = stage()
        edit(root, guard.JOURNAL,
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven)",
             "{ atomicCommit.commitProviderBackedReceive(request, key); "
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven) }")
        self.assertTrue(any("F4" in f and "unproven post-state" in f for f in fnd(root)), fnd(root))

    def test_unproven_poststate_cannot_delete_then_claim_to_block(self) -> None:
        root = stage()
        edit(root, guard.JOURNAL,
             "MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven)",
             "{ journal.delete(key); MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven) }")
        self.assertTrue(any("F4" in f and "unproven post-state" in f for f in fnd(root)), fnd(root))

    # ---- F5: overreach on the page ------------------------------------------------------------------------------

    def test_calling_the_flush_atomic_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "the durable step is two\nfence writes plus two host calls per dirty key",
                 "the durable step makes the flush atomic for every\ndirty key")
        self.assertTrue(any("F5" in f and "atomic" in f for f in fnd(root)), fnd(root))

    def test_an_honest_rewording_stays_green(self) -> None:
        root = stage()
        doc_edit(root, "the durable step is two\nfence writes plus two host calls per dirty key",
                 "the durable step is measured as two\nfence writes plus two host calls per dirty key")
        self.assertEqual([], fnd(root))

    def test_giving_the_bridge_a_wrapping_claim_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "with no ambient transaction around the caller's sequence.",
                 "The bridge wraps the sequence in a transaction.")
        self.assertTrue(any("F5" in f and "bridge" in f for f in fnd(root)), fnd(root))

    def test_receive_prepare_must_pass_its_reservation_flag(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "self.with_prepare_reservation(", "self.other_prepare(")
        self.assertTrue(any("receive prepare must pass the reservation flag" in x for x in fnd(root)), fnd(root))

    def test_receive_pre_fence_callback_must_arm_first(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "*write_started = true;", "*write_started = false;")
        self.assertTrue(any("receive pre-fence write must arm before" in x for x in fnd(root)), fnd(root))

    def test_receive_prepare_must_retain_reservation_after_uncertain_write(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "result.is_err() && claimed_group && !pre_fence_write_started",
             "result.is_err() && claimed_group")
        self.assertTrue(any("uncertain pre-fence write must retain" in x for x in fnd(root)), fnd(root))

    def test_outgoing_prepare_must_pass_its_reservation_flag(self) -> None:
        root = stage()
        edit(root, guard.SEND, "self.with_prepare_reservation(", "self.other_prepare(")
        self.assertTrue(any("outgoing prepare must pass the reservation flag" in x for x in fnd(root)), fnd(root))

    def test_outgoing_pre_fence_callback_must_arm_first(self) -> None:
        root = stage()
        edit(root, guard.SEND, "*write_started = true;", "*write_started = false;")
        self.assertTrue(any("outgoing pre-fence write must arm before" in x for x in fnd(root)), fnd(root))

    def test_outgoing_prepare_must_retain_reservation_after_uncertain_write(self) -> None:
        root = stage()
        edit(root, guard.SEND, "result.is_err() && claimed_group && !pre_fence_write_started",
             "result.is_err() && claimed_group")
        self.assertTrue(any("outgoing uncertain pre-fence write must retain" in x for x in fnd(root)), fnd(root))

    def test_claiming_a_rollback_for_a_torn_flush_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "When a partial flush exposes the in-progress marker, the journal remains blocked;",
                 "A partial flush is automatically rolled back now. The journal row remains blocked;")
        # The finding text truncates its quote at 110 chars, so assert the rule, not the substring.
        self.assertTrue(any("F5" in f for f in fnd(root)), fnd(root))

    def test_a_paraphrased_rollback_claim_is_a_finding(self) -> None:
        root = stage()
        # A rollback claim in its own short sentence must be rejected, regardless of the page's
        # separate fail-closed descriptions of pre-state and partial-flush outcomes.
        doc_edit(root, "is the flush's transactional substitute.",
                 "is the flush's rollback mechanism: a failed flush is rolled back and retried.")
        self.assertTrue(any("F5" in f and "rolled back" in f for f in fnd(root)), fnd(root))

    def test_giving_the_journal_a_state_snapshot_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "never stores state: its payload is \"enough to repair\napplication rows, but not enough "
                       "to decrypt a message\", and it \"never creates or writes a second MLS\nstate snapshot\"",
                 "stores the group state: its payload is a second\nstate snapshot")
        self.assertTrue(any("F5" in f and "snapshot" in f for f in fnd(root)), fnd(root))

    # ---- F6: the prose part-counts ride on the coordinator ------------------------------------------------------

    def test_prose_four_when_the_coordinator_says_five_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ATOMIC, "                journalKey?.let { key ->",
             "                writeOrAbort(MlsAtomicCommitPart.Outbox) { store.writeDedupeMarker(request.dedupeMarker) }\n"
             "                journalKey?.let { key ->")
        self.assertTrue(any("F6" in f and "receive commit" in f for f in fnd(root)), fnd(root))

    def test_outgoing_prose_number_tracks_writeOutboxOrAbort(self) -> None:
        root = stage()
        edit(root, guard.ATOMIC, "                                writeOutboxOrAbort(writer, prepared)",
             "                                writeOutboxOrAbort(writer, prepared)\n"
             "                                writeOutboxOrAbort(writer, prepared)")
        self.assertTrue(any("F6" in f and "outgoing commit" in f for f in fnd(root)), fnd(root))

    # ---- F7: read-from-tree, verdicts, cargo peg, baseline tie ---------------------------------------------------

    def test_dropping_the_read_from_tree_admission_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Read from the tree.** Every figure here is a checkout fact. No live database read was made for this\nbox, and none could stand in for it: the box is about the client's Room store and the native buffer in\nfront of it, and a `select`-only catalog sees neither.",
                 "**Read from the tree.** Every figure here is a checkout fact.")
        self.assertTrue(any("F7" in f and "live read" in f for f in fnd(root)), fnd(root))

    def test_an_unverdict_layer_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`probe`: present, not run — ", "`probeX`: present, not run — ")
        self.assertTrue(any("F7" in f and "probe" in f for f in fnd(root)), fnd(root))

    def test_a_cargo_failure_without_a_date_or_count_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "FAILED 2026-11-17 (1 error)", "FAILED")
        self.assertTrue(any("F7" in f and "failure is not dated and counted" in f for f in fnd(root)), fnd(root))

    def test_a_moved_test_census_moves_the_page_or_fails(self) -> None:
        root = stage()
        librs = root / "native/mls-core/src/lib.rs"
        text = librs.read_text(encoding="utf-8")
        _write(root, "native/mls-core/src/lib.rs",
               text.replace("mod tests {", "mod tests {\n        #[test]\n        fn flush_wrap_never_opens_a_tx() { }", 1))
        self.assertTrue(any("F7" in f and "census" in f for f in fnd(root)), fnd(root))

    def test_a_run_count_the_baseline_never_records_is_a_finding(self) -> None:
        # The baseline's discover row is a chain — `**998 tests** (measured …; 946, 907, …)` — and this page
        # quotes the run it was written against. A later box closure moving the row's newest number must not
        # force this box's dated quote to be rewritten; inventing a count is the thing to refuse.
        root = stage()
        doc_edit(root, "`Ran 946 tests`, OK", "`Ran 1234 tests`, OK")
        self.assertTrue(any("F7" in f and "does not record as a run" in f for f in fnd(root)), fnd(root))

    def test_the_newest_baseline_run_moving_leaves_this_page_green(self) -> None:
        root = stage()
        text = (root / guard.BASELINE).read_text(encoding="utf-8")
        m = re.search(r"\*\*(\d+) tests\*\* \(measured", text)
        assert m
        _write(root, guard.BASELINE, text.replace(m.group(0), "**9999 tests** (measured", 1))
        self.assertEqual([], fnd(root))


if __name__ == "__main__":
    unittest.main()
