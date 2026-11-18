"""Mutation cases for the commit-binding gate (roadmap P04-005, a box this gate can also *close*).

The P04-004 gate keeps an open box open; this one holds a closed box shut to the guards that earned the tick. So
half of these cases break a guard in a copy of the tree and expect the tick to be challenged, and the other half
edit only the page — which is where the two bugs this gate was written with live.

Both of those bugs were in the gate's own matching, not in the tree. Resolving the "winning" migration by searching
for `function public.accept_mls_group_commit` landed on the file's `grant execute` line, so the body slice held no
guards and a complete, correct tree read as "the hardening disappeared"; and reading the MEASURED line as one
physical line lost four of the seven figures because the block wraps, with each lost chunk keeping its leading `"; "`
inside the key. `accept_body` now matches `create or replace function`, and `parse_measured` joins the wrapped lines
and refuses any chunk that is not `key=<int>` rather than skipping it. The last two cases below are witnesses for
exactly that: a tree nobody touched still passes, and an honest re-wording of an overreaching sentence stays legal.

Edits go through `replace_line`, which refuses a marker that matches more than one line. That assertion is part of
the design: two of the guard sites here repeat verbatim (two `for update`, two `max_group_leaves()` ceilings), and a
case that quietly edited the wrong one would report a clean result about a tree it never modified.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-commit-binding-context.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_commit_binding_context", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-commit-binding-"))
    for rel in (guard.DOC, guard.ROADMAP, guard.LIFECYCLE, guard.SENDER, guard.ENVELOPE, guard.COORDINATOR):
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


def mig(root: Path) -> str:
    return f"{guard.MIG}/{guard.WINNER}"


def keys() -> dict[str, int]:
    return guard.measured(ROOT)


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- baseline --------------------------------------------------------------------------------------------

    def test_the_real_page_passes_the_real_gate(self) -> None:
        self.assertEqual([], guard.findings(ROOT))

    def test_the_report_and_the_page_agree(self) -> None:
        """The page's own MEASURED line and the gate's re-derivation are the same seven numbers, same keys."""
        got = guard.measured(ROOT)
        stated = guard.parse_measured((ROOT / guard.DOC).read_text(encoding="utf-8"))
        self.assertEqual(got, stated)
        self.assertEqual(list(guard.MEASURED_KEYS), list(got))

    def test_a_measured_block_that_wraps_still_parses_all_seven(self) -> None:
        raw = (ROOT / guard.DOC).read_text(encoding="utf-8")
        block = raw.split("MEASURED:", 1)[1].split("\n\n", 1)[0]
        self.assertIn("\n", block, "this case only means something while the block actually wraps")
        self.assertEqual(7, len(guard.parse_measured(raw)))

    def test_a_missing_page_is_a_finding_not_a_pass(self) -> None:
        root = stage()
        (root / guard.DOC).unlink()
        self.assertTrue(any("is missing" in f for f in guard.findings(root)))

    def test_a_tree_edited_only_outside_the_six_files_stays_green(self) -> None:
        root = stage()
        _write(root, "docs/security/unrelated.md", "nothing the gate reads\n")
        self.assertEqual([], guard.findings(root))

    # ---- F1 — clauses, citations, the Box line ---------------------------------------------------------------

    def test_dropping_a_borrowed_citation_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`tools/latest-migrations.py`", "the migration ordering helper")
        self.assertTrue(any(f.startswith("F1:") and "latest-migrations" in f for f in guard.findings(root)))

    def test_losing_the_scope_wording_in_the_box_line_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**closed by measurement on 2026-11-17 for its acceptance text.**", "**closed.**")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F1:") and "closed by measurement" in f for f in found), found)

    def test_a_box_line_that_says_both_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Box:** P04-005 —", "**Box:** P04-005 — the work is still open;")
        self.assertTrue(any(f.startswith("F1:") and "both closed and open" in f for f in guard.findings(root)))

    def test_a_missing_clause_group_is_named_by_its_own_label(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, "exact group ID", "exact identifier")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F1:") and "the three binds, named" in f for f in found), found)

    # ---- F2 — every figure is re-derived ---------------------------------------------------------------------

    def test_a_stale_figure_names_both_numbers(self) -> None:
        root = stage()
        doc_edit(root, "comparing the exact MLS group id=6", "comparing the exact MLS group id=9")
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 6" in f for f in guard.findings(root)))

    def test_an_unparsable_value_makes_every_figure_check_abstain(self) -> None:
        root = stage()
        doc_edit(root, "roster digest columns the DS stores=0", "roster digest columns the DS stores=zero")
        found = guard.findings(root)
        self.assertEqual(["F2: no parsable `MEASURED:` line; every figure on this page has to be re-derivable"],
                         found, found)

    def test_an_unextendable_key_is_refused(self) -> None:
        root = stage()
        doc_edit(root, "Kotlin envelope arms refusing a foreign route=2",
                 "Kotlin envelope arms refusing a foreign route=2; commits per second=40")
        self.assertTrue(any(f.startswith("F2:") and "cannot recompute" in f for f in guard.findings(root)))

    def test_the_seven_figures_are_the_ones_a_reader_would_check(self) -> None:
        """Guard against a key drifting out of the line: the census keys and the page's keys are one list."""
        self.assertEqual(7, len(guard.MEASURED_KEYS))
        self.assertEqual(sorted(guard.MEASURED_KEYS), sorted(keys()))

    # ---- F3 — the tick and the guards must agree -------------------------------------------------------------

    def test_an_open_box_while_the_guards_stand_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-005 [IMPL]**", "- [ ] **P04-005 [IMPL]**")
        self.assertTrue(any(f.startswith("F3:") and "still open" in f for f in guard.findings(root)))

    def test_no_checkbox_at_all_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.ROADMAP).read_text(encoding="utf-8")
        _write(root, guard.ROADMAP, "\n".join(l for l in text.split("\n") if "P04-005" not in l or
                                              not l.lstrip().startswith("- [")))
        self.assertTrue(any(f.startswith("F3:") and "neither open nor closed" in f for f in guard.findings(root)))

    def test_the_tick_does_not_survive_a_native_group_id_comparison(self) -> None:
        root = stage()
        edit_all(root, guard.LIFECYCLE, "group_id().as_slice() != group_id", "true || group_id.is_empty()")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F3:") and "not all present" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "the tree gives 0" in f for f in found), found)

    def test_the_tick_does_not_survive_the_epoch_adjacency_check(self) -> None:
        root = stage()
        edit_all(root, guard.LIFECYCLE, "epoch().as_u64().checked_add(1) != Some(accepted_epoch)",
                 "epoch().as_u64() < u64::MAX")
        self.assertTrue(any(f.startswith("F3:") and "adjacency sites 0" in f for f in guard.findings(root)))

    # ---- F4 — the structural facts the prose rests on ---------------------------------------------------------

    def test_the_ds_sequence_has_to_stay_the_cursor(self) -> None:
        """P04-014 moved ordering off the epoch maximum and onto `commit_seq`; the page must follow or fail."""
        root = stage()
        replace_line(root, mig(root), "select coalesce(max(e.commit_seq), 0) + 1",
                     "        select coalesce(max(e.epoch), 0) + 1")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F4:") and "commit_seq" in f for f in found), found)

    def test_an_epoch_maximum_sneaking_back_in_is_a_finding(self) -> None:
        """A second guard: the retired epoch cursor must not reappear beside the sequence."""
        root = stage()
        insert_after(root, mig(root), "select coalesce(max(e.commit_seq), 0) + 1",
                     "    if p_epoch <> coalesce(max(e.epoch) + 1, 1) then\n"
                     "        raise exception 'mls_epoch_conflict' using errcode = 'EM020';\n    end if;")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F4:") and "max(e.epoch) + 1" in f for f in found), found)

    def test_a_leaf_set_that_may_be_empty_breaks_the_pages_fourth_section(self) -> None:
        root = stage()
        replace_line(root, guard.LIFECYCLE, "if committed_leaf_set.is_empty() {", "if false {")
        self.assertTrue(any(f.startswith("F4:") and "empty committed leaf set" in f
                            for f in guard.findings(root)))

    def test_losing_the_roster_ceiling_check_is_named_as_such(self) -> None:
        root = stage()
        edit_all(root, guard.LIFECYCLE, "crate::operational_policy::MlsOperationalConfig::max_group_leaves()",
                 "usize::MAX")
        self.assertTrue(any(f.startswith("F4:") and "max_group_leaves()" in f for f in guard.findings(root)))

    def test_the_uuid_fallback_refusal_has_to_stay_written(self) -> None:
        root = stage()
        replace_line(root, guard.SENDER, "never fall back to the 36-byte conversation UUID representation",
                     "            // fall back to whichever identifier is at hand.")
        self.assertTrue(any(f.startswith("F4:") and "36-byte" in f for f in guard.findings(root)))

    def test_the_second_row_lock_matters_because_the_page_counts_two(self) -> None:
        root = stage()
        edit(root, mig(root), "       and e.commit_hash = lower(p_commit_hash)\n     for update;",
             "       and e.commit_hash = lower(p_commit_hash);")
        edit(root, mig(root), "           and e.commit_seq = p_supersedes_seq\n         for update;",
             "           and e.commit_seq = p_supersedes_seq;")
        self.assertTrue(any(f.startswith("F4:") and "takes 1 row lock" in f for f in guard.findings(root)))

    def test_a_coordinator_that_stops_epoch_checking_the_leaf_set_is_a_finding(self) -> None:
        root = stage()
        replace_line(root, guard.COORDINATOR, "it.epoch == nativeLifecycle.epoch",
                     "                ?.takeIf { true }")
        self.assertTrue(any(f.startswith("F4:") and "epoch-checks" in f for f in guard.findings(root)))

    def test_a_dropped_envelope_arm_moves_the_seventh_figure(self) -> None:
        root = stage()
        replace_line(root, guard.ENVELOPE, "MlsTransportEnvelopeFailure.WrongEpoch)",
                     "                // the arm P04-005 counts was removed by a mutation case")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F4:") and "route-refusal arm" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 1" in f for f in found), found)

    def test_a_refusal_code_the_page_still_advertises_is_a_stale_figure(self) -> None:
        root = stage()
        replace_line(root, mig(root), "raise exception 'mls_commit_hash_mismatch' using errcode = 'EM018';",
                     "        null;")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 8" in f for f in found), found)
        self.assertTrue(any(f.startswith("F3:") and "DS guards complete: False" in f for f in found), found)

    def test_a_roster_column_in_a_later_migration_would_change_the_sixth_figure(self) -> None:
        root = stage()
        self.assertEqual(0, keys()[guard.MEASURED_KEYS[5]])
        _write(root, f"{guard.MIG}/20990101000000_roster_digest.sql",
               "create table public.mls_roster_projections (\n"
               "  roster_digest bytea\n);\n")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 1" in f for f in found), found)

    # ---- F5 — overreach, and the honest sentence next to it -----------------------------------------------------

    def test_a_store_that_verifies_the_roster_is_not_the_one_in_this_tree(self) -> None:
        root = stage()
        doc_edit(root, "## Layer status", "The data plane verifies the roster against the accepted leaf set.\n\n"
                                          "## Layer status")
        self.assertTrue(any(f.startswith("F5:") and "roster" in f for f in guard.findings(root)))

    def test_the_honest_version_of_the_same_words_stays_legal(self) -> None:
        root = stage()
        doc_edit(root, "## Layer status", "The data plane does not verify the roster against the accepted leaf set, "
                                          "and it cannot: no roster is stored.\n\n## Layer status")
        self.assertEqual([], guard.findings(root))

    def test_reading_leaf_count_as_a_digest_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "## Layer status", "In practice leaf_count is the roster digest the store keeps.\n\n"
                                          "## Layer status")
        self.assertTrue(any(f.startswith("F5:") and "counter" in f for f in guard.findings(root)))

    def test_an_absolute_about_replay_is_out_of_scope_even_where_it_reads_true(self) -> None:
        """The gate's third rule needs "impossible to": its own negator list suppresses "cannot"/"can never"."""
        root = stage()
        doc_edit(root, "## Layer status", "A staged commit is impossible to be replayed at all.\n\n"
                                          "## Layer status")
        self.assertTrue(any(f.startswith("F5:") and "P04-009" in f for f in guard.findings(root)))

    # ---- F6 — the same-cursor comparison, counted by compared columns -----------------------------------------

    def test_a_ninth_compared_field_has_to_move_the_prose(self) -> None:
        root = stage()
        insert_after(root, mig(root), "or existing.key_packages <> coalesce(p_key_packages, '{}')",
                     "   or existing.transport_key <> p_transport_key")
        found = guard.findings(root)
        self.assertTrue(any("F6:" in f and "compares 9 field" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 9" in f for f in found), found)

    def test_a_repeated_column_adds_nothing_to_the_count(self) -> None:
        """The figure counts *columns*, so a second clause about a column already compared changes nothing."""
        root = stage()
        self.assertEqual(8, keys()[guard.MEASURED_KEYS[3]])
        insert_after(root, mig(root), "or existing.key_packages <> coalesce(p_key_packages, '{}')",
                     "   or existing.key_packages <> coalesce(p_key_packages, '{}')")
        self.assertEqual(8, guard.measured(root)[guard.MEASURED_KEYS[3]])
        self.assertEqual([], guard.findings(root))

    def test_the_win_is_the_migration_that_defines_the_function_last(self) -> None:
        """A later migration that only GRANTs the function must not become the body the gate reads."""
        before = guard.accept_body(ROOT)
        root = stage()
        self.assertEqual(before, guard.accept_body(root))
        _write(root, f"{guard.MIG}/20990101000001_only_grants.sql",
               "grant execute on function public.accept_mls_group_commit to authenticated;\n")
        self.assertEqual(before, guard.accept_body(root),
                         "a file that mentions the function without defining it must not win")

    # ---- F7 — read-back shape and the layer verdicts ----------------------------------------------------------

    def test_an_unlabelled_read_back_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Live read-back**, `select`-only", "A read-back, `select`-only")
        self.assertTrue(any(f.startswith("F7:") and "Live read-back" in f for f in guard.findings(root)))

    def test_an_undated_read_back_is_not_evidence(self) -> None:
        root = stage()
        doc_edit(root, "on 2026-11-17, reading", "reading")
        self.assertTrue(any(f.startswith("F7:") and "carries no date" in f for f in guard.findings(root)))

    def test_a_read_back_without_the_relation_it_counted_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "(and the column census of\n`public.mls_group_commit_events`):", "(and the column census):")
        self.assertTrue(any(f.startswith("F7:") and "mls_group_commit_events" in f for f in guard.findings(root)))

    def test_a_read_back_that_names_no_project_ref_cannot_be_rechecked(self) -> None:
        root = stage()
        doc_edit(root, "against project `wflcfgmqwymgqnuuxwqc`", "against the project")
        self.assertTrue(any(f.startswith("F7:") and "project ref" in f for f in guard.findings(root)))

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        doc_edit(root, "`unit-test`: ran on 2026-11-17 —", "`unit-test`: ran —")
        self.assertTrue(any("unit-test" in f and "cites no date" in f for f in guard.findings(root)))

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        doc_edit(root, "`probe`: not run; the experiment", "`probe` is discussed in §5.")
        self.assertTrue(any("carries no verdict for `probe`" in f for f in guard.findings(root)))

    def test_a_write_read_back_is_refused_however_fresh_it_is(self) -> None:
        root = stage()
        doc_edit(root, "**Live read-back**, `select`-only", "**Live read-back**, run with `update` first")
        self.assertTrue(any(f.startswith("F7:") and "select" in f for f in guard.findings(root)))

    def test_an_admission_does_not_need_a_count(self) -> None:
        """The negation branch runs first: `device`: none … is legal precisely because it admits nothing ran."""
        root = stage()
        doc_edit(root, "`device`: none — the replay question", "`device`: unobserved — the replay question")
        self.assertEqual([], guard.findings(root))


if __name__ == "__main__":
    unittest.main(verbosity=2)
