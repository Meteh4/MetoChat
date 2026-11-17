"""Mutation cases for the group FS/PCS limits gate.

The page this gate owns is the kind that goes stale in silence: its numbers come from a Rust file and its central
claim ("no client path stages an update") is a statement about the *absence* of code. Both are things a reader
cannot re-check by reading the document, so every case here breaks one side of the correspondence and expects the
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
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="group-fs-pcs-"))
    for rel in [guard.DOC, guard.POLICY_RS, guard.ADR, guard.ROADMAP, ADAPTER, WRAPPER]:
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
        self.assertEqual(0, counts["update call sites that could stage a self-update"])
        self.assertEqual(1, counts["`SelfUpdate` references in the tree"])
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

    def test_a_count_that_is_only_quoted_would_pass_this_test_wrongly(self):
        # The case that keeps the gate honest: if the update path gains a caller, the page must become a finding
        # because the *tree* changed, not because someone edited a sentence.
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
        self.assertEqual(1, guard.tree_counts(root)["update call sites that could stage a self-update"])
        found = guard.findings(root)
        self.assertTrue(any("G2:" in f and "update call sites" in f and "the tree gives 1" in f for f in found), found)

    def test_the_wrapper_is_not_a_call_site(self):
        # Counting the serialization wrapper as a caller would report the missing path as present, which is the
        # most expensive direction for this rule to be wrong in.
        root = stage()
        text = (root / WRAPPER).read_text(encoding="utf-8")
        self.assertIn("delegate.propose(request)", text)
        self.assertEqual(0, guard.tree_counts(root)["update call sites that could stage a self-update"])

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
        other = edit(stage(), guard.ROADMAP, "- [ ] **P04-068", "- [x] **P04-068")
        self.assertTrue(any("G5:" in f and "P04-068 is checked" in f for f in guard.findings(other)),
                        guard.findings(other))
        third = stage()
        text = (third / guard.ROADMAP).read_text(encoding="utf-8")
        lines = [l for l in text.split("\n") if not l.startswith("- [ ] **P04-068")]
        (third / guard.ROADMAP).write_text("\n".join(lines), encoding="utf-8")
        self.assertTrue(any("G5:" in f and "lost P04-068" in f for f in guard.findings(third)),
                        guard.findings(third))

    def test_layer_status_is_a_per_layer_admission(self):
        root = edit(stage(), guard.DOC, guard.STATUS_MARKER, "**Status:**")
        self.assertTrue(any("carries no verdict" in f or "no `**Layer status.**` bullet" in f
                            for f in guard.findings(root)), guard.findings(root))
        undated = edit(stage(), guard.DOC, "`cargo`: the suite ran on 2026-11-17 (`36 passed; 0 failed`)",
                       "`cargo`: the suite ran, everything green")
        found = guard.findings(undated)
        self.assertTrue(any("the `cargo` verdict reads as a run but cites no date" in f for f in found), found)


if __name__ == "__main__":
    unittest.main()
