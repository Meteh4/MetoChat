"""Mutation cases for the membership-policy carrier gate (roadmap P04-004, a box this gate keeps OPEN).

Most gates exist to confirm a closed box. This one exists to keep an *open* box open for the right reason — the
carrier the box asks for does not exist — which means its important test is the one where the tree moves and the
page has to move with it. Every case below breaks a fact in a copy of the tree, and `test_a_carrier_alone_does_not_
satisfy_the_precondition` plus `test_the_box_may_not_stay_open_once_the_tree_satisfies_it` break it in the direction
that would make the *page* wrong rather than the tree.

Three cases exist because the first version of the gate was itself wrong. The Rust AAD field list carries a trailing
comma, so `1 + count(",")` reported 7 fields for a 6-field projection and the honest page failed (`test_the_projection_
count_counts_entries_not_commas`); reading only `create table` statements hid a column added by a later
`alter table … add column`, which is exactly how a follow-up migration would satisfy the box's precondition
(`table_columns` now walks alters too, and the carrier case proves it by adding a digest column that way); and a
structural check added after the owner's 2026-11-17 build read the Kotlin envelope in trees that never staged it,
which turned three honest cases red until `stage()` carried the file and the check learned to answer `None` for a
layer a copy does not have, rather than `0` (`test_the_kotlin_arms_the_page_points_at_must_exist`). A fourth thing
is fixed here rather than in a case: the layer verdicts quote the suite's own size, so the needles read
`Ran \\d+ tests` instead of pinning a number that moves every time a case is added.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-membership-policy-carriers.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_membership_policy_carriers", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
NATIVE_RELS = sorted(f"{guard.SRC}/{p.name}" for p in (ROOT / guard.SRC).glob("*.rs")
                     if not p.name.startswith("uniffi-bindgen"))
OTHER_RELS = [guard.DOC, guard.ROADMAP, guard.VALIDATE, guard.COORDINATOR, guard.KOTLIN_ENVELOPE]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-policy-carriers-"))
    for rel in OTHER_RELS + NATIVE_RELS:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def _write(root: Path, rel: str, text: str) -> Path:
    (root / rel).write_text(text, encoding="utf-8")
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    return _write(root, rel, text.replace(old, new, 1))


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    return _write(root, rel, text.replace(old, new))


def edit_span(root: Path, rel: str, pattern: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    hit = re.search(pattern, text)
    assert hit, f"pattern found nothing in {rel}: {pattern[:60]!r}"
    return _write(root, rel, text[: hit.start()] + new + text[hit.end():])


def add_migration(root: Path, name: str, body: str) -> Path:
    return _write(root, f"{guard.MIG}/{name}", body.strip() + "\n")


def doc_edit(root: Path, old: str, new: str) -> Path:
    return edit(root, guard.DOC, old, new)


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- baseline --------------------------------------------------------------------------------------------

    def test_the_real_page_passes_the_real_gate(self) -> None:
        self.assertEqual([], guard.findings(ROOT))

    def test_a_missing_page_is_a_finding_not_a_pass(self) -> None:
        root = stage()
        (root / guard.DOC).unlink()
        self.assertTrue(any("is missing" in f for f in guard.findings(root)))

    def test_the_real_tree_measures_the_pages_own_numbers(self) -> None:
        want = guard.measured(ROOT)
        self.assertEqual(0, want[guard.MEASURED_KEYS[0]])
        self.assertEqual(6, want[guard.MEASURED_KEYS[1]])
        self.assertEqual(0, want[guard.MEASURED_KEYS[2]])
        self.assertEqual(1, want[guard.MEASURED_KEYS[3]])
        self.assertEqual(150, want[guard.MEASURED_KEYS[4]])
        self.assertEqual(150, want[guard.MEASURED_KEYS[5]])
        self.assertEqual(2, want[guard.MEASURED_KEYS[6]])

    def test_the_projection_count_counts_entries_not_commas(self) -> None:
        # A trailing comma must not become a phantom seventh field.
        root = stage()
        rel = f"{guard.SRC}/transport_aad.rs"
        text = (root / rel).read_text(encoding="utf-8")
        self.assertEqual(6, guard.measured(root)[guard.MEASURED_KEYS[1]])
        _write(root, rel, text.replace("            &epoch,\n", "            &epoch,\n\n", 1))
        self.assertEqual(6, guard.measured(root)[guard.MEASURED_KEYS[1]])

    # ---- E3: the checkbox, in both directions ----------------------------------------------------------------

    def test_ticking_the_box_while_no_carrier_exists_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [ ] **P04-004 [IMPL]**", "- [x] **P04-004 [IMPL]**")
        found = guard.findings(root)
        self.assertTrue(any("E3:" in f and "has P04-004 checked while the tree carries 0 group" in f for f in found),
                        found)

    def test_the_box_may_not_stay_open_once_the_tree_satisfies_it(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs", "fn encode_committed_leaf_set(",
             "fn carry_policy_extension(group: &mut MlsGroup) -> Result<(), MlsNativeOutgoingError> {\n"
             "    group.set_safe_aad(vec![]);\n    Ok(())\n}\n\nfn encode_committed_leaf_set(")
        add_migration(root, "20270403000000_roster_digest.sql", """
            alter table public.mls_conversation_groups
                add column committed_leaf_set_digest text;
            """)
        found = guard.findings(root)
        self.assertTrue(any("E3:" in f and "precondition in §6 now reads satisfied" in f for f in found), found)
        self.assertTrue(any("E2:" in f and "reads 0 but the tree gives 1" in f for f in found), found)

    def test_a_carrier_alone_does_not_satisfy_the_precondition(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs", "fn encode_committed_leaf_set(",
             "fn carry_policy_extension(group: &mut MlsGroup) -> Result<(), MlsNativeOutgoingError> {\n"
             "    group.set_safe_aad(vec![]);\n    Ok(())\n}\n\nfn encode_committed_leaf_set(")
        found = guard.findings(root)
        self.assertTrue(any("E2:" in f and "reads 0 but the tree gives 1" in f for f in found), found)
        self.assertFalse(any("precondition in §6 now reads satisfied" in f for f in found), found)

    # ---- E2: the data line -----------------------------------------------------------------------------------

    def test_a_stale_figure_names_both_numbers(self) -> None:
        root = stage()
        doc_edit(root, "leaves the committed projection may carry = 150", "leaves the committed projection may carry = 96")
        self.assertTrue(any("`leaves the committed projection may carry` reads 96 but the tree gives 150" in f
                            for f in guard.findings(root)))

    def test_a_prose_value_is_one_finding_about_the_line(self) -> None:
        root = stage()
        doc_edit(root, "policy or roster columns in the migration tree = 0",
                 "policy or roster columns in the migration tree = none, deliberately")
        found = [f for f in guard.findings(root) if "not an integer after" in f]
        self.assertEqual(1, len(found), found)

    def test_an_unextendable_key_is_refused(self) -> None:
        root = stage()
        doc_edit(root, "group leaves the product policy permits = 150",
                 "group leaves the product policy permits = 150; average group size = 9")
        self.assertTrue(any("not a figure this gate can re-derive" in f for f in guard.findings(root)))

    # ---- E4: the structure under the prose -------------------------------------------------------------------

    def test_an_unwired_release_path_must_be_admitted_on_the_page(self) -> None:
        """The 2026-11-17 build warned that `release_application_plaintext` is never used, and §2.1 says so.

        The admission is the load-bearing half: a page that described the native guard as the thing that refuses a
        mismatched message would be claiming an enforcement point that does not exist. So the gate requires the
        sentence while the production call-site count is 0, and an edit that turns the admission into a claim is a
        finding.
        """
        root = stage()
        doc_edit(root, "What has no production caller is the **entry point**",
                 "What has a production caller is the **entry point**")
        found = guard.findings(root)
        self.assertTrue(any("E4:" in f and "no production caller" in f for f in found), found)

    def test_a_wired_release_path_forbids_the_admission(self) -> None:
        """The other direction, which is the one that matters in a year: wire the call and the page has to move."""
        root = stage()
        edit(root, f"{guard.SRC}/send.rs", "group.set_aad(authenticated_data.clone());",
             "group.set_aad(authenticated_data.clone());\n"
             "        let _plain = crate::transport_aad::release_application_plaintext(processed, &expected_aad)?;")
        found = guard.findings(root)
        self.assertTrue(any("E4:" in f and "now calls the authenticated release path" in f for f in found), found)

    def test_the_kotlin_arms_the_page_points_at_must_exist(self) -> None:
        """§2.1 sends the reader to the Kotlin envelope for the refusal native does not perform.

        Both arms have to be there for that sentence to mean anything: drop one and the page points at a check that
        no longer rejects that message.
        """
        root = stage()
        edit(root, guard.KOTLIN_ENVELOPE,
             "                throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.WrongConversation)\n",
             "                // the route check was deleted by a mutation case\n")
        found = guard.findings(root)
        self.assertTrue(any("E4:" in f and "route-refusal arm" in f for f in found), found)

    def test_a_send_path_that_stops_binding_the_aad_is_a_finding(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/send.rs", "group.set_aad(authenticated_data.clone());", "let _ = &authenticated_data;")
        self.assertTrue(any("no longer calls `group.set_aad`" in f for f in guard.findings(root)))

    def test_a_relaxed_feature_guard_must_move_the_pages_argument(self) -> None:
        root = stage()
        edit_all(root, guard.VALIDATE, "extensions-draft", "pq-draft")
        self.assertTrue(any("no longer names `extensions-draft`" in f for f in guard.findings(root)))

    def test_a_missing_leaf_cap_on_the_projection_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, f"{guard.SRC}/lifecycle.rs", r"\n\s*const MAX_LEAVES: usize = crate::operational_policy::MlsOperationalConfig::max_group_leaves\(\);", "")
        self.assertTrue(any("leaf cap is gone from lifecycle.rs" in f for f in guard.findings(root)))

    def test_an_unchecked_epoch_on_the_consumer_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.COORDINATOR, "?.takeIf { it.epoch == nativeLifecycle.epoch }", "")
        self.assertTrue(any("no longer epoch-checks the parsed committed leaf set" in f for f in guard.findings(root)))

    # ---- E5: overreach ---------------------------------------------------------------------------------------

    def test_a_sentence_about_the_server_storing_the_roster_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, "## 5. Why the box",
                  "The DS stores the committed leaf set per epoch, so a device can compare rosters. "
                  "## 5. Why the box")
        self.assertTrue(any("E5:" in f and "stores the roster digest" in f for f in guard.findings(root)))

    def test_the_honest_version_of_the_same_words_stays_legal(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, "## 5. Why the box",
                  "The DS does not store the committed leaf set at all, which is why the acceptance is currently "
                  "satisfied by absence. ## 5. Why the box")
        self.assertEqual([], guard.findings(root))

    def test_calling_the_aad_group_state_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, "## 5. Why the box",
                  "The AAD is part of the group state, so every member detects it. ## 5. Why the box")
        self.assertTrue(any("E5:" in f and "per-message AAD is part of the group state" in f for f in guard.findings(root)))

    # ---- E6: the projection itself ---------------------------------------------------------------------------

    def test_the_projection_count_counts_entries_not_commas(self) -> None:
        # The first version counted commas, and the Rust list carries a trailing one: a correct page failed with
        # "reads 6 but the tree gives 7". Removing the trailing comma must not move the number either way.
        root = stage()
        self.assertEqual(6, guard.measured(root)[guard.MEASURED_KEYS[1]])
        rel = f"{guard.SRC}/transport_aad.rs"
        edit(root, rel, "            &epoch,\n        ];", "            &epoch\n        ];")
        self.assertEqual(6, guard.measured(root)[guard.MEASURED_KEYS[1]])
        self.assertEqual([], guard.findings(root))


    def test_a_seventh_projection_field_is_reported_by_both_rules(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/transport_aad.rs", "            &epoch,\n",
             "            &epoch,\n            self.conversation_id.as_bytes(),\n")
        found = guard.findings(root)
        self.assertTrue(any("E6:" in f and "serializes 7 field(s)" in f for f in found), found)
        self.assertTrue(any("E2:" in f and "`fields in the transport AAD projection` reads 6 but the tree gives 7"
                            in f for f in found), found)

    # ---- E1/E7: citations, the open verdict, and the admission ------------------------------------------------

    def test_a_borrowed_invariant_may_not_be_reclaimed(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, "tools/verify-leaf-ceiling-and-size-bounds.py", "the ceiling gate")
        found = guard.findings(root)
        self.assertTrue(any("E1:" in f and "tools/verify-leaf-ceiling-and-size-bounds.py" in f for f in found), found)

    def test_a_clause_may_not_be_dropped(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        start = text.index("## 4. The roster projection")
        stop = text.find("\n## ", start + 5)
        _write(root, guard.DOC, text[:start].rstrip() + "\n" + text[stop:])
        self.assertTrue(any("lost the clause" in f for f in guard.findings(root)))

    def test_the_box_line_must_say_open(self) -> None:
        root = stage()
        doc_edit(root, "**Box:** P04-004 — **open; this page does not close it.**",
                 "**Box:** P04-004 — **closed by this page.**")
        self.assertTrue(any("no longer says the box is open" in f for f in guard.findings(root)))

    def test_a_read_back_and_an_admission_of_none_cannot_coexist(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*Live read-back \(2026-11-17,",
                  "**Live read-back (2026-11-17, `select`-only, project `wflcfgmqwymgqnuuxwqc`).** No live catalog "
                  "read was made and none was run for this box. Two catalog reads, no DDL, no")
        self.assertTrue(any("E7:" in f and "one of the two" in f for f in guard.findings(root)))

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`unit-test`: the\s+tools\s+suite ran on 2026-11-17 \(`Ran \d+ tests`, OK\)",
                  "`unit-test`: the tools suite ran and the gates are green")
        self.assertTrue(any("unit-test" in f and "reads as a run" in f for f in guard.findings(root)))

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`device`: none; nothing here was observed on a\s+phone\.",
                  "device observations are out of scope here.")
        self.assertTrue(any("carries no verdict for `device`" in f for f in guard.findings(root)))


if __name__ == "__main__":
    unittest.main()
