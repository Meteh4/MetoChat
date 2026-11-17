"""The P04-032 gate must be able to fail on drift, in either direction, and not on the ADR's own contrasts.

The cases mutate staged copies of the three sources that carry the ceiling. One case exists specifically because
the first draft of the gate read `MaxEpochs(0)` — ADR 0078 §Context quoting OpenMLS' upstream default — and
reported the client as drifting from a number it was never meant to match.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-catchup-epoch-ceiling.py")
SPEC = importlib.util.spec_from_file_location("verify_catchup_epoch_ceiling", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
REL = [guard.RUST, guard.KOTLIN_STORE, guard.KOTLIN_ACCESS, guard.KOTLIN_PROCESSOR, guard.KOTLIN_REPO, guard.ADR]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="catchup-ceiling-"))
    for rel in REL:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.DOC).parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(ROOT / guard.DOC, root / guard.DOC)
    (root / guard.KOTLIN_TEST).parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(ROOT / guard.KOTLIN_TEST, root / guard.KOTLIN_TEST)
    STAGED.append(root)
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:50]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_the_ceiling_is_read_from_all_three_places(self):
        nums = guard.ceilings(guard.sources(ROOT))
        self.assertEqual({"rust": 5, "kotlin": 5, "adr": 5}, nums)

    def test_contexts_upstream_default_is_not_the_decision_value(self):
        # 0078 §Context names OpenMLS' `MaxEpochs(0)`; if that ever becomes what the gate compares against, the
        # gate is asserting the client must match an upstream default.
        adr = (ROOT / guard.ADR).read_text(encoding="utf-8")
        self.assertIn("MaxEpochs(0)", adr)
        self.assertEqual(5, guard.ceilings({guard.ADR: adr, guard.RUST: "", guard.KOTLIN_STORE: ""})["adr"])

    def test_kotlin_drift_is_a_finding(self):
        root = edit(stage(), guard.KOTLIN_STORE, "MAX_RETAINED_PAST_EPOCHS: Long = 5L",
                    "MAX_RETAINED_PAST_EPOCHS: Long = 7L")
        self.assertTrue(any("ceiling disagrees across the tree" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_rust_drift_is_a_finding(self):
        root = edit(stage(), guard.RUST, "const MAX_PAST_EPOCHS: usize = 5;", "const MAX_PAST_EPOCHS: usize = 3;")
        found = guard.findings(root)
        self.assertTrue(any("ceiling disagrees" in f for f in found), found)

    def test_a_renamed_constant_is_a_finding_not_a_pass(self):
        root = edit(stage(), guard.KOTLIN_STORE, "MAX_RETAINED_PAST_EPOCHS: Long = 5L", "RETAINED_EPOCHS: Long = 5L")
        self.assertTrue(any("kotlin ceiling is not readable" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_second_catchup_ceiling_is_a_finding(self):
        root = stage()
        path = root / guard.KOTLIN_PROCESSOR
        path.write_text(path.read_text(encoding="utf-8") +
                        "\nprivate const val MAX_CATCHUP_LOOKBACK_EPOCHS = 12\n", encoding="utf-8")
        self.assertTrue(any("separate catch-up/skipped ceiling of 12" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_collapsing_the_routing_into_one_reason_is_a_finding(self):
        root = edit(stage(), guard.KOTLIN_PROCESSOR,
                    "MlsLeafEpochReach.OutsideRetainedEpochs -> MlsLeafRefusalReason.OutsideRetainedEpochs",
                    "MlsLeafEpochReach.OutsideRetainedEpochs -> MlsLeafRefusalReason.GroupStateUnavailable")
        self.assertTrue(any("no longer routes `OutsideRetainedEpochs`" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_losing_the_enums_limit_statement_is_a_finding(self):
        root = stage()
        path = root / guard.KOTLIN_ACCESS
        text = re.sub(r"no server answer may be read as one of these values", "the server may also be consulted",
                      path.read_text(encoding="utf-8"))
        path.write_text(text, encoding="utf-8")
        self.assertTrue(any("no longer carries the disclaimer" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_the_document_must_keep_the_number(self):
        root = edit(stage(), guard.DOC, "epoch_ceiling = 5", "epoch_ceiling = 4")
        self.assertTrue(any("epoch_ceiling = 4, the tree defines [5]" in f for f in guard.findings(root)),
                        guard.findings(root))
        root = edit(stage(), guard.DOC, "epoch_ceiling = 5", "the ceiling is shared")
        self.assertTrue(any("`epoch_ceiling = <n>` is not stated" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_an_unnegated_resync_promise_is_a_finding_and_the_honest_form_passes(self):
        root = stage()
        path = root / guard.DOC
        text, hits = re.subn(r'A resync that "recovers from the server" is not\s+available by construction: the '
                             r'Delivery Service stores\s+ciphertext and never plaintext\.',
                             "A resync from the server will recover those keys automatically.",
                             path.read_text(encoding="utf-8"))
        assert hits == 1, text
        path.write_text(text, encoding="utf-8")
        self.assertTrue(any("promises a resync path that recovers history" in f for f in guard.findings(root)),
                        guard.findings(root))
        other = edit(stage(), guard.DOC, "entered deliberately by the user", "entered by the user")
        self.assertEqual([], guard.findings(other))

    def test_dropping_the_measurement_boxes_is_a_finding(self):
        root = edit(stage(), guard.DOC, "the P04-048 and P04-049 catch-up", "the catch-up measurements")
        self.assertTrue(any("does not name P04-048/P04-049" in f for f in guard.findings(root)), guard.findings(root))

    def test_no_gradle_admission_is_required(self):
        # R5 is a structure now, not a sentence: every layer gets a verdict, and "executed" has to carry a date and a
        # count — which is exactly what separates the artefact-vs-result distinction this box drew from a claim.
        root = edit(stage(), guard.DOC, guard.STATUS_MARKER, "**Status:**")
        self.assertTrue(any("no `**Layer status.**` bullet" in f for f in guard.findings(root)), guard.findings(root))
        boast = edit(stage(), guard.DOC, "`build`: none; no build was made for this box.",
                     "`build`: verified end to end, the whole suite.")
        self.assertTrue(any("the `build` verdict reads as a run but cites no date" in f for f in guard.findings(boast)),
                        guard.findings(boast))
        self.assertEqual([], guard.findings(edit(stage(), guard.DOC, "`device`: none —", "`device`: none — still")))

    def test_a_missing_unit_test_must_be_reported(self):
        root = stage()
        (root / guard.KOTLIN_TEST).unlink()
        self.assertTrue(any("MlsLeafProcessingStoreTest.kt is gone" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_missing_document_is_the_only_finding(self):
        root = stage()
        (root / guard.DOC).unlink()
        self.assertEqual([f"{guard.DOC} is missing; P04-032 has no written definition of the catch-up limit to "
                          f"check"], guard.findings(root))


if __name__ == "__main__":
    unittest.main()
