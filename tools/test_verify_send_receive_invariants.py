"""Mutation cases for the send/receive invariant guard (P03-056).

The box's acceptance is a prohibition — an unknown RPC result must not become permission to serialize new
ciphertext — so a guard that only proves the *documentation* exists would be decoration. Every case below
edits a copy of the real tree and re-runs the guard, which proves two things at once: each rule fires on the
code shape it describes, and the shipped tree is not passing by accident.

The case that matters most is `test_c2_a_real_call_fires_while_the_shipped_comment_does_not`. The guard has
to tell "the file documents the recovery route" from "the file takes the recovery route", because the
shipped code carries `prepareAndCommit(existingEnvelope)` inside `submit` as a *comment* (:1025). A rule that
could not make that distinction would have condemned correct code — the exact failure this session has
already paid for once with an over-strict adjacency rule.
"""

from __future__ import annotations

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-send-receive-invariants.py")
SPEC = importlib.util.spec_from_file_location("verify_send_receive_invariants", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)

ROOT = Path(__file__).resolve().parents[1]
ADR = verifier.ADR
SENDER = verifier.SENDER
COORD = verifier.COORDINATOR

#: Unique in the shipped file (measured), so a mutation cannot silently hit the wrong occurrence.
STALL_RETURN = "return !hasUnresolvedRejectedCandidate"


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        shutil.copytree(ROOT / "core/data/src/commonMain", self.root / "core/data/src/commonMain")
        (self.root / "docs/adr").mkdir(parents=True)
        shutil.copyfile(ROOT / ADR, self.root / ADR)

    def mutate(self, rel: str, old: str, new: str, count: int = 1) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertEqual(count, text.count(old), f"mutation target appeared {text.count(old)}x in {rel}")
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def errors(self) -> list[str]:
        return verifier.check(self.root)[0]

    def fired(self, prefix: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(prefix)]

    # ---- the tree as shipped -------------------------------------------------------------

    def test_shipped_tree_passes(self):
        self.assertEqual([], self.errors(), "\n".join(self.errors()))

    def test_measured_numbers_are_reported_not_assumed(self):
        _, notes = verifier.check(self.root)
        joined = "\n".join(notes)
        self.assertIn("16 rejection paths", joined)
        self.assertIn("10 `ConfirmationUnknown` refusals", joined)

    def test_c0_a_missing_file_is_a_finding_not_a_pass(self):
        (self.root / SENDER).unlink()
        found = self.fired("C0")
        self.assertEqual(1, len(found), found)
        self.assertIn("cannot be checked", found[0])

    # ---- C1: the documentation has to keep saying it --------------------------------------

    def test_c1_dropping_the_section_is_a_finding(self):
        self.mutate(ADR, verifier.SECTION, "### 2.3.2 Message flow notes")
        found = self.fired("C1")
        self.assertTrue(any("lost its §2.3.2 heading" in e for e in found), found)

    def test_c1_losing_one_claim_out_of_eight_is_enough(self):
        self.mutate(
            ADR,
            "- **An unknown RPC result is not permission to serialize new ciphertext.**",
            "- **An unknown RPC result is handled with care.**",
        )
        found = self.fired("C1")
        self.assertEqual(1, len(found), found)
        self.assertIn("not permission to serialize", found[0])

    def test_c1_an_uncited_section_cannot_be_checked(self):
        self.mutate(ADR, "`MlsOutgoingMessageSender.kt:309-330`", "`the sender`")
        found = self.fired("C1")
        self.assertTrue(any("no longer cites" in e for e in found), found)

    def test_c1_stale_outcome_line_range_is_a_finding(self):
        self.mutate(ADR, "`MlsOutgoingMessageSender.kt:309-330`", "`MlsOutgoingMessageSender.kt:204-212`")
        self.assertTrue(any("does not span" in e for e in self.fired("C1")))

    def test_c1_outcome_source_shift_requires_citation_update(self):
        self.mutate(SENDER, "internal sealed interface MlsOutgoingCommitResult {", "\ninternal sealed interface MlsOutgoingCommitResult {")
        self.assertTrue(any("does not span" in e for e in self.fired("C1")))

    def test_c1_an_overbroad_outcome_range_does_not_hide_drift(self):
        self.mutate(ADR, "`MlsOutgoingMessageSender.kt:309-330`", "`MlsOutgoingMessageSender.kt:1-330`")
        self.assertTrue(any("too broad" in e for e in self.fired("C1")))

    def test_c1_mls_page_atomicity_cannot_be_claimed(self):
        self.mutate(ADR, "No all-or-nothing transaction for an entire MLS Commit page is established here", "Each MLS Commit page is applied atomically")
        self.assertTrue(any("receive-side limit" in e for e in self.fired("C1")))

    def test_c1_claimed_epoch_is_not_server_truth(self):
        self.mutate(ADR, "not that it equals\n  the real MLS current epoch", "and it equals the real MLS current epoch")
        self.assertTrue(any("receive-side limit" in e for e in self.fired("C1")))

    def test_c1_the_pending_witness_must_stay_marked_pending(self):
        # The section must keep pointing at P03-038. A reader who thinks the restart case is already proven
        # is precisely the reader who ships the retry this box forbids.
        self.mutate(
            ADR,
            "Recorded limits, so the section is not read as more witnessed than it is. `P03-038` (retry "
            "after a\nprocess restart returns *the same ciphertext bytes at the same epoch*) is open:",
            "Everything below is verified end to end:",
        )
        found = self.fired("C1")
        self.assertTrue(any("P03-038" in e for e in found), found)

    # ---- C2: the submission step cannot serialize -----------------------------------------

    def test_c2_a_real_call_fires_while_the_shipped_comment_does_not(self):
        # Same text, one `//` apart. The shipped file survives because the recovery route is documented in a
        # comment; making it a statement is the regression.
        self.mutate(
            SENDER,
            "            // the next submission as confirmation-before-resend.",
            "            prepareAndCommit(existingEnvelope)",
        )
        found = self.fired("C2")
        self.assertEqual(1, len(found), found)
        self.assertIn("reaches for new ciphertext", found[0])
        self.assertIn("prepareAndCommit(", found[0])

    def test_c2_a_fresh_prepare_inside_submit_is_the_accident_itself(self):
        self.mutate(
            SENDER,
            "        val mustConfirm = confirmBeforeSubmit || authorization.confirmBeforeSubmit",
            "        native.prepare(accountId, conversationId, localDeviceId, clientMessageId,\n"
            "            ByteArray(0), ByteArray(0))\n"
            "        val mustConfirm = confirmBeforeSubmit || authorization.confirmBeforeSubmit",
        )
        self.assertTrue(self.fired("C2"))

    def test_c2_an_unrevoked_capability_is_a_finding(self):
        self.mutate(SENDER, "ready.remove(clientMessageId)", "log.w { \"send failed\" }", count=23)
        found = self.fired("C2")
        self.assertTrue(any("revokes the fenced capability" in e for e in found), found)

    def test_c2_a_timeout_must_stay_typed_as_unknown(self):
        self.mutate(
            SENDER,
            "if (cancelled is TimeoutCancellationException) throw DeliveryUnknownException(cancelled)",
            "throw cancelled",
            count=3,
        )
        found = self.fired("C2")
        self.assertTrue(any("DeliveryUnknownException" in e for e in found), found)

    # ---- C3: the fences and typed refusals --------------------------------------------------

    def test_c3_trusting_the_durable_row_directly_is_a_finding(self):
        self.mutate(SENDER, "if (!matchesExactTransport(", "if (true || !matchesExactTransport(")
        found = self.fired("C3")
        self.assertTrue(any("matchesExactTransport" in e for e in found), found)

    def test_c3_flattening_a_security_refusal_is_a_finding(self):
        self.mutate(SENDER, "MessageError.ConfirmationUnknown", "MessageError.EncryptionFailed", count=11)
        found = self.fired("C3")
        self.assertTrue(any("ConfirmationUnknown" in e for e in found), found)

    def test_c3_a_credential_block_must_keep_its_name(self):
        self.mutate(SENDER, "data object CredentialChangeBlocked", "data object GenericBlocked")
        found = self.fired("C3")
        self.assertTrue(any("CredentialChangeBlocked" in e for e in found), found)

    # ---- C4: the receiving side, same discipline one epoch later ----------------------------

    def test_c4_a_stalled_page_may_not_become_caught_up(self):
        self.mutate(COORD, STALL_RETURN, "return true")
        found = self.fired("C4")
        self.assertTrue(any("empty-page refusal" in e for e in found), found)

    def test_c4_removing_the_stall_branch_is_a_finding(self):
        self.mutate(COORD, "if (event.commitSeq <= lastSequence) {", "if (event.commitSeq > lastSequence) {")
        found = self.fired("C4")
        self.assertTrue(any("non-advancing sequence branch" in e for e in found), found)

    def test_c4_a_constant_fetch_position_is_a_finding(self):
        # The stored-cursor failure mode, arriving from the other direction: the DS sequence must advance
        # in-call, independently from the native epoch read.
        self.mutate(
            COORD,
            "afterEpoch = localEpoch ?: 0L,\n                    afterSequence = afterSequence,",
            "afterEpoch = localEpoch ?: 0L,\n                    afterSequence = 0L,",
        )
        found = self.fired("C4")
        self.assertTrue(any("sequence page cursor forwarding" in e for e in found), found)

    def test_c4_the_stall_refusal_has_to_be_named(self):
        self.mutate(
            COORD,
            "MlsFailureCode.GroupCommitCatchUpStalled.value",
            "MlsFailureCode.Timeout.value",
            count=3,
        )
        found = self.fired("C4")
        self.assertTrue(any("names `GroupCommitCatchUpStalled`" in e for e in found), found)


if __name__ == "__main__":
    unittest.main()
