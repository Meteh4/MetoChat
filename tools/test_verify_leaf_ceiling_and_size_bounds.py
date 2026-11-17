"""Mutation cases for the P04-030 gate.

The gate's two sharpest rules are about *position*, not presence: the DS must refuse before it consumes KeyPackages,
and the merging client must count the group after the merge. A gate that only checked for the string
`max_group_leaves()` would pass both of those rules inverted, so each has a case that inverts it.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-leaf-ceiling-and-size-bounds.py")
SPEC = importlib.util.spec_from_file_location("verify_leaf_ceiling_and_size_bounds", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
DS_FILE = "supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="leaf-ceiling-"))
    for rel in [guard.POLICY_RS, guard.LIFECYCLE_RS, guard.ADR, guard.REJECT_KT, guard.DOC, DS_FILE]:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        if extra.name != Path(DS_FILE).name:
            shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def mutate(rel: str, old: str, new: str, root: Path | None = None, count: int = 1) -> Path:
    root = root or stage()
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new, count), encoding="utf-8")
    return root


def append(root: Path, rel: str, text: str) -> Path:
    path = root / rel
    path.write_text(path.read_text(encoding="utf-8") + text, encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_ceiling_is_read_from_all_four_layers(self):
        self.assertEqual({"rust": "150", "adr": "150", "sql": "150", "doc": "150"}, guard.ceiling_numbers(ROOT))

    def test_a_widened_rust_ceiling_is_a_finding(self):
        root = mutate(guard.POLICY_RS, "const MAX_GROUP_LEAVES: usize = 150;", "const MAX_GROUP_LEAVES: usize = 200;")
        self.assertTrue(any("disagrees across layers" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_moved_definition_is_a_finding_not_a_pass(self):
        root = mutate(guard.POLICY_RS, "const MAX_GROUP_LEAVES: usize = 150;", "pub(crate) const GROUP_LEAVES: usize = 150;")
        self.assertTrue(any("rust ceiling is not readable" in f for f in guard.findings(root)), guard.findings(root))

    def test_the_ds_predicate_is_compared_not_assumed(self):
        root = mutate(DS_FILE, "coalesce(array_length(p_key_packages, 1), 0) > 150 then",
                      "coalesce(array_length(p_key_packages, 1), 0) > 151 then")
        self.assertTrue(any("sql" in f and "disagrees" in f for f in guard.findings(root)), guard.findings(root))

    def test_the_unanchored_sql_read_would_return_a_char_length_cap(self):
        # Documenting the anchor. The first `> n then` in that body is the KeyPackage *count* bound (`> 64` on the
        # line before `then`), and `> 6000000 then` is not far behind: an unanchored read compares the leaf ceiling
        # to a size cap. If someone relaxes the pattern, this test is what tells them why not.
        body = guard.bodies(ROOT)["accept_mls_group_commit"]
        self.assertEqual("64", __import__("re").search(r">\s*(\d+)\s+then", body).group(1))
        self.assertEqual("150", __import__("re").search(r"current_leaf_count[^;]*?>\s*(\d+)\s+then", body).group(1))

    def test_dropping_the_post_merge_check_is_a_finding(self):
        check = ("    if group.members().count() > crate::operational_policy::MlsOperationalConfig::max_group_leaves()\n"
                 "    {\n        sender_binding.fill(0);\n        accepted_tag.fill(0);\n"
                 "        return Err(MlsNativeOutgoingError::WrongGroup);\n    }\n")
        root = stage()
        path = root / guard.LIFECYCLE_RS
        text = path.read_text(encoding="utf-8")
        assert check in text
        text = text.replace(check, "", 1)
        text = text.replace("    group\n        .merge_staged_commit(&staged_provider, *staged_commit)",
                            "    if group.members().count() > crate::operational_policy.MlsOperationalConfig::max_group_leaves()\n"
                            "    {\n        return Err(MlsNativeOutgoingError::WrongGroup);\n    }\n"
                            "    group\n        .merge_staged_commit(&staged_provider, *staged_commit)", 1)
        path.write_text(text, encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("now precedes `merge_staged_commit`" in f for f in found), found)
        self.assertEqual([], [f for f in found if "no longer checks the leaf ceiling" in f])

    def test_dropping_any_one_of_the_four_arms_is_a_finding(self):
        # The Welcome arm is not one of the two merge functions the gate names, so its owner is the *count*: four
        # sites are expected for a reason, and a rule that only read the two merge bodies would let the join path
        # accept an over-ceiling group in silence.
        root = mutate(guard.LIFECYCLE_RS, "            || staged.members().count()\n"
                                          "                > crate::operational_policy::MlsOperationalConfig::max_group_leaves()\n",
                      "")
        self.assertTrue(any("calls `max_group_leaves()` 3 time(s), expected 4" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_claiming_before_the_refusal_is_a_finding(self):
        root = stage()
        path = root / DS_FILE
        text = path.read_text(encoding="utf-8")
        refuse = ("    if coalesce(current_leaf_count, 0) + coalesce(array_length(p_key_packages, 1), 0) > 150 then\n"
                  "        raise exception 'mls_group_leaf_limit' using errcode = 'EM024';\n    end if;\n")
        assert refuse in text, text[text.index("150 then") - 200: text.index("150 then") + 200]
        start = text.index("    if p_key_packages is not null then")
        text = text.replace(refuse, "", 1)
        text = text[:start] + refuse + text[start:]
        path.write_text(text, encoding="utf-8")
        self.assertTrue(any("claims KeyPackages *before* testing the leaf ceiling" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_counting_only_the_stored_leaf_count_is_a_finding(self):
        root = mutate(DS_FILE, "if coalesce(current_leaf_count, 0) + coalesce(array_length(p_key_packages, 1), 0) > 150 then",
                      "if coalesce(current_leaf_count, 0) > 150 then")
        self.assertTrue(any("`would exceed` needs the prospective total" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_new_cap_must_reach_the_document(self):
        root = mutate(DS_FILE, "    if char_length(p_commit) > 6000000",
                      "    if char_length(p_sender_device_id) > 128 then\n        raise exception 'invalid_mls_commit' using errcode = 'EM016';\n    end if;\n    if char_length(p_commit) > 6000000")
        found = guard.findings(root)
        self.assertTrue(any("size-cap table has" in f for f in found), found)
        self.assertTrue(any("`p_sender_device_id`" in f for f in found), found)

    def test_the_leaf_ceiling_is_not_listed_as_a_size_cap(self):
        # The line-based scan exists for this: the DS's own leaf predicate contains the array_length call.
        caps = guard.size_caps(ROOT)
        self.assertNotIn("150", [c for _, _, c in caps])
        self.assertEqual(6, len(caps))

    def test_credits_for_a_group_commit_rate_quota_are_refused(self):
        root = stage()
        doc = root / guard.DOC
        doc.write_text(doc.read_text(encoding="utf-8") +
                       "\n`accept_mls_group_commit` is budget-charged like a message commit, so a member that loops "
                       "against the ceiling is throttled after enough attempts.\n", encoding="utf-8")
        self.assertTrue(any("credits `accept_mls_group_commit` with a rate quota" in f for f in guard.findings(root)),
                        guard.findings(root))
        other = mutate(guard.DOC, "no rate quota, only the size bounds above",
                       "no rate quota of its own, only the size bounds above")
        self.assertEqual([], guard.findings(other))
        # Both halves of that case are the point: the claim is caught *inside a document* that says "no rate
        # quota" elsewhere, so the exemption is sentence-scoped rather than "does the file contain a negation".
        # (An earlier version of this case tried to relocate the phrase inside the schema paragraph and passed for
        # the wrong reason: the sentence it built still inherited a `**not**` from the clause before the colon.)

    def test_the_rate_half_stays_cited_not_copied(self):
        root = mutate(guard.DOC, "owned by `tools/verify-mls-write-budget.py` (P03-055)", "owned by another gate")
        self.assertTrue(any("pointing at the gate that owns them" in f for f in guard.findings(root)),
                        guard.findings(root))
        other = mutate(guard.DOC, "after insert on public.mls_messages", "after insert on a message table")
        self.assertTrue(any("never names what the budget trigger charges" in f for f in guard.findings(other)),
                        guard.findings(other))

    def test_losing_the_client_attribution_is_a_finding(self):
        root = mutate(guard.REJECT_KT, '"accept_mls_group_commit", "EM024"', '"accept_mls_group_commit", "EM999"')
        found = guard.findings(root)
        self.assertTrue(any("no longer pairs `accept_mls_group_commit` with `EM024`" in f for f in found), found)
        # The document's own half is separate: a doc that stops naming the code cannot be trusted to attribute it.
        other = stage()
        d = other / guard.DOC
        d.write_text(d.read_text(encoding="utf-8").replace("EM024", "EM099"), encoding="utf-8")
        self.assertTrue(any("never states the SQLSTATE" in f for f in guard.findings(other)),
                        guard.findings(other))

    def test_admissions_are_required(self):
        # L7 reads verdicts, not prose, so a document can dodge it in three ways and each is a case here: drop the
        # marker, keep the marker but turn a dated run into an unsourced boast, or leave a layer unnamed. The old
        # version of this rule grepped for the words "gradle" and "cargo", which meant the box could only ever admit
        # the state it was written in — when the owner's `cargo test` landed on 2026-11-17 the sentence became false
        # while every word of it stayed, and a green gate would have been lying in both directions.
        root = mutate(guard.DOC, guard.STATUS_MARKER, "**Status:**")
        found = guard.findings(root)
        self.assertTrue(any("no `**Layer status.**` bullet" in f for f in found), found)

        undated = mutate(guard.DOC, "executed 2026-11-17, `36 passed; 0 failed` in", "executed, all green, in")
        found = guard.findings(undated)
        self.assertTrue(any("the `cargo` verdict reads as a run but cites no date" in f for f in found), found)

        unnamed = mutate(guard.DOC, "`probe`:", "`probes`:")
        found = guard.findings(unnamed)
        self.assertTrue(any("carries no verdict for `probe`" in f for f in found), found)
        # And the honest admission of a gap is *not* a finding: unrun is an acceptable answer.
        self.assertEqual([], guard.findings(mutate(guard.DOC, "`device`: none.", "`device`: none, no run.")))

    def test_missing_document_is_the_only_finding(self):
        root = stage()
        (root / guard.DOC).unlink()
        self.assertEqual([f"{guard.DOC} is missing; the box has no written answer to check"], guard.findings(root))


if __name__ == "__main__":
    unittest.main()
