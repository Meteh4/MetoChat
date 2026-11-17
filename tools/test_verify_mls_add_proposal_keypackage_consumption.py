"""Mutation cases for the Add-consumption gate (roadmap P04-006, a box this gate closed on measurement).

Three kinds of case, and the third is the reason this gate exists at all:

  * break a guard in a copy of the tree and expect the tick to be challenged (F2 + F3);
  * edit only the page and expect the stale figure or the missing clause to be named (F1, F2, F6, F7);
  * turn a measured *absence* into a presence and expect the page to be told: 0 lifecycle predicates in the claim
    RPC, 0 conversation columns on the mailbox, 0 standalone proposals. A page that records an absence goes stale
    in the quiet direction — the code changes, the sentence stays, and nothing about the box looks wrong.

The witnesses at the end matter as much as the reds: an honest re-wording of an overreaching sentence, an extra
`and` nested inside the store's `exists (…)`, and a later migration that only GRANTs the function must all leave the
gate green. A check that fires on those is not measuring the tree.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-add-proposal-keypackage-consumption.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_add_proposal_keypackage_consumption", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (guard.DOC, guard.ROADMAP, guard.LIFECYCLE, guard.SEND, guard.COORDINATOR, guard.CODEC,
           guard.REJECTION, guard.DIRSOURCE)
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-add-consumption-"))
    for rel in SOURCES:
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


def accept_rel(root: Path) -> str:
    return f"{guard.MIG}/{guard.winner_body(root, guard.ACCEPT_FN)[0]}"


def claim_rel(root: Path) -> str:
    return f"{guard.MIG}/{guard.winner_body(root, guard.CLAIM_FN)[0]}"


def add_migration(root: Path, name: str, body: str) -> Path:
    return _write(root, f"{guard.MIG}/{name}", body.strip() + "\n")


def keys(root: Path = ROOT) -> dict[str, int]:
    return guard.measured(root)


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
        got = keys()
        stated = guard.parse_measured((ROOT / guard.DOC).read_text(encoding="utf-8"))
        self.assertEqual(got, stated)
        self.assertEqual(list(guard.MEASURED_KEYS), list(got))

    def test_the_measured_line_wraps_and_still_parses_all_eight(self) -> None:
        raw = (ROOT / guard.DOC).read_text(encoding="utf-8")
        block = raw.split("MEASURED:", 1)[1].split("\n\n", 1)[0]
        self.assertIn("\n", block, "this case only means something while the block actually wraps")
        self.assertEqual(8, len(guard.parse_measured(raw)))

    def test_a_missing_page_is_a_finding_not_a_pass(self) -> None:
        root = stage()
        (root / guard.DOC).unlink()
        self.assertTrue(any("is missing" in f for f in guard.findings(root)))

    def test_a_file_the_page_never_cites_can_be_edited_freely(self) -> None:
        root = stage()
        _write(root, "docs/security/unrelated.md", "nothing this gate reads\n")
        self.assertEqual([], guard.findings(root))

    # ---- F1 — clauses, citations, the Box line ---------------------------------------------------------------

    def test_dropping_a_borrowed_citation_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`tools/verify-key-package-claim-semantics.py`", "the claim-semantics ratchet")
        self.assertTrue(any(f.startswith("F1:") and "claim-semantics" in f for f in guard.findings(root)))

    def test_losing_the_scope_wording_in_the_box_line_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**closed by measurement on 2026-11-17 for its acceptance text.**", "**closed.**")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F1:") and "closed by measurement" in f for f in found), found)

    def test_a_box_line_that_says_both_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Box:** P04-006 —", "**Box:** P04-006 — the work is still open;")
        self.assertTrue(any(f.startswith("F1:") and "both closed and open" in f for f in guard.findings(root)))

    def test_a_missing_clause_group_is_named_by_its_own_label(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, "parse_device_binding", "the identity projection parse")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F1:") and "the credential chain is enumerated" in f for f in found),
                        found)

    def test_dropping_a_lifecycle_state_from_the_prose_is_a_finding(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, "`legacy_only`", "`other`")
        found = guard.findings(root)
        self.assertTrue(any("F1:" in f and "state space" in f for f in found), found)
        self.assertTrue(any("F4:" in f and "legacy_only" in f for f in found), found)

    # ---- F2 — every figure is re-derived ---------------------------------------------------------------------

    def test_a_stale_figure_names_both_numbers(self) -> None:
        root = stage()
        doc_edit(root, "refusal branches inside that decode boundary=9", "refusal branches inside that decode "
                                                                         "boundary=11")
        self.assertTrue(any("F2:" in f and "on the page but the tree gives 9" in f for f in guard.findings(root)))

    def test_an_unparsable_value_is_one_finding_about_the_line(self) -> None:
        root = stage()
        doc_edit(root, "conversation or group columns on the KeyPackage mailbox=0",
                 "conversation or group columns on the KeyPackage mailbox=none")
        self.assertEqual(["F2: no parsable `MEASURED:` line; every figure on this page has to be re-derivable"],
                         guard.findings(root))

    def test_a_key_this_gate_cannot_recompute_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "native production sites that build an Add commit=1",
                 "native production sites that build an Add commit=1; welcomessent=3")
        self.assertTrue(any(f.startswith("F2:") and "do not match the gate" in f for f in guard.findings(root)))

    # ---- F3 — the tick and the guards must agree -------------------------------------------------------------

    def test_an_open_box_while_the_guards_stand_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-006 [IMPL]**", "- [ ] **P04-006 [IMPL]**")
        self.assertTrue(any(f.startswith("F3:") and "still open" in f for f in guard.findings(root)))

    def test_no_checkbox_at_all_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.ROADMAP).read_text(encoding="utf-8")
        _write(root, guard.ROADMAP, "\n".join(l for l in text.split("\n")
                                              if not ("P04-006" in l and l.lstrip().startswith("- ["))))
        self.assertTrue(any(f.startswith("F3:") and "neither open nor closed" in f for f in guard.findings(root)))

    def test_the_tick_does_not_survive_the_add_site(self) -> None:
        root = stage()
        edit_all(root, guard.LIFECYCLE, "group\n            .add_members(&staged_provider", "group\n            "
                                                                                            ".add_membersX(&staged_"
                                                                                            "provider")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F3:") and "Add sites 0" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 0" in f for f in found), found)

    # ---- F4 — the structural facts, and the absences -----------------------------------------------------------

    def test_losing_a_credential_step_is_both_a_stale_figure_and_a_broken_guard(self) -> None:
        """The ciphersuite step, not the binding parse: `parse_device_binding(basic.identity())` appears twice in
        this file, once here and once in the leaf-set projection, and a case that edited the second would be grading
        a function the page never cites."""
        root = stage()
        replace_line(root, guard.LIFECYCLE, "package.ciphersuite() != CIPHERSUITE",
                     "            if false {")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 4" in f for f in found), found)
        self.assertTrue(any(f.startswith("F3:") and "validation steps 4/5" in f for f in found), found)

    def test_the_add_commit_still_has_to_be_built_against_the_staged_provider(self) -> None:
        root = stage()
        edit(root, guard.LIFECYCLE, ".add_members(&staged_provider, &signing_key, &new_packages)",
             ".add_members(&self.durable_provider, &signing_key, &new_packages)")
        self.assertTrue(any(f.startswith("F4:") and "staged provider" in f for f in guard.findings(root)))

    def test_the_package_blob_has_to_be_zeroed_at_the_boundary(self) -> None:
        root = stage()
        replace_line(root, guard.SEND, "ZeroizingBytes(member_key_packages)",
                     "        let member_key_packages = member_key_packages;")
        self.assertTrue(any(f.startswith("F4:") and "zeroes the incoming package blob" in f
                            for f in guard.findings(root)))

    def test_losing_the_client_dedupe_step_is_named(self) -> None:
        root = stage()
        replace_line(root, guard.COORDINATOR, "distinctBy { it.accountId to it.deviceId }",
                     "                .distinct()")
        self.assertTrue(any(f.startswith("F4:") and "one-row-per-device" in f for f in guard.findings(root)))

    def test_losing_a_codec_guard_is_named(self) -> None:
        root = stage()
        replace_line(root, guard.CODEC, "packageCount !in 0..64", "if (packageCount < 0) return null")
        self.assertTrue(any(f.startswith("F4:") and "codec guard" in f for f in guard.findings(root)))

    def test_a_lifecycle_check_added_to_the_claim_breaks_the_pages_admission(self) -> None:
        root = stage()
        insert_after(root, claim_rel(root), "and p.key_package = p_key_package",
                     "       and exists (select 1 from public.mls_devices d where d.device_id = p.device_id and "
                     "d.lifecycle = 'active')")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F4:") and "now mentions `lifecycle`" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 3" in f for f in found), found)

    def test_a_conversation_column_on_the_mailbox_moves_the_seventh_figure(self) -> None:
        root = stage()
        add_migration(root, "20990101000000_mailbox_conversation.sql",
                      "alter table public.mls_key_packages add column if not exists conversation_id uuid;")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 1" in f for f in found), found)
        self.assertTrue(any(f.startswith("F4:") and "defines 10" in f for f in found), found)

    def test_a_standalone_proposal_builder_would_move_the_eighth_figure(self) -> None:
        root = stage()
        insert_after(root, guard.LIFECYCLE, "let packages = decode_key_packages(member_key_packages)?;",
                     "        let _standalone = group.create_add_proposals(&staged_provider, &signing_key, &[]);")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 1" in f for f in found), found)
        self.assertTrue(any(f.startswith("F3:") and "proposal sites 1" in f for f in found), found)

    def test_the_page_must_follow_the_mailbox_column_list(self) -> None:
        root = stage()
        doc_edit(root, "claimed_at, created_at, expires_at`", "claimed_at, created_at`")
        self.assertTrue(any(f.startswith("F4:") and "columns" in f for f in guard.findings(root)))

    def test_the_ee024_rows_are_counted_in_the_client_not_assumed(self) -> None:
        root = stage()
        replace_line(root, guard.REJECTION, "AcceptPackageUnavailable(\"accept_mls_group_commit\"",
                     "    // AcceptPackageUnavailable removed by a mutation case")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 1" in f for f in found), found)

    def test_the_claim_keeps_its_unclaimed_guard_for_the_sibling_ratchet(self) -> None:
        root = stage()
        edit(root, claim_rel(root), "       and p.claimed_at is null\n", "")
        self.assertTrue(any(f.startswith("F4:") and "claimed_at is null" in f for f in guard.findings(root)))

    def test_the_lifecycle_read_comment_is_the_listings_own_contract(self) -> None:
        root = stage()
        replace_line(root, guard.DIRSOURCE, "Public, unclaimed KeyPackages for active devices",
                     "    /** Whatever the mailbox has. */")
        self.assertTrue(any(f.startswith("F4:") and "active-only" in f for f in guard.findings(root)))

    def test_a_later_redefinition_becomes_the_winner_the_gate_reads(self) -> None:
        """The gate reads the *last* definition, so a future migration cannot soften an earlier one unnoticed."""
        root = stage()
        self.assertEqual(2, keys(root)[guard.MEASURED_KEYS[4]])
        add_migration(root, "20990101000001_claim_gates_lifecycle.sql",
                      "create or replace function public.claim_mls_key_package(p_device_id text, p_key_version "
                      "integer, p_key_package text)\nreturns text\nlanguage plpgsql\nsecurity definer\nset "
                      "search_path = ''\nas $$\ndeclare\n    me uuid := auth.uid();\nbegin\n    if not exists "
                      "(select 1 from public.mls_devices d where d.device_id = p_device_id and d.lifecycle = "
                      "'active') then\n        raise exception 'device_not_active' using errcode = 'EM025';\n    "
                      "end if;\n    return null;\nend;\n$$;")
        found = guard.findings(root)
        self.assertEqual(3, guard.measured(root)[guard.MEASURED_KEYS[4]], "the new winner added a lifecycle gate")
        self.assertTrue(any(f.startswith("F4:") and "now mentions `lifecycle`" in f for f in found), found)

    # ---- F5 — overreach, and the honest sentence next to it ---------------------------------------------------

    def test_a_claim_that_checks_lifecycle_is_not_the_one_in_this_tree(self) -> None:
        root = stage()
        doc_edit(root, "**Layer status.**", "The claim RPC checks the device lifecycle before it marks a row.\n\n"
                                          "**Layer status.**")
        self.assertTrue(any(f.startswith("F5:") and "claim RPC" in f for f in guard.findings(root)))

    def test_the_honest_version_of_the_same_words_stays_legal(self) -> None:
        root = stage()
        doc_edit(root, "**Layer status.**", "The claim RPC does not check the device lifecycle, and the store "
                                          "checks it later.\n\n**Layer status.**")
        self.assertEqual([], guard.findings(root))

    def test_the_store_does_not_verify_a_signature(self) -> None:
        root = stage()
        doc_edit(root, "**Layer status.**", "The store validates the leaf signature before it records the "
                                          "commit.\n\n**Layer status.**")
        self.assertTrue(any(f.startswith("F5:") and "exact package bytes" in f for f in guard.findings(root)))

    def test_no_completeness_promise(self) -> None:
        root = stage()
        doc_edit(root, "**Layer status.**", "Every eligible device is added by this path.\n\n**Layer status.**")
        self.assertTrue(any(f.startswith("F5:") and "inner join" in f for f in guard.findings(root)))

    def test_no_standalone_proposal_claim(self) -> None:
        root = stage()
        doc_edit(root, "**Layer status.**", "This tree implements Add proposals for offline members.\n\n"
                                          "**Layer status.**")
        self.assertTrue(any(f.startswith("F5:") and "standalone-proposal form" in f for f in guard.findings(root)))

    def test_a_quoted_absence_in_prose_is_not_read_as_a_claim(self) -> None:
        """The lint runs on prose with code spans removed; a backticked needle is a quote of the tree, not a claim."""
        root = stage()
        doc_edit(root, "**Layer status.**", "The `lifecycle` predicate is absent from `claim_mls_key_package`, which "
                                          "is why the claim cannot check the device lifecycle at all.\n\n"
                                          "**Layer status.**")
        self.assertEqual([], guard.findings(root))

    # ---- F6 — top-level predicates, not `and` keywords --------------------------------------------------------

    def test_a_sixth_top_level_predicate_has_to_move_the_prose(self) -> None:
        root = stage()
        insert_after(root, accept_rel(root), "               and p.claimed_at is null",
                     "               and p.created_at is not null")
        found = guard.findings(root)
        self.assertTrue(any(f.startswith("F6:") and "6 top-level predicate" in f for f in found), found)
        self.assertTrue(any(f.startswith("F2:") and "on the page but the tree gives 6" in f for f in found), found)

    def test_an_extra_and_nested_in_the_exists_does_not_count(self) -> None:
        root = stage()
        before = keys(root)[guard.MEASURED_KEYS[3]]
        insert_after(root, accept_rel(root), "                   where cp.conversation_id = p_conversation_id "
                                            "and cp.user_id = p.user_id",
                     "                     and cp.role = 'member'")
        self.assertEqual(before, guard.measured(root)[guard.MEASURED_KEYS[3]])
        self.assertEqual([], guard.findings(root))

    def test_the_consume_block_is_where_the_predicates_live(self) -> None:
        """The sender-device `lifecycle = 'active'` check sits outside the loop and must not be counted here."""
        _, body = guard.winner_body(ROOT, guard.ACCEPT_FN)
        self.assertEqual(2, len(guard.LIFECYCLE_EQ.findall(body)))
        self.assertEqual(1, len(guard.LIFECYCLE_EQ.findall(guard.consume_block(body))))

    # ---- F7 — read-back shape and the layer verdicts ----------------------------------------------------------

    def test_an_unlabelled_read_back_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Live read-back**, `select`-only", "A read-back, `select`-only")
        self.assertTrue(any(f.startswith("F7:") and "Live read-back" in f for f in guard.findings(root)))

    def test_an_undated_read_back_is_not_evidence(self) -> None:
        root = stage()
        doc_edit(root, "tables they touch. Deployed:", "tables they touch, deployed:")
        doc_edit(root, "on 2026-11-17, reading", "reading")
        self.assertTrue(any(f.startswith("F7:") and "carries no date" in f for f in guard.findings(root)))

    def test_a_read_back_that_drops_one_rpc_name_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`claim_mls_key_package` 3558", "the claim function 3558")
        self.assertTrue(any(f.startswith("F7:") and "claim_mls_key_package" in f for f in guard.findings(root)))

    def test_a_read_back_that_names_no_project_ref_cannot_be_rechecked(self) -> None:
        root = stage()
        doc_edit(root, "against project `wflcfgmqwymgqnuuxwqc`", "against the project")
        self.assertTrue(any(f.startswith("F7:") and "project ref" in f for f in guard.findings(root)))

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        doc_edit(root, "the last recorded run (2026-11-17) of", "the last recorded run of")
        self.assertTrue(any("cargo" in f and "cites no date" in f for f in guard.findings(root)))

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        doc_edit(root, "`probe`: not run; the SQL-shaped", "the SQL-shaped")
        self.assertTrue(any("carries no verdict for `probe`" in f for f in guard.findings(root)))

    def test_a_write_read_back_is_refused_however_fresh_it_is(self) -> None:
        root = stage()
        doc_edit(root, "**Live read-back**, `select`-only", "**Live read-back**, run with `update` first")
        self.assertTrue(any(f.startswith("F7:") and "select" in f for f in guard.findings(root)))

    def test_an_admission_does_not_need_a_count(self) -> None:
        root = stage()
        doc_edit(root, "`device`: none — the experiment", "`device`: unobserved — the experiment")
        self.assertEqual([], guard.findings(root))


if __name__ == "__main__":
    unittest.main(verbosity=2)
