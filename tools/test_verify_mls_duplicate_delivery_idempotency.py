"""Mutation cases for the P04-009 gate (what a duplicate MLS delivery meets before it mutates state twice).

The box is **closed by measurement**, so the red set runs in both directions: break a guard the tick rests on and F3
must challenge the tick; move the tick without the code and F3 must challenge the page. Four of the ten figures count
*absences* — a replay branch that writes 0 application rows, a native replay branch that flushes 0 times, a proposal
class with 0 ingestion sites, a deployed schema with 0 proposal relations — so this suite installs each presence,
because a stale zero on a closed box reads as a finished design rather than as a measurement.

The witnesses matter as much as the reds. An honest re-wording, a bare cite that inherits the file named on its line,
a line inserted at the top of `storage.rs` with every cite renumbered, and a `#[test]` added to the crate with the
page's cargo figure moved to match, must all leave the gate green. A check that fires on those is anchoring the page
to its own history instead of to the tree.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-duplicate-delivery-idempotency.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_duplicate_delivery_idempotency", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (guard.DOC, guard.ROADMAP, guard.BASELINE, guard.HANDOFF, guard.ATOMIC, guard.STORE, guard.JOURNAL,
           guard.JSTORE, guard.RECOV, guard.COORD, guard.ACK, guard.LEAF, guard.SENDER, guard.REJECT, guard.PROC,
           guard.REPO, guard.DI, guard.ADAPTER, guard.SERADAPTER, guard.PROBE, guard.LIFECYCLE, guard.RECEIVE,
           guard.STORAGE, guard.SEND, guard.MARKER_ENT, guard.EVENT_ENT, guard.JOURNAL_ENT, guard.JOURNAL_DAO,
           "supabase/migrations/20261008200000_messaging.sql") + guard.SQL_FILES
STAGED: list[Path] = []
K = guard.MEASURED_KEYS


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-dedup-"))
    for rel in SOURCES:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    for extra in sorted((ROOT / guard.NATIVE_DIR).glob("*.rs")):
        shutil.copy2(extra, root / guard.NATIVE_DIR / extra.name)
    STAGED.append(root)
    return root


def _write(root: Path, rel: str, text: str) -> Path:
    (root / rel).write_text(text, encoding="utf-8")
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:70]!r}"
    return _write(root, rel, text.replace(old, new, 1))


def doc_edit(root: Path, old: str, new: str) -> Path:
    """Edit the page by its *words*, not its line breaks.

    The page is hard-wrapped, and a case that pins a needle across a line break fails the moment the prose is
    re-flowed for a different reason. Matching on whitespace-flexible words keeps the cases about the claims.
    """
    text = (root / guard.DOC).read_text(encoding="utf-8")
    pattern = r"\s+".join(map(re.escape, old.split()))
    hit = re.search(pattern, text)
    assert hit, f"words gone from the page: {old[:70]!r}"
    return _write(root, guard.DOC, text[:hit.start()] + new + text[hit.end():])


def say(root: Path, sentence: str) -> Path:
    """Add a standalone paragraph right after §1's table, so an overreach case tests one sentence and nothing else."""
    return doc_edit(root, "Two things follow from reading the table rather than the title.",
                    f"{sentence}\n\nTwo things follow from reading the table rather than the title.")


def bump_cites(root: Path, name: str, delta: int) -> Path:
    """Renumber every `name:N[-M]` cite on the page, the way a real one-line insertion forces."""
    text = (root / guard.DOC).read_text(encoding="utf-8")

    def fix(m: re.Match) -> str:
        a = int(m.group("a")) + delta
        b = int(m.group("b") or m.group("a")) + delta
        return f"`{name}:{a}`" if a == b else f"`{name}:{a}-{b}`"

    return _write(root, guard.DOC, re.sub(rf"`{name}:(?P<a>\d+)(?:-(?P<b>\d+))?`", fix, text))


def fnd(root: Path) -> list[str]:
    return guard.findings(root)


def blank_line(root: Path, rel: str) -> tuple[int, int]:
    """The first wholly-blank line in the middle of a file — the one thing a cite must never land on."""
    lines = (root / rel).read_text(encoding="utf-8").split("\n")
    for n in range(1, len(lines) - 1):
        if not lines[n].strip() and lines[n - 1].strip() and lines[n + 1].strip():
            return n + 1, n + 1
    raise AssertionError(f"{rel} has no interior blank line to cite")


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def green(self, root: Path) -> None:
        self.assertEqual(fnd(root), [], "the gate fired on a tree that only moved honestly")

    def has(self, root: Path, *needles: str) -> None:
        found = fnd(root)
        self.assertTrue(found, "the gate stayed green on a tree this suite was written to challenge")
        for needle in needles:
            self.assertTrue(any(needle in f for f in found),
                            f"no finding mentions {needle!r}; got:\n" + "\n".join(found[:8]))


class Baseline(Case):
    def test_the_shipped_tree_passes(self):
        self.green(ROOT)

    def test_every_measured_key_is_a_single_derivable_number(self):
        got = guard.measured(ROOT)
        self.assertEqual(tuple(got), K, "the gate's measured keys and its derivation order moved apart")
        self.assertTrue(all(isinstance(v, int) for v in got.values()))

    def test_the_page_states_exactly_the_measured_figures(self):
        page = guard.parse_measured((ROOT / guard.DOC).read_text(encoding="utf-8"))
        self.assertEqual(page, guard.measured(ROOT),
                         "the page's MEASURED line and the tree disagree, and the gate would have to be told by "
                         "hand which one is wrong")

    def test_the_measured_block_wraps_inside_the_table_limit(self):
        raw = (ROOT / guard.DOC).read_text(encoding="utf-8").split("\n")
        start = next(n for n, l in enumerate(raw) if l.startswith("MEASURED:"))
        stop = start + 1
        while raw[stop].strip():
            stop += 1
        self.assertTrue(all(len(l) <= 104 for l in raw[start:stop]),
                        "the read-from-tree block has to stay narrow enough to read beside the prose")

    def test_hops_and_pins_cover_every_row_and_every_witness(self):
        self.assertEqual(len(guard.HOPS), 15, "§2's chain is fifteen hops; a gate that pins fewer has started "
                                              "checking a shorter story than the page tells")
        self.assertGreaterEqual(len(guard.PINS), 45, "the page leans on more cites than this gate re-reads")
        self.assertEqual(len(guard.MEASURED_KEYS), 10)


class HonestMovesStayGreen(Case):
    def test_rewording_a_paragraph_keeps_the_gate_green(self):
        root = stage()
        doc_edit(root, "The differences are the page.",
                 "Read the table rather than the title: the mechanisms differ, and so do the guarantees.")
        self.green(root)

    def test_a_bare_cite_inherits_the_file_named_before_it(self):
        root = stage()
        doc_edit(root, "the legacy direct path (`MlsAtomicCommit.kt:558-576`) additionally",
                 "the legacy direct path (`:558-576`) additionally")
        self.green(root)

    def test_renumbering_the_page_alone_does_not_move_the_pins(self):
        # A line at the top of `storage.rs`, with the page's cites renumbered to match: the gate still refuses,
        # because PINS is the gate's own claim about where the needles live. Moving it is a deliberate edit to the
        # gate, never something a re-citation can do by itself…
        root = stage()
        _write(root, guard.STORAGE, "// added by an unrelated change\n"
               + (root / guard.STORAGE).read_text(encoding="utf-8"))
        bump_cites(root, "storage.rs", 1)
        self.has(root, "no longer carries `storage.rs:434-439`")

        # …and with the gate's pins shifted by the same line, the page is exactly as true as it was.
        moved = {(rel, a + (1 if rel == guard.STORAGE else 0), b + (1 if rel == guard.STORAGE else 0)): needle
                 for (rel, a, b), needle in guard.PINS.items()}
        saved = guard.PINS
        try:
            guard.PINS = moved
            self.assertEqual([], fnd(root))
        finally:
            guard.PINS = saved

    def test_a_new_crate_test_moves_the_census_and_the_page_may_follow(self):
        root = stage()
        # Align the page's census claim with the cargo figure so the relaxed F7 can fire.
        raw0 = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, raw0.replace("current Rust source census is **63**",
                                             "current Rust source census is **36**"))
        policy = root / guard.NATIVE_DIR / "operational_policy.rs"
        policy.write_text(policy.read_text(encoding="utf-8")
                          + "\n#[cfg(test)]\nmod census_case {\n    #[test]\n    fn added_by_this_case() {}\n}\n",
                          encoding="utf-8")
        self.has(root, "F7: the page pegs the `cargo` figure")
        census = sum(len(re.findall(r"#\[test\]", p.read_text(encoding="utf-8")))
                     for p in sorted((root / guard.NATIVE_DIR).glob("*.rs")))
        raw = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, raw.replace("current Rust source census is **36**",
                                            f"current Rust source census is **{census}**"))
        self.green(root)

    def test_an_unpinned_comment_may_be_reworded(self):
        root = stage()
        edit(root, guard.ATOMIC, " * This is the P03-027 boundary plus the P03-028 canonical replay gate,",
             " * This is the group admission plus the canonical replay gate,")
        self.green(root)

    def test_a_count_the_baseline_records_stays_green_as_a_dated_quote(self):
        root = stage()
        doc_edit(root, "`Ran 1061 tests`, OK", "`Ran 1000 tests`, OK")
        self.green(root)


class BoxLineAndClauses(Case):
    def test_the_page_must_quote_the_acceptance_verbatim(self):
        root = stage()
        doc_edit(root, "duplicate delivery does not double-merge a commit or skip an epoch",
                 "a repeated delivery never applies the same transition twice")
        self.has(root, "F1: the page does not quote the acceptance clause verbatim")

    def test_the_page_must_quote_the_demand_verbatim(self):
        root = stage()
        doc_edit(root, "Deduplicate commits, proposals, and application messages before a second state mutation",
                 "Collapse repeated MLS deliveries before they change state again")
        self.has(root, "F1: the page does not quote the roadmap's demand verbatim")

    def test_a_box_line_without_the_measurement_phrase_is_a_finding(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, text.replace("**Box:** P04-009 — **closed by measurement on 2026-11-17",
                                            "**Box:** P04-009 — **argued from the design on 2026-11-17", 1))
        self.has(root, "F1: the Box line must read")

    def test_a_box_line_that_is_open_and_closed_at_once_is_a_finding(self):
        root = stage()
        doc_edit(root, "closed by measurement on 2026-11-17 for its acceptance text",
                 "closed by measurement on 2026-11-17, still open in one half, for its acceptance text")
        self.has(root, "F1: the Box line says the box is both closed and open")

    def test_every_borrowed_authority_has_to_be_named(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, text.replace("storage.rs", "the storage provider"))
        self.has(root, "F1: the page never cites storage.rs")

    def test_the_three_classes_must_stay_separated_in_the_table(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        needle = "| proposal | nothing, because no path ingests one (§4) | — | — |"
        self.assertIn(needle, text)
        _write(root, guard.DOC, text.replace(needle,
                                            "| proposal | the same marker gate as the other two | canonical id | replayed |"))
        self.has(root, 'F1: the page does not carry the clause "the three classes are separated')

    def test_a_todo_left_in_the_page_is_a_finding(self):
        root = stage()
        doc_edit(root, "## 5. What is measured absent", "## 5. What is measured absent\n\nTODO: re-check the queue")
        self.has(root, "F1: the page still carries a TODO")


class MeasuredLine(Case):
    def test_a_stale_figure_is_a_finding(self):
        root = stage()
        doc_edit(root, "production dedupe lookups that run before an incoming state transaction opens=2",
                 "production dedupe lookups that run before an incoming state transaction opens=3")
        self.has(root, "reads 3 on the page but the tree gives 2")

    def test_a_renamed_key_is_a_finding_not_a_skip(self):
        root = stage()
        doc_edit(root, "journal rows a replay branch still deletes=1", "journal rows deleted=1")
        self.has(root, "F2: the MEASURED keys do not match the gate's")

    def test_a_broken_figure_shape_invalidates_the_whole_block(self):
        root = stage()
        doc_edit(root, "provider flushes performed by those replay branches=0",
                 "provider flushes performed by those replay branches=none")
        self.has(root, "F2: no parsable `MEASURED:` line")

    def test_an_extra_key_the_gate_cannot_recompute_is_a_finding(self):
        root = stage()
        doc_edit(root, "production sites anywhere that ingest an incoming MLS proposal=0",
                 "production sites anywhere that ingest an incoming MLS proposal=0;\nepochs the leaf keeps=99")
        self.has(root, "F2: the MEASURED keys do not match the gate's")


class TickGuards(Case):
    def test_an_open_box_in_front_of_a_satisfying_tree_is_a_finding(self):
        root = stage()
        text = (root / guard.ROADMAP).read_text(encoding="utf-8")
        _write(root, guard.ROADMAP, text.replace("- [x] **P04-009", "- [ ] **P04-009", 1))
        self.has(root, "while the box is still open")

    def test_a_replay_branch_that_writes_the_marker_again_challenges_the_tick(self):
        root = stage()
        edit(root, guard.ATOMIC, "                    is MlsIncomingDedupeLookup.Existing -> try {\n"
                                 "                        transactions.write {\n"
                                 "                            deleteJournalOrAbort(journalStore, journalKey)",
             "                    is MlsIncomingDedupeLookup.Existing -> try {\n"
                                 "                        transactions.write {\n"
                                 "                            store.writeDedupeMarker(request.dedupeMarker)\n"
                                 "                            deleteJournalOrAbort(journalStore, journalKey)")
        self.has(root, "F3: the roadmap ticks", "F2: `application writes performed by a replay branch`")

    def test_losing_the_native_replay_branch_challenges_the_tick(self):
        root = stage()
        text = (root / guard.LIFECYCLE).read_text(encoding="utf-8")
        _write(root, guard.LIFECYCLE,
               text.replace("return already_applied_group_commit(", "return Err(MlsNativeOutgoingError::WrongGroup);"))
        self.has(root, "F3: the roadmap ticks", "F2: `native replay branches for an already-merged commit`")

    def test_a_flush_inside_the_replay_branch_challenges_the_tick(self):
        root = stage()
        edit(root, guard.LIFECYCLE,
             "    if group.members().count() > crate::operational_policy::MlsOperationalConfig::max_group_leaves()\n"
             "    {\n        return Err(MlsNativeOutgoingError::WrongGroup);\n    }",
             "    if group.members().count() > crate::operational_policy::MlsOperationalConfig::max_group_leaves()\n"
             "    {\n        return Err(MlsNativeOutgoingError::WrongGroup);\n    }\n    host.flush()?;")
        self.has(root, "F2: `provider flushes performed by those replay branches` reads 0 on the page but the "
                       "tree gives 1")

    def test_a_proposal_that_can_be_ingested_rewrites_the_pages_argument(self):
        root = stage()
        edit(root, guard.RECEIVE, "            _ => return Err(MlsNativeReceiveError::UnsupportedContent),",
             "            ProcessedMessageContent::Proposal(proposal) => {\n"
             "                let _ = proposal;\n"
             "                return Err(MlsNativeReceiveError::UnsupportedContent);\n"
             "            }\n"
             "            _ => return Err(MlsNativeReceiveError::UnsupportedContent),")
        self.has(root, "the proposal class has", "F5: `receive.rs` now mentions proposals")

    def test_a_missing_ledger_comparison_column_is_a_finding_not_a_quiet_number(self):
        root = stage()
        edit(root, guard.SQL_CONFLICT,
             "           or saved.mls_message_digest is distinct from p_mls_message_digest\n", "")
        self.has(root, "F2: `columns the deployed message ledger compares before it replays a row`")


class HopTable(Case):
    def test_a_dropped_hop_row_is_a_finding(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        row = next(l for l in text.split("\n") if l.startswith("| 9 |"))
        _write(root, guard.DOC, text.replace(row + "\n", ""))
        self.has(root, "F4: §2's table has no row 9", "has 14 numbered rows")

    def test_a_hop_whose_code_moved_is_a_finding(self):
        root = stage()
        edit(root, guard.RECOV, "if (!nativeAdapter.commit(preparedCandidate.operationId)) {",
             "if (!nativeAdapter.apply(preparedCandidate.operationId)) {")
        self.has(root, "F4: hop 9 describes MlsReceiveRecoveryStartup.kt")

    def test_a_row_naming_an_identifier_the_source_lost_is_a_finding(self):
        root = stage()
        text = (root / guard.PROC).read_text(encoding="utf-8")
        _write(root, guard.PROC, text.replace("keepSealed", "sealedAsReceived"))
        self.has(root, "F4: hop 14 names `keepSealed`")

    def test_a_pinned_comment_that_moves_is_a_finding(self):
        # P04-014 replaced the epoch cursor with a DS sequence, so the quoted sentence is now the
        # one that explains why the in-call cursor is not durable MLS state.
        root = stage()
        edit(root,
             guard.COORD,
             "        // The catch-up cursor is independent from the durable MLS epoch. A rejected event advances",
             "        // The catch-up cursor tracks the durable MLS epoch. A rejected event advances")
        self.has(root, "F4: MlsDeviceLifecycleCoordinator.kt no longer carries")

    def test_a_quoted_intent_comment_that_moves_is_a_finding(self):
        root = stage()
        edit(root, guard.ATOMIC, "            // The native provider has already persisted the complete mutation. Only the canonical",
             "            // The provider already holds the state. Only the canonical")
        self.has(root, "F4: MlsAtomicCommit.kt no longer carries")

    def test_the_migration_that_installs_a_replay_key_has_to_keep_it(self):
        root = stage()
        edit(root, guard.SQL_LIFE,
             "constraint mls_group_commit_events_group_matches_conversation unique (conversation_id, group_id, epoch)",
             "constraint mls_group_commit_events_group_matches_conversation unique (conversation_id, group_id)")
        self.has(root, "no longer installs `mls_group_commit_events_group_matches_conversation")


class Cites(Case):
    def test_a_cite_past_the_end_of_a_file_is_a_finding(self):
        root = stage()
        doc_edit(root, "`lifecycle.rs:325`", "`lifecycle.rs:90026`")
        self.has(root, "is out of bounds")

    def test_a_cite_that_runs_backwards_is_a_finding(self):
        root = stage()
        doc_edit(root, "`MlsAtomicCommit.kt:495-506`", "`MlsAtomicCommit.kt:506-495`")
        self.has(root, "runs backwards")

    def test_a_cite_onto_blank_lines_is_a_finding(self):
        root = stage()
        a, b = blank_line(root, guard.ATOMIC)
        doc_edit(root, "`MlsCommitJournal.kt:262`", f"`MlsAtomicCommit.kt:{a}-{b}`")
        self.has(root, "lands on blank lines only")

    def test_a_pinned_range_that_stops_holding_its_needle_is_a_finding(self):
        root = stage()
        edit(root, guard.STORE, "            if (!marker.contentDigest.contentEquals(requestDigest)) {",
             "            if (marker.canonicalId.isEmpty()) {")
        self.has(root, "no longer holds what the page says it holds")

    def test_canonical_event_mismatch_must_refuse_before_replay(self):
        root = stage()
        edit(root, guard.STORE, "if (!event.matchesCanonical(request.canonicalMessage)) {",
             "if (false) {")
        self.has(root, "canonical event mismatch must refuse before a replay")

    def test_canonical_aad_comparison_cannot_be_removed(self):
        root = stage()
        edit(root, guard.STORE, "authenticatedData.contentEquals(expectedAad)", "true")
        self.has(root, "replay must compare all canonical event fields")

    def test_canonical_epoch_comparison_cannot_be_removed(self):
        root = stage()
        edit(root, guard.STORE, "epoch == expected.epoch", "true")
        self.has(root, "replay must compare all canonical event fields")

    def test_an_unresolvable_file_name_in_a_cite_is_a_finding(self):
        root = stage()
        doc_edit(root, "`RoomMlsCommitJournalStore.kt:24-39`", "`RoomMlsJournalStore.kt:24-39`")
        self.has(root, "this gate cannot resolve")

    def test_a_bare_cite_before_any_file_is_named_is_a_finding(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, "(`:12-15`)\n\n" + text)
        self.has(root, "with no file named on it or before it")

    def test_losing_the_named_refusal_is_a_finding(self):
        root = stage()
        text = (root / guard.STORE).read_text(encoding="utf-8")
        _write(root, guard.STORE, text.replace("MlsAtomicCommitWriteRefusal.AlreadyExists",
                                               "MlsAtomicCommitWriteRefusal.Conflict"))
        self.has(root, "a live refusal path with a name, and that name is gone")

    def test_the_queue_append_has_to_stay_the_shape_the_page_describes(self):
        root = stage()
        edit(root, guard.STORAGE, "        self.append::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &key, value)?;",
             "        self.write::<CURRENT_VERSION>(PROPOSAL_QUEUE_REFS_LABEL, &key, value)?;")
        self.has(root, "F5: `queue_proposal` no longer appends to the refs list")

    def test_the_default_lookup_has_to_stay_the_one_the_page_counts(self):
        root = stage()
        edit(root, guard.STORE, "    override suspend fun lookupDedupe(request: MlsAtomicCommitRequest)",
             "    override suspend fun lookupReplay(request: MlsAtomicCommitRequest)")
        self.has(root, "F5: `RoomMlsAtomicCommitStore` no longer overrides `lookupDedupe`")


class Overreach(Case):
    def test_claiming_proposal_deduplication_is_a_finding(self):
        root = stage()
        say(root, "The proposal queue deduplicates each ref before it appends.")
        self.has(root, "F6: overreach — hands the proposal class a de-duplication")

    def test_giving_the_marker_the_provider_flush_is_a_finding(self):
        root = stage()
        say(root, "The marker also prevents a second native provider flush.")
        self.has(root, "F6: overreach — gives the durable marker a protection")

    def test_making_the_digest_the_replay_key_is_a_finding(self):
        root = stage()
        say(root, "The digest is the replay key for every class.")
        self.has(root, "F6: overreach — makes content the replay key")

    def test_universality_across_the_three_classes_is_a_finding(self):
        root = stage()
        say(root, "All three classes are covered by one durable gate.")
        self.has(root, "F6: overreach — claims the three classes are treated alike")

    def test_a_typed_arm_for_em027_is_a_finding(self):
        root = stage()
        say(root, "EM027 has a typed arm in that table.")
        self.has(root, "F6: overreach — puts the message-ledger conflict in the typed table")

    def test_a_negated_claim_of_the_same_words_stays_green(self):
        root = stage()
        say(root, "Proposals are not deduplicated here, and that is an absence rather than a guard.")
        self.green(root)


class JournalDeleteAcknowledgement(Case):
    def test_void_dao_delete_is_not_an_acknowledgement(self):
        root = stage()
        edit(root, guard.JOURNAL_DAO, "canonicalId: String,\n    ): Int\n}", "canonicalId: String,\n    )\n}")
        self.has(root, "journal DAO delete must return an affected-row count")

    def test_zero_rows_must_not_report_applied(self):
        root = stage()
        edit(root, guard.JSTORE, "0 -> MlsJournalMutation.Missing", "0 -> MlsJournalMutation.Applied")
        self.has(root, "journal delete must apply only for exactly one affected row")

    def test_impossible_multiple_rows_must_not_report_applied(self):
        root = stage()
        edit(root, guard.JSTORE, "else -> MlsJournalMutation.Conflict\n            }\n        } catch",
             "else -> MlsJournalMutation.Applied\n            }\n        } catch")
        self.has(root, "journal delete must apply only for exactly one affected row")

    def test_failed_delete_must_abort_transaction(self):
        root = stage()
        edit(root, guard.ATOMIC, "else -> throw AtomicCommitAbort(\n                MlsAtomicCommitRefusal.Write(\n                    MlsAtomicCommitPart.Journal,",
             "else -> return\n                MlsAtomicCommitRefusal.Write(\n                    MlsAtomicCommitPart.Journal,")
        self.has(root, "missing or failed journal delete must abort the app transaction")


class ReceiveQuarantine(Case):
    def test_candidate_must_arm_before_validation(self):
        root = stage()
        edit(root, guard.RECOV, "attempt.beforeCandidateValidation()", "Unit")
        self.has(root, "returned native candidate must arm local quarantine")

    def test_false_discard_cannot_clear_quarantine(self):
        root = stage()
        edit(root, guard.RECOV,
             "if (nativeAdapter.discard(preparedCandidate.operationId)) attempt.afterCandidateDiscard()",
             "nativeAdapter.discard(preparedCandidate.operationId); attempt.afterCandidateDiscard()")
        self.has(root, "only acknowledged pre-journal discard may disarm candidate quarantine")

    def test_lost_journal_prepare_cannot_be_cleared_by_discard(self):
        root = stage()
        edit(root, guard.RECOV, "if (!journalAttemptStarted) unresolved = false", "unresolved = false")
        self.has(root, "only acknowledged pre-journal discard may disarm candidate quarantine")

    def test_removing_quarantine_fails(self):
        root = stage()
        edit(root, guard.RECOV, "unresolvedReceiveAttempt = true", "unresolvedReceiveAttempt = false")
        self.has(root, "unresolved receive must quarantine")

    def test_startup_cannot_ignore_quarantine(self):
        root = stage()
        edit(root, guard.RECOV, "if (unresolvedReceiveAttempt) {", "if (false) {")
        self.has(root, "startup must not clear unresolved receive quarantine")

    def test_prepare_must_arm_quarantine(self):
        root = stage()
        edit(root, guard.RECOV, "attempt.beforeJournalPrepare()", "Unit")
        self.has(root, "quarantine must arm before journal prepare")

    def test_replay_must_disarm_only_after_acknowledgement(self):
        root = stage()
        edit(root, guard.RECOV, "is MlsAtomicCommitResult.Replayed -> {\n                    attempt.afterJournalCommit()",
             "is MlsAtomicCommitResult.Replayed -> {\n                    Unit")
        self.has(root, "only acknowledged applied or replay outcomes disarm quarantine")


class DeployedReadAndLayerVerdicts(Case):
    def test_a_read_without_its_marker_is_a_finding(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, text.replace("`select`-only read of project", "a read of project", 1))
        self.has(root, "F7: no ", "the page leans on deployed constraints")

    def test_an_undated_read_is_a_finding(self):
        root = stage()
        doc_edit(root, "`select`-only read of project `wflcfgmqwymgqnuuxwqc` on 2026-11-17,",
                 "`select`-only read of project `wflcfgmqwymgqnuuxwqc`,")
        self.has(root, "F7: the read carries no date")

    def test_a_read_that_stops_naming_the_catalog_is_a_finding(self):
        root = stage()
        doc_edit(root, "through `pg_constraint`, `pg_indexes`, `pg_class` and `pg_proc.prosrc`.",
                 "through the catalog, briefly.")
        # Any one of the three needles this gate demands is enough to fire; the sentence carried all of them.
        self.has(root, "F7: the read must report")

    def test_the_read_has_to_keep_the_proposal_absence(self):
        root = stage()
        doc_edit(root, "The proposal count inside them is **0**.", "The counts are listed in §4.")
        self.has(root, "F7: the read has to state that no proposal relation exists")

    def test_the_projection_conflict_target_is_read_from_the_migration(self):
        root = stage()
        edit(root, guard.SQL_SEND, "    on conflict on constraint messages_sender_client_key do nothing",
             "    on conflict (id) do nothing")
        self.has(root, "retry exemption has to be rewritten")

    def test_the_commit_conflict_code_has_to_stay_in_the_tree(self):
        root = stage()
        edit(root, guard.SQL_HARD, "raise exception 'mls_commit_conflict' using errcode = 'EM019'",
             "raise exception 'mls_commit_conflict'")
        self.has(root, "the refusal §1 and §3 name")

    def test_an_invented_unit_test_count_is_a_finding(self):
        root = stage()
        doc_edit(root, "`Ran 1061 tests`, OK", "`Ran 4211 tests`, OK")
        self.has(root, "does not record as a run at all")

    def test_a_device_verdict_that_claims_an_undated_run_is_a_finding(self):
        root = stage()
        doc_edit(root, "`device`: **not run, and blocked for the reason the owner recorded the same\nday**",
                 "`device`: ran on the owner's hardware and every case passed")
        self.has(root, "reads as a run but cites no date")

    def test_a_missing_layer_verdict_is_a_finding(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, re.sub(r"`probe`: not run", "the probe verdict: see §4", text, count=1))
        self.has(root, "carries no verdict for `probe`")

    def test_the_gates_own_baseline_row_is_part_of_the_contract(self):
        root = stage()
        text = (root / guard.BASELINE).read_text(encoding="utf-8")
        row = next(l for l in text.split("\n") if l.startswith(f"| `python3 {guard.GATE}` |"))
        _write(root, guard.BASELINE, text.replace(row + "\n", ""))
        self.has(root, "F7: this gate is not registered as a passing entry point")

    def test_a_baseline_row_that_lost_the_box_or_the_page_is_a_finding(self):
        root = stage()
        text = (root / guard.BASELINE).read_text(encoding="utf-8")
        row = next(l for l in text.split("\n") if l.startswith(f"| `python3 {guard.GATE}` |"))
        _write(root, guard.BASELINE, text.replace(row, row.replace("**P04-009", "**P04-09x")))
        self.has(root, "must name the box and the page it guards")

    def test_the_gradle_quote_has_to_be_a_recorded_run(self):
        root = stage()
        text = (root / guard.HANDOFF).read_text(encoding="utf-8")
        _write(root, guard.HANDOFF, text.replace("TOTAL 584 tests", "TOTAL 585 tests"))
        self.has(root, "quotes a run that docs/qa/e2ee-owner-handoff.md does not record")


if __name__ == "__main__":
    unittest.main(verbosity=2)
