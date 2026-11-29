"""Mutation cases for the group FS/PCS limits gate.

The page this gate owns is the kind that goes stale in silence: its numbers come from a Rust file and its central
claim (the exact presence and scope of self-update versus member-removal call sites) is a statement about the source.
Those are things a reader cannot re-check by reading the document, so every case here breaks one side of the correspondence and expects the
finding that describes it — including the case that proves the counts are measured rather than quoted, which is the
one that would otherwise let the gate become a text-matcher.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-group-fs-pcs-limits.py")
SPEC = importlib.util.spec_from_file_location("verify_group_fs_pcs_limits", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
ADAPTER = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt"
WRAPPER = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/SerializedMlsConversationAdapter.kt"
KOTLIN_UPDATE_SOURCES = (
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceTest.kt",
)
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="group-fs-pcs-"))
    for rel in [guard.DOC, guard.POLICY_RS, guard.ADR, guard.ROADMAP, ADAPTER, WRAPPER, *KOTLIN_UPDATE_SOURCES]:
        dst = root / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, dst)
    src = root / "native/mls-core/src"
    src.mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / "native/mls-core/src").glob("*.rs")):
        if extra.name != Path(guard.POLICY_RS).name:
            shutil.copy2(extra, src / extra.name)
    STAGED.append(root)
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_tree_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_measured_line_matches_the_tree_it_reads(self):
        root = stage()
        constants = guard.policy_constants(root)
        counts = guard.tree_counts(root)
        self.assertEqual(5, constants["MAX_PAST_EPOCHS"])
        self.assertEqual(32, constants["SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE"])
        self.assertEqual(7, constants["PAST_EPOCH_CLEANUP_AGE_DAYS"])
        self.assertEqual(3, counts["update call sites that could stage a self-update"])
        self.assertEqual(10, counts["`SelfUpdate` references in the tree"])
        self.assertEqual(2, counts["native `propose`"])
        self.assertEqual(2, counts["native `self_update` or `remove_member`"])
        self.assertEqual([], guard.findings(root))

    def test_missing_document_is_the_only_finding(self):
        root = stage()
        (root / guard.DOC).unlink()
        self.assertEqual([f"{guard.DOC} is missing; the box has no written answer to check"], guard.findings(root))

    def test_a_missing_clause_is_a_finding(self):
        for heading in guard.CLAUSES:
            root = edit(stage(), guard.DOC, heading, "## Renamed section")
            found = guard.findings(root)
            self.assertTrue(any("G1:" in f and heading in f for f in found), (heading, found))

    def test_a_changed_constant_makes_the_page_stale(self):
        root = edit(stage(), guard.POLICY_RS, "const MAX_PAST_EPOCHS: usize = 5;", "const MAX_PAST_EPOCHS: usize = 4;")
        found = guard.findings(root)
        self.assertTrue(any("G2:" in f and "MAX_PAST_EPOCHS" in f and "the tree gives 4" in f for f in found), found)
        # The prose carries the same number, and the gate reads it there too.
        self.assertTrue(any("G3:" in f and "MaxEpochs(4)" in f for f in found), found)

    def test_a_prose_number_that_disagrees_with_the_source_is_a_finding(self):
        root = edit(stage(), guard.DOC, "a wall-clock pass of **7 days**", "a wall-clock pass of **3 days**")
        found = guard.findings(root)
        self.assertTrue(any("G3:" in f and "**7 days**" in f for f in found), found)

    def test_a_number_that_applies_to_another_sentence_does_not_excuse_this_one(self):
        # The page quotes 7 days twice: once as the local pass, once inside the ADR 0078 quotation. If the check were
        # "does the document contain **7 days** anywhere", editing the retention sentence to 3 days would pass and
        # the rule would be decorative — so the needle is the sentence, and this case proves it.
        root = edit(stage(), guard.DOC, "plus a wall-clock pass of **7 days**", "plus a wall-clock pass of **3 days**")
        found = guard.findings(root)
        self.assertTrue(any("G3:" in f and "wall-clock pass" in f for f in found), found)
        self.assertIn("**7 days**", (root / guard.DOC).read_text(encoding="utf-8"))

    def test_a_new_caller_stales_the_measured_line_from_the_tree(self):
        # The case that keeps the gate honest: adding another production dispatch changes the count even before
        # anyone edits the prose, so a stale measurement is a finding.
        root = stage()
        caller = root / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/StagedSelfUpdate.kt"
        caller.parent.mkdir(parents=True, exist_ok=True)
        caller.write_text(
            "package com.metoly.metochat.core.data.e2ee\n\n"
            "import com.metoly.metochat.core.crypto.MlsConversationAdapter\n\n"
            "internal suspend fun rotate(adapter: MlsConversationAdapter, request: com.metoly.metochat.core.crypto.MlsProposeRequest) =\n"
            "    adapter.propose(request)\n",
            encoding="utf-8",
        )
        self.assertEqual(4, guard.tree_counts(root)["update call sites that could stage a self-update"])
        found = guard.findings(root)
        self.assertTrue(any("G2:" in f and "update call sites" in f and "the tree gives 4" in f for f in found), found)

    def test_typed_cadence_dispatch_is_counted_and_test_calls_are_not(self):
        root = stage()
        before = guard.tree_counts(root)["update call sites that could stage a self-update"]
        source = root / KOTLIN_UPDATE_SOURCES[0]
        source.write_text(source.read_text(encoding="utf-8") + "\n lifecycle.proposeSelfUpdate(id)\n", encoding="utf-8")
        self.assertEqual(before + 1, guard.tree_counts(root)["update call sites that could stage a self-update"])
        test = root / KOTLIN_UPDATE_SOURCES[3]
        test.write_text(test.read_text(encoding="utf-8") + "\n lifecycle.proposeSelfUpdate(id)\n", encoding="utf-8")
        self.assertEqual(before + 1, guard.tree_counts(root)["update call sites that could stage a self-update"])

    def test_the_serialization_wrapper_is_not_a_production_call_site(self):
        # The wrapper merely forwards an already-issued intent; adding another forwarding arm cannot inflate the
        # measured count of callers that select a self-update.
        root = stage()
        text = (root / WRAPPER).read_text(encoding="utf-8")
        self.assertIn("delegate.propose(request)", text)
        before = guard.tree_counts(root)["update call sites that could stage a self-update"]
        edit(root, WRAPPER, "delegate.propose(request)", "delegate.propose(request)\n            delegate.propose(request)")
        self.assertEqual(3, before)
        self.assertEqual(before, guard.tree_counts(root)["update call sites that could stage a self-update"])

    def test_a_dropped_or_invented_measured_key_is_a_finding(self):
        root = edit(stage(), guard.DOC, "MAX_PAST_EPOCHS = 5; ", "")
        self.assertTrue(any("G2:" in f and "dropped `MAX_PAST_EPOCHS`" in f for f in guard.findings(root)),
                        guard.findings(root))
        other = edit(stage(), guard.DOC, "MAX_PAST_EPOCHS = 5;", "MAX_PAST_EPOCHS = 5; LOBBY_MODE = 2;")
        self.assertTrue(any("G2:" in f and "LOBBY_MODE" in f for f in guard.findings(other)), guard.findings(other))

    def test_a_non_numeric_measured_value_is_a_finding(self):
        root = edit(stage(), guard.DOC, "MAX_PAST_EPOCHS = 5", "MAX_PAST_EPOCHS = five")
        found = guard.findings(root)
        self.assertTrue(any("G2:" in f and "not an integer" in f for f in found), found)

    def test_an_unqualified_post_compromise_claim_is_a_finding(self):
        root = edit(stage(), guard.DOC, "## Past recipient copies",
                    "Group chats have post-compromise security.\n\n## Past recipient copies")
        found = guard.findings(root)
        self.assertTrue(any("G4:" in f and "unqualified" in f for f in found), found)
        # Qualified, it is allowed to say the same thing: the rule is about the claim, not the word.
        qualified = edit(stage(), guard.DOC, "## Past recipient copies",
                         "Group chats recover post-compromise security only after a round trip the attacker cannot "
                         "influence.\n\n## Past recipient copies")
        self.assertEqual([], guard.findings(qualified))

    def test_the_adr_cadence_row_must_be_kept_until_the_code_moves(self):
        root = edit(stage(), guard.ADR, "| Self-update cadence | At least every **7 days**",
                     "| Self-update cadence | none |")
        found = guard.findings(root)
        self.assertTrue(any("G5:" in f and "self-update cadence row" in f for f in found), found)

    def test_the_boxes_have_to_move_with_the_page(self):
        root = edit(stage(), guard.ROADMAP, "- [x] **P04-039", "- [ ] **P04-039")
        self.assertTrue(any("G5:" in f and "unchecked" in f for f in guard.findings(root)), guard.findings(root))
        other = edit(stage(), guard.ROADMAP, "- [ ] **P04-010", "- [x] **P04-010")
        self.assertTrue(any("G5:" in f and "P04-010 is checked" in f for f in guard.findings(other)),
                        guard.findings(other))
        third = stage()
        text = (third / guard.ROADMAP).read_text(encoding="utf-8")
        lines = [l for l in text.split("\n") if not l.startswith("- [ ] **P04-010")]
        (third / guard.ROADMAP).write_text("\n".join(lines), encoding="utf-8")
        self.assertTrue(any("G5:" in f and "lost P04-010" in f for f in guard.findings(third)),
                        guard.findings(third))

    def test_layer_status_is_a_per_layer_admission(self):
        root = edit(stage(), guard.DOC, guard.STATUS_MARKER, "**Status:**")
        self.assertTrue(any("carries no verdict" in f or "no `**Layer status.**` bullet" in f
                            for f in guard.findings(root)), guard.findings(root))
        undated = edit(stage(), guard.DOC, "`cargo`: no Rust source changed since the owner-reported validation (37/37 Rust tests); no fresh cargo run is claimed.",
                       "`cargo`: ran after routing native self-update through `propose_intent`")
        found = guard.findings(undated)
        self.assertTrue(any("the `cargo` verdict reads as a run but cites no date" in f for f in found), found)


if __name__ == "__main__":
    unittest.main()
