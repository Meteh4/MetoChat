"""Mutation cases for the ADR 0068 group-lifecycle gate.

The record makes one argument in six sections: the lifecycle is eight definitions the DS can be audited through,
the two authority tracks do not touch the same rows, and MLS buys authenticity rather than metadata confidentiality.
Every link is a fact about a migration body, so almost every case here breaks a link *in the tree* and expects the
finding that describes it — a case that only edits prose proves the gate can read a file, not that it can notice the
world changing.

Three cases exist because of how this gate and its neighbours behaved while being written: the writer census is what
made the record add an eighth row (a trigger writes `mls_conversation_groups`), the read-only exemption is checked
rather than trusted because an unchecked whitelist is how a rule stops being a rule, and `edit_in_function` scopes
every needle to one function body because `role = 'admin'` and the `insert_group_membership_event` call both occur in
more than one function of the same migration — an unscoped first-occurrence edit would have mutated `set_group_photo`
and reported success.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-group-lifecycle-adr.py")
SPEC = importlib.util.spec_from_file_location("verify_group_lifecycle_adr", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
LIFECYCLE = "supabase/migrations/20261114143610_mls_group_lifecycle.sql"
HARDENING = "supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
MEMBERSHIP = "supabase/migrations/20261015120800_group_photos_and_membership_events.sql"
REDACTION = "supabase/migrations/20270118130800_mls_group_commit_welcome_redaction.sql"
REL = [guard.DOC, guard.ROADMAP, LIFECYCLE, HARDENING, MEMBERSHIP, REDACTION]
STAGED: list[Path] = []


def stage() -> Path:
    """A temp copy of the files the gate reads — including the whole migration directory, because the gate's
    numbers are a *replay* over it and a partial tree would test the fixture rather than the tree."""
    root = Path(tempfile.mkdtemp(prefix="group-lifecycle-"))
    for rel in REL:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    keep = {Path(r).name for r in (LIFECYCLE, HARDENING, MEMBERSHIP, REDACTION)}
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        if extra.name not in keep:
            shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def _path(root: Path, rel: str) -> Path:
    return root / rel


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    path = _path(root, rel)
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    path = _path(root, rel)
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new), encoding="utf-8")
    return root


def edit_span(root: Path, rel: str, pattern: str, new: str) -> Path:
    path = _path(root, rel)
    text = path.read_text(encoding="utf-8")
    hit = re.search(pattern, text)
    assert hit, f"pattern found nothing in {rel}: {pattern[:60]!r}"
    path.write_text(text[: hit.start()] + new + text[hit.end():], encoding="utf-8")
    return root


def function_span(text: str, name: str) -> tuple[int, int]:
    """(start, end) of the winning-ish definition of `public.name` in one file: from its `create or replace` header
    to the `$$;` that closes it, or to the next function."""
    hits = list(re.finditer(r"create or replace function public\." + re.escape(name) + r"\s*\(", text, re.I))
    assert hits, f"{name} is not defined in this file"
    start = hits[-1].start()
    end = text.find("$$;", start)
    nxt = re.search(r"\ncreate or replace function public\.", text[start + 10:], re.I)
    limit = start + 10 + nxt.start() if nxt else len(text)
    return start, min(end if end > 0 else limit, limit)


def edit_in_function(root: Path, rel: str, name: str, old: str, new: str) -> Path:
    """Replace `old` with `new` where it occurs exactly once inside `public.name`'s body."""
    path = _path(root, rel)
    text = path.read_text(encoding="utf-8")
    start, end = function_span(text, name)
    body = text[start:end]
    assert body.count(old) == 1, (
        f"needle must occur once inside {name}(): {old[:60]!r} (found {body.count(old)})")
    offset = start + body.index(old)
    path.write_text(text[:offset] + new + text[offset + len(old):], encoding="utf-8")
    return root


def add_migration(root: Path, name: str, body: str) -> Path:
    path = root / guard.MIG / name
    path.write_text(body.strip() + "\n", encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- the baseline: the record and the gate agree with the real tree -------------------------------

    def test_the_real_record_passes_the_real_gate(self) -> None:
        self.assertEqual([], guard.findings(ROOT))

    def test_a_missing_record_has_no_fallback(self) -> None:
        root = stage()
        (_path(root, guard.DOC)).unlink()
        found = guard.findings(root)
        self.assertTrue(any("is missing" in f for f in found), found)

    # ---- A3: the writer census, which is the rule that changed the record ------------------------------

    def test_a_new_writer_of_the_mls_tables_is_a_finding(self) -> None:
        root = stage()
        add_migration(root, "20270301000000_sneaky_writer.sql", """
            create or replace function public.sneak_mls_directory_row(p_conversation_id uuid)
            returns void language plpgsql security definer set search_path = '' as $$
            begin
                insert into public.mls_group_commit_events (conversation_id, group_id, epoch, commit,
                    commit_hash, welcome, sender_user_id, sender_device_id)
                values (p_conversation_id, 'g', 9, 'c', '0123456789012345678901234567890123456789012345678901234567890123',
                        'w', auth.uid(), '00000000-0000-4000-8000-000000000000');
            end;
            $$;
            """)
        found = guard.findings(root)
        self.assertTrue(any("sneak_mls_directory_row" in f and "no lifecycle stage names it" in f for f in found),
                        found)

    def test_a_membership_row_writing_an_mls_table_breaks_the_tracks(self) -> None:
        root = stage()
        edit_in_function(root, MEMBERSHIP, "remove_group_member",
                         "    perform public.insert_group_membership_event(",
                         "    insert into public.mls_group_commit_acknowledgements (receipt_id, user_id, device_id,\n"
                         "        group_id, epoch, commit_hash)\n"
                         "        values (gen_random_uuid(), me, '00000000-0000-4000-8000-000000000000', 'g', 1,\n"
                         "        '0123456789012345678901234567890123456789012345678901234567890123');\n"
                         "    perform public.insert_group_membership_event(")
        found = guard.findings(root)
        self.assertTrue(any("membership-track row and yet writes an MLS directory table" in f for f in found), found)

    def test_the_read_only_exemption_cannot_outlive_its_fact(self) -> None:
        root = stage()
        edit_in_function(root, REDACTION, "get_mls_group_commit_events",
                         "        raise exception 'group_commit_page_invalid' using errcode = 'EE029';",
                         "        insert into public.mls_conversation_groups (conversation_id, group_id, created_by)\n"
                         "            values (p_conversation_id, 'g', me);\n"
                         "        raise exception 'group_commit_page_invalid' using errcode = 'EE029';")
        found = guard.findings(root)
        self.assertTrue(any("read-only exemption is stale" in f for f in found), found)

    # ---- A3: every other number, one tree mutation each ------------------------------------------------

    def test_a_role_check_added_to_an_mls_track_body_expires_the_record(self) -> None:
        root = stage()
        edit_in_function(root, HARDENING, "accept_mls_group_commit",
                         "        raise exception 'device_not_active' using errcode = 'EE025';",
                         "        if (select cp.role from public.conversation_participants cp\n"
                         "             where cp.conversation_id = p_conversation_id and cp.user_id = me) <> 'admin' then\n"
                         "            null;\n"
                         "        end if;\n"
                         "        raise exception 'device_not_active' using errcode = 'EE025';")
        found = guard.findings(root)
        self.assertTrue(any("`MLS-track lifecycle functions naming an admin role in their body` reads 0 but the "
                            "tree gives 1" in f for f in found), found)

    def test_a_membership_function_losing_its_admin_test_is_reported(self) -> None:
        root = stage()
        edit_in_function(root, MEMBERSHIP, "add_group_members", "          and participant.role = 'admin'\n", "")
        found = guard.findings(root)
        self.assertTrue(any("`membership-track functions whose body tests an admin role` reads 3 but the tree "
                            "gives 2" in f for f in found), found)

    def test_a_proposal_lane_added_anywhere_kills_section_2(self) -> None:
        root = stage()
        add_migration(root, "20270301000100_proposal_lane.sql", """
            create or replace function public.stage_mls_proposal(p_conversation_id uuid, p_proposal text)
            returns void language sql security definer set search_path = '' as $$
                select 1;
            $$;
            """)
        found = guard.findings(root)
        self.assertTrue(any("`migrations defining a proposal lane` reads 0 but the tree gives 1" in f for f in found),
                        found)

    def test_a_leaf_count_decrement_discharges_the_high_water_claim(self) -> None:
        root = stage()
        add_migration(root, "20270301000200_leaf_decrement.sql", """
            -- top-level, so the writer census stays quiet and only A3's counter moves
            update public.mls_conversation_groups set leaf_count = leaf_count - 1 where group_id <> '';
            """)
        found = guard.findings(root)
        self.assertTrue(any("`leaf_count decrements in the migration tree` reads 0 but the tree gives 1" in f
                            for f in found), found)

    def test_a_client_callable_ownership_transfer_is_a_finding(self) -> None:
        root = stage()
        add_migration(root, "20270301000300_handoff_exposed.sql", """
            grant execute on function public.handoff_mls_group_creator_before_profile_delete() to authenticated;
            """)
        found = guard.findings(root)
        self.assertTrue(any("`client-callable group ownership-transfer RPCs` reads 0 but the tree gives 1" in f
                            for f in found), found)

    def test_a_fifth_table_written_by_the_admit_stage_moves_both_measures(self) -> None:
        root = stage()
        edit_in_function(root, LIFECYCLE, "get_or_create_mls_group", "    if value is null then",
                         "    delete from public.mls_group_commit_events where conversation_id = p_conversation_id;\n"
                         "    if value is null then")
        found = guard.findings(root)
        self.assertTrue(any("A2: the lifecycle table no longer matches" in f for f in found), found)
        self.assertTrue(any("tables written inside accept_mls_group_commit" in f or "lifecycle table" in f
                            for f in found), found)

    # ---- A2: the table is regenerated, not summarised ---------------------------------------------------

    def test_a_redefinition_that_changes_a_refusal_code_moves_the_table(self) -> None:
        root = stage()
        edit_in_function(root, HARDENING, "accept_mls_group_commit",
                         "raise exception 'mls_epoch_conflict' using errcode = 'EM020';",
                         "raise exception 'mls_epoch_conflict' using errcode = 'EM027';")
        found = guard.findings(root)
        self.assertTrue(any("A2:" in f and "row(s) differ" in f for f in found), found)

    def test_the_page_may_not_keep_a_stale_row_after_a_redefinition(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\| MLS \| `get_mls_group_commit_events` \| `20270118130800[^|]*\|",
                  "| MLS | `get_mls_group_commit_events` | `20261114143610_mls_group_lifecycle.sql` |")
        found = guard.findings(root)
        self.assertTrue(any("A2:" in f and "row(s) differ" in f for f in found), found)

    def test_losing_the_generated_markers_is_its_own_finding(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, guard.BEGIN, "<!-- table maintained by hand -->")
        found = guard.findings(root)
        self.assertTrue(any("lost the generated-block markers" in f for f in found), found)

    # ---- A4: the acceptance, and the claim the box forbids ----------------------------------------------

    def test_the_acceptance_clause_may_not_be_dropped(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*MLS hides nothing about group membership or delivery timing from the "
                                   r"Delivery Service\.\*\*",
                  "**The DS is trusted with what it already stores.**")
        found = guard.findings(root)
        self.assertTrue(any("A4: the acceptance clause is gone" in f for f in found), found)

    def test_a_sentence_claiming_metadata_confidentiality_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"The one place the project deliberately narrows what the DS hands out",
                  "MLS hides group membership from the Delivery Service, which is why a roster stays private. "
                  "The one place the project deliberately narrows what the DS hands out")
        found = guard.findings(root)
        self.assertTrue(any("A4:" in f and "metadata-confidentiality" in f for f in found), found)

    def test_the_negated_form_is_legal_where_it_was_written(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"Nothing in this section is a promise about timing",
                  "MLS does not hide membership from the Delivery Service; §5 says so, and the reader should not "
                  "read the opposite into §4. Nothing in this section is a promise about timing")
        self.assertEqual([], guard.findings(root))

    def test_an_unknown_or_soft_number_on_the_data_line_is_refused(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"client-callable group ownership-transfer RPCs = 0;",
                  "client-callable group ownership-transfer RPCs = 0; a figure nobody derives = 7;")
        self.assertTrue(any("not a figure this gate can re-derive" in f for f in guard.findings(root)))
        root = stage()
        edit_span(root, guard.DOC, r"tables written inside accept_mls_group_commit = 3",
                  "tables written inside accept_mls_group_commit = three")
        found = guard.findings(root)
        self.assertTrue(any("not an integer after `tables written inside accept_mls_group_commit`" in f
                            for f in found), found)
        self.assertEqual(1, len([f for f in found if "MEASURED" in f]),
                         "a line that will not parse is one finding about the line, not one finding per key")

    # ---- A5: the metadata half is conditional on the code it describes ----------------------------------

    def test_removing_the_welcome_redaction_is_a_finding(self) -> None:
        root = stage()
        # both occurrences — the select list and the guard around it — because the gate reads the predicate, not
        # the line it happens to sit on
        edit_all(root, REDACTION, "e.recipient_device_ids && my_devices", "true")
        found = guard.findings(root)
        self.assertTrue(any("A5:" in f and "no longer redacts" in f for f in found), found)

    # ---- A6: the roadmap, and the box the record keeps open ---------------------------------------------

    def test_an_unchecked_box_while_the_record_exists_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-001 [IMPL]**", "- [ ] **P04-001 [IMPL]**")
        self.assertTrue(any("still has P04-001 unchecked" in f for f in guard.findings(root)))

    def test_a_closing_note_must_name_the_gate(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "`tools/verify-group-lifecycle-adr.py`", "`a gate`")
        self.assertTrue(any("must name both" in f for f in guard.findings(root)))

    def test_p04_068_may_not_be_ticked_while_the_tree_has_no_remove_path(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [ ] **P04-068", "- [x] **P04-068")
        self.assertTrue(any("P04-068 is checked while the tree still produces no leaf-evicting commit" in f
                            for f in guard.findings(root)))

    # ---- A8: the live read-back has to be a read-back ----------------------------------------------------

    def test_an_undated_live_read_is_not_a_measurement(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*Live read-back \(2026-11-17,", "**Live read-back (")
        found = guard.findings(root)
        self.assertTrue(any("A8:" in f and "carries no date" in f for f in found), found)

    def test_a_live_read_and_an_admission_of_none_cannot_coexist(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"The\s+figures were read from `supabase/migrations/`",
                  "No live catalog read was made, and none was run. The figures were read from `supabase/migrations/`")
        found = guard.findings(root)
        self.assertTrue(any("A8:" in f and "one of the two is stale" in f for f in found), found)

    def test_a_record_with_no_live_read_must_say_so(self) -> None:
        root = stage()
        text = _path(root, guard.DOC).read_text(encoding="utf-8")
        start = text.find(guard.LIVE_MARKER)
        stop = text.find("## Decision authority", start)
        assert 0 < start < stop
        stripped = (text[:start].rstrip() + "\n\n" + text[stop:]).replace(
            "The figures were read from `supabase/migrations/` and then re-checked against the deployed catalog ",
            "")
        _path(root, guard.DOC).write_text(stripped, encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("A8:" in f and "neither reports a live catalog read" in f for f in found), found)

    # ---- A7: the scope admission ------------------------------------------------------------------------

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`unit-test`: the tools suite ran on 2026-11-17 \(`Ran \d+ tests`, OK\)",
                  "`unit-test`: the tools suite passes")
        found = guard.findings(root)
        self.assertTrue(any("unit-test" in f and "reads as a run" in f for f in found), found)

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`cargo`: no run;", "cargo is not mentioned by label here;")
        found = guard.findings(root)
        self.assertTrue(any("carries no verdict for `cargo`" in f for f in found), found)

    def test_the_block_itself_must_exist(self) -> None:
        root = stage()
        i = _path(root, guard.DOC).read_text(encoding="utf-8").find(guard.STATUS_MARKER)
        text = _path(root, guard.DOC).read_text(encoding="utf-8")
        _path(root, guard.DOC).write_text(text[:i - 20].rstrip() + "\n", encoding="utf-8")
        self.assertTrue(any("Layer status" in f for f in guard.findings(root)))


if __name__ == "__main__":
    unittest.main()
