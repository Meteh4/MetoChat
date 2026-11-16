"""The P09-030 gate must be able to fail, and only on the defects it was written for.

The cases edit a copy of the note, because that is how this document goes wrong: not by being absent, but by being
written once and then left behind while the schema moves. Two cases go the other way and mutate the *tree* — dropping
a function an action names, and adding one — to prove the action table is a derivation and not a transcription.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-incident-rollback-note.py")
SPEC = importlib.util.spec_from_file_location("verify_incident_rollback_note", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="incident-note-"))
    shutil.copytree(ROOT / "supabase" / "migrations", root / "supabase" / "migrations")
    shutil.copytree(ROOT / "docs", root / "docs")
    STAGED.append(root)
    return root


def doc(root: Path) -> Path:
    return root / guard.DOC


def read(root: Path) -> str:
    return doc(root).read_text(encoding="utf-8")


def mutate(root: Path, old: str, new: str) -> Path:
    text = read(root)
    assert old in text, f"needle not present in the note: {old[:60]!r}"
    doc(root).write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def regenerate(root: Path) -> None:
    """Re-emit the generated table, so a case that changes the tree can isolate the *table* rule from R4."""
    text = read(root)
    tbl = "\n".join(guard.action_table(root))
    body = text.split(guard.BEGIN, 1)[1].split(guard.END, 1)[0]
    doc(root).write_text(text.replace(body, "\n" + tbl + "\n"), encoding="utf-8")


class Anchor(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_the_note_names_real_actions(self):
        named = guard.named_functions((ROOT / guard.DOC).read_text(encoding="utf-8"))
        live = guard.winning_functions(ROOT)
        self.assertGreaterEqual(len(named), 8)
        self.assertTrue(all(n in live for n in named), [n for n in named if n not in live])


class Scenarios(unittest.TestCase):
    def test_losing_a_scenario_section_is_a_finding(self):
        root = stage()
        text = read(root)
        start = text.index("### Push leakage")
        end = text.index("## Actions this note offers")
        doc(root).write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(any("no `### Push leakage` section" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_first_step_that_is_not_a_read_is_a_finding(self):
        root = mutate(stage(), "**First step (read-only):** capture the device's view",
                      "**First step:** revoke the device now, ask questions later")
        self.assertTrue(any("has no `**First step (read-only):**` step" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_an_imperative_destructive_action_before_the_decision_is_a_finding(self):
        root = mutate(stage(), "**Containment:** `revoke_mls_device()` retires",
                      "**Containment:** run `truncate table mls_device_revocation_audit` first to clear the noise, "
                      "then `revoke_mls_device()` retires")
        self.assertTrue(any("before any rollback decision" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_destructive_command_in_a_fenced_block_is_a_finding(self):
        # The fenced evidence-capture block, not an inline span: that is the block R2 holds to SELECT-only. The
        # needle keys on `:account` because the same SELECT text also exists as an inline code span earlier in
        # the file, and a mutation that edits *that* one proves nothing about the fenced rule.
        root = stage()
        text = read(root)
        needle = ("where user_id = :account order by created_at;\n"
                  "select * from mls_device_revocation_audit order by created_at desc limit 50;")
        self.assertIn(needle, text)
        doc(root).write_text(text.replace(needle, "where user_id = :account order by created_at;\n"
                                                  "delete from mls_device_revocation_audit;"), encoding="utf-8")
        self.assertTrue(any("fenced block in the note runs" in f for f in guard.findings(root)), guard.findings(root))


class ErasurePromise(unittest.TestCase):
    def test_limit_sentence_required(self):
        # The phrase legitimately appears twice (the rule, then the push scenario), so a case that removes one
        # occurrence proves nothing: the rule is "the note never promises a recall", not "this string is present".
        root = stage()
        text = read(root)
        self.assertIn("cannot be recalled", text)
        doc(root).write_text(text.replace("cannot be recalled", "can be handled afterwards"), encoding="utf-8")
        self.assertTrue(any("limit sentence" in f for f in guard.findings(root)), guard.findings(root))

    def test_an_unnegated_promise_is_a_finding(self):
        # Appended as its own line: inside the note the words sit beside other negations, and a rule that reads a
        # sentence's negation has to be tested against a sentence that has none.
        root = stage()
        doc(root).write_text(read(root) + "\nA delivered push can be deleted from the recipient's device on "
                             "request.\n", encoding="utf-8")
        self.assertTrue(any("promises that a remote copy can be destroyed" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_the_negated_form_is_allowed_and_proves_the_rule_is_not_a_word_ban(self):
        # The honest sentence and the false one share their entire vocabulary except the negation. A rule that
        # banned the words would refuse the true one.
        root = stage()
        doc(root).write_text(read(root) + "\nA delivered push cannot be deleted from the recipient's device, and "
                             "no action in this note can erase it.\n", encoding="utf-8")
        self.assertEqual([], guard.findings(root))


class ActionsDerive(unittest.TestCase):
    def test_an_invented_action_is_a_finding(self):
        root = stage()
        text = read(root).replace("`revoke_mls_device()` retires", "`suspend_all_sessions()` retires", 1)
        doc(root).write_text(text, encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("suspend_all_sessions()` is offered as an action but no migration defines it" in f
                            for f in found), found)
        self.assertTrue(any("action table no longer matches the chain" in f for f in found), found)

    def test_a_function_dropped_from_the_chain_ages_the_note(self):
        root = stage()
        (root / "supabase" / "migrations" / "20270118999980_gate_fixture_drop.sql").write_text(
            "drop function if exists public.revoke_mls_device(uuid);\n", encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("revoke_mls_device()` is offered as an action" in f for f in found), found)
        # With the table regenerated to match, the *row* still says the function is gone: the table is not a
        # place to hide a stale capability.
        regenerate(root)
        again = guard.findings(root)
        self.assertTrue(any("do not run this step" in " ".join(again) or "MISSING" in " ".join(again)
                            for _ in [0]) or any("revoke_mls_device" in f for f in again), again)

    def test_markers_removed_is_a_finding(self):
        root = mutate(stage(), guard.BEGIN, "<!-- actions -->")
        self.assertTrue(any("action table markers are missing" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_emit_table_is_idempotent_against_the_note(self):
        root = stage()
        before = read(root)
        regenerate(root)
        self.assertEqual(before, read(root), "--emit-table output must be exactly what the note carries")
        self.assertEqual([], guard.findings(root))


class LinksAndScope(unittest.TestCase):
    def test_a_broken_link_is_a_finding(self):
        root = mutate(stage(), "[`p09-013-rollback-limits.md`](p09-013-rollback-limits.md)",
                      "[`the limits document`](rollback-limits-v2.md)")
        self.assertTrue(any("rollback-limits-v2.md`, which is not in the tree" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_the_rollback_half_must_defer_to_p09_013(self):
        root = stage()
        text = read(root).replace("[`p09-013-rollback-limits.md`](p09-013-rollback-limits.md)",
                                  "the limits document")
        doc(root).write_text(text, encoding="utf-8")
        self.assertTrue(any("does not point at the rollback-limits document" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_no_gradle_admission_is_required(self):
        root = mutate(stage(), "**no build, no device test and no Gradle result underlies** any line in it",
                       "every statement above is verified on device")
        self.assertTrue(any("no build or device run underlies" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_note_that_names_no_actions_is_refused(self):
        root = stage()
        text = re.sub(r"`([a-z_]+)\(\)`", r"\1", read(root))
        doc(root).write_text(text, encoding="utf-8")
        self.assertTrue(any("names no function as an action" in f for f in guard.findings(root)),
                        guard.findings(root))


if __name__ == "__main__":
    unittest.main()
