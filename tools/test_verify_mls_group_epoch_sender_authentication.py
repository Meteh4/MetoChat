"""Mutation cases for the P04-008 gate (what authenticates a processed MLS message's sender, epoch, group, client ID).

The box is **closed by measurement**, which changes what the cases have to prove relative to P04-007: the gate is
not guarding a tick it wants to keep off, it is guarding a tick that was earned, so the red set has to include
both directions — break a guard and the tick must be challenged (F3), move the tick without the code and the page
must be challenged too. The page's two zeroes (no credential comparison on the application path, no production
caller of the native release gate) are checked as *absences that must stay absent*, and each has a case that
installs the presence, because a stale zero on a closed box is worse than a stale zero on an open one: it reads
as a finished design rather than as a measurement.

The witnesses matter as much as the reds. An honest re-wording, a comment reworded into oblivion, a `#[test]`
added to the crate (which moves the cargo census and therefore the page's peg — with the page updated to match),
and a line inserted at the top of `receive.rs` with every cite renumbered, must all leave the gate green. A
check that fires on those is anchoring the page to its own history instead of to the tree.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-group-epoch-sender-authentication.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_group_epoch_sender_authentication", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (guard.DOC, guard.ROADMAP, guard.BASELINE, guard.LIFECYCLE, guard.RECEIVE, guard.SEND, guard.AAD,
           guard.PROC, guard.RECOV, guard.ATOMIC, guard.ENVELOPE)
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-sender-auth-"))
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


def insert_after(root: Path, rel: str, marker: str, new: str) -> Path:
    lines = (root / rel).read_text(encoding="utf-8").split("\n")
    hits = [n for n, line in enumerate(lines) if marker in line]
    assert len(hits) == 1, f"marker {marker!r} matches {len(hits)} lines in {rel}"
    lines.insert(hits[0] + 1, new)
    return _write(root, rel, "\n".join(lines))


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


def keys(root: Path = ROOT) -> dict[str, int]:
    return guard.measured(root)


def fnd(root: Path) -> list[str]:
    return guard.findings(root)


K = guard.MEASURED_KEYS


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- baseline --------------------------------------------------------------------------------------------

    def test_the_real_page_passes_the_real_gate(self) -> None:
        self.assertEqual([], fnd(ROOT))

    def test_measured_values_are_the_nine_the_page_prints(self) -> None:
        got = keys()
        self.assertEqual([2, 6, 4, 2, 1, 2, 3, 0, 0], [got[k] for k in K])

    def test_the_gate_and_the_page_use_the_same_keys(self) -> None:
        stated = guard.parse_measured((ROOT / guard.DOC).read_text(encoding="utf-8"))
        self.assertIsNotNone(stated)
        self.assertEqual(set(K), set(stated or {}))

    # ---- F1: the page's own clauses and quotes ------------------------------------------------------------------

    def test_a_box_line_that_forgets_it_is_scoped_to_the_acceptance_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**closed by measurement on 2026-11-17 for its acceptance text, with the asymmetry written\n"
                       "down.**", "**closed on 2026-11-17.**")
        self.assertTrue(any("F1" in f and "closed by measurement" in f for f in fnd(root)), fnd(root))

    def test_paraphrasing_the_acceptance_clause_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "valid ciphertext from a non-member leaf or wrong context is rejected. That acceptance",
                 "valid ciphertext from a non-member leaf or a wrong context gets refused. That acceptance")
        self.assertTrue(any("F1" in f and "acceptance clause" in f for f in fnd(root)), fnd(root))

    def test_paraphrasing_the_roadmaps_demand_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "Authenticate the sender leaf, epoch, group, and client ID of every processed message.",
                 "Authenticate each processed message's sender, epoch, group and client.")
        self.assertTrue(any("F1" in f and "roadmap's demand" in f for f in fnd(root)), fnd(root))

    def test_dropping_a_borrowed_audit_reference_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "(AUDIT-296, 2026-11-15)", "(2026-11-15)")
        self.assertTrue(any("F1" in f and "AUDIT-296" in f for f in fnd(root)), fnd(root))

    def test_a_section_heading_that_stops_being_a_heading_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "## 4. The gate that exists and runs nowhere", "The gate that exists and runs nowhere")
        self.assertTrue(any("F1" in f and "seven sections" in f for f in fnd(root)), fnd(root))

    def test_a_todo_left_on_the_page_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "Wire it or delete it; neither half is this box's acceptance.",
                 "Wire it or delete it (TODO: owner call); neither half is this box's acceptance.")
        self.assertTrue(any("F1" in f and "TODO" in f for f in fnd(root)), fnd(root))

    # ---- F2: the nine figures -----------------------------------------------------------------------------------

    def test_a_stated_figure_that_moved_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "before native is consulted=4", "before native is consulted=5")
        self.assertTrue(any("F2" in f and "route match" in f for f in fnd(root)), fnd(root))

    def test_dropping_a_measured_item_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "; production call sites of the native-side AAD release gate beyond its own file=0", "")
        self.assertTrue(any("F2" in f and "keys do not match" in f for f in fnd(root)), fnd(root))

    def test_an_unparsable_measured_item_is_a_finding_not_a_skip(self) -> None:
        root = stage()
        doc_edit(root, "application ciphertext=6", "application ciphertext=six")
        self.assertTrue(any("F2" in f and "parsable" in f for f in fnd(root)), fnd(root))

    def test_a_seventh_projection_field_moves_the_counted_six(self) -> None:
        root = stage()
        insert_after(root, guard.AAD, "pub(crate) epoch: i64,", "    pub(crate) relay_hint: &'a str,")
        got = keys(root)
        self.assertEqual(7, got[K[1]])
        self.assertTrue(any("F2" in f and "projection" in f for f in fnd(root)), fnd(root))

    def test_a_third_constraint_violation_refusal_is_not_a_third_identity_gate(self) -> None:
        root = stage()
        edit(root, guard.RECOV, "            val expectedAad = expectedAuthenticatedData?.copyOf()",
             "            if (preparedCandidate.plaintext.isEmpty()) {\n"
             "                return@withReadyReceive MlsIncomingReceiveResult.Refused(\n"
             "                    MlsAtomicCommitRefusal.Write(MlsAtomicCommitPart.CanonicalMessage,\n"
             "                        MlsAtomicCommitWriteRefusal.ConstraintViolation),\n"
             "                )\n"
             "            }\n"
             "            val expectedAad = expectedAuthenticatedData?.copyOf()")
        self.assertEqual(3, keys(root)[K[3]])
        self.assertTrue(any("F2" in f and "constraint violation" in f for f in fnd(root)), fnd(root))

    # ---- F3: the tick and the guards that earned it -------------------------------------------------------------

    def test_unticking_while_the_guards_stand_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-008 [IMPL]**", "- [ ] **P04-008 [IMPL]**")
        self.assertTrue(any("F3" in f and "close it, or say what this gate misread" in f for f in fnd(root)),
                        fnd(root))

    def test_losing_a_route_conjunction_challenges_the_tick(self) -> None:
        root = stage()
        edit(root, guard.PROC, "            envelope.context.epoch == rowEpoch &&\n", "")
        f = fnd(root)
        self.assertEqual(3, keys(root)[K[2]])
        self.assertTrue(any("F3" in x and "guards that earned it are not all present" in x for x in f), f)
        self.assertTrue(any("F4" in x and "hop 4" in x for x in f), f)
        self.assertTrue(any("F2" in x and "route match" in x and "tree gives 3" in x for x in f), f)

    def test_the_tick_does_not_survive_the_openmls_admission_being_bypassed(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "            .process_message(&provider, protocol)",
             "            .process_message_unverified(&provider, protocol)")
        f = fnd(root)
        self.assertEqual(1, keys(root)[K[0]])
        self.assertTrue(any("F3" in x and "admission sites 1" in x for x in f), f)
        self.assertTrue(any("F4" in x and "hop 6" in x for x in f), f)
        self.assertTrue(any("F5" in x and "receive.rs:511" in x for x in f), f)

    # ---- F4: hop by hop, the code behind each row ---------------------------------------------------------------

    def test_a_row_gate_that_stops_reading_the_digest_pattern_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.PROC, "if (row.mlsMessageDigest?.matches(MLS_DIGEST_PATTERN) != true) {",
             "if (row.mlsMessageDigest.isNullOrBlank()) {")
        self.assertTrue(any("F4" in f and "hop 1" in f for f in fnd(root)), fnd(root))

    def test_parsing_without_the_rows_epoch_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.PROC, "expectedEpoch = rowEpoch,", "expectedEpoch = null,")
        f = fnd(root)
        self.assertTrue(any("F4" in x and "hop 3" in x for x in f), f)
        self.assertTrue(any("F5" in x and "MlsIncomingMessageProcessor.kt:107-125" in x for x in f), f)

    def test_losing_the_deletion_tombstone_guard_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "if group_is_deleted(host.as_ref(), &deletion_key)? {", "if false {")
        f = fnd(root)
        self.assertTrue(any("F4" in x and "hop 5" in x for x in f), f)
        self.assertTrue(any("F5" in x and "receive.rs:441-492" in x for x in f), f)

    def test_releasing_a_second_content_kind_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "            _ => return Err(MlsNativeReceiveError::UnsupportedContent),",
             "            ProcessedMessageContent::ProposalMessage(_) => Vec::new(),\n"
             "            _ => return Err(MlsNativeReceiveError::UnsupportedContent),")
        f = fnd(root)
        self.assertEqual(2, keys(root)[K[4]])
        self.assertTrue(any("F2" in x and "content kinds" in x for x in f), f)
        self.assertTrue(any("F3" in x and "released content kinds 2" in x for x in f), f)

    def test_losing_the_unsupported_content_refusal_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "            _ => return Err(MlsNativeReceiveError::UnsupportedContent),",
             "            _ => Vec::new(),")
        self.assertTrue(any("F4" in f and "hop 7" in f for f in fnd(root)), fnd(root))

    def test_losing_the_post_native_aad_gate_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.RECOV, "                    preparedCandidate.authenticatedData.contentEquals(expectedAad)",
             "                    true")
        f = fnd(root)
        self.assertTrue(any("F4" in x and "hop 8" in x for x in f), f)
        self.assertTrue(any("F5" in x and "MlsReceiveRecoveryStartup.kt:346-352" in x for x in f), f)

    def test_a_reworded_fence_comment_moves_the_quote_it_was_giving(self) -> None:
        root = stage()
        edit(root, guard.RECEIVE, "                // A fence from an earlier receive must agree with the authenticated provider view",
             "                // A fence from an earlier receive must roughly agree with the provider view")
        self.assertTrue(any("F4" in f and "A fence from an earlier receive" in f for f in fnd(root)), fnd(root))

    def test_a_reworded_account_comment_moves_hop_3s_explanation(self) -> None:
        root = stage()
        edit(root, guard.PROC, "        // The sender account is not repeated in the opaque envelope. The authenticated",
             "        // The sender account is repeated elsewhere. The authenticated")
        self.assertTrue(any("F4" in f and "sender account is not repeated" in f for f in fnd(root)), fnd(root))

    def test_the_commit_admissions_three_checks_are_each_pinned(self) -> None:
        for needle in ("processed.group_id().as_slice() != group_id",
                       "processed.epoch().as_u64().checked_add(1) != Some(accepted_epoch)",
                       "!matches!(processed.sender(), Sender::Member(index) if *index == expected_sender_index)"):
            root = stage()
            edit(root, guard.LIFECYCLE, needle, needle.replace("!=", "<>").replace("==", "<>"))
            self.assertTrue(any(("F2" in f and "commit admission" in f) or ("F5" in f and "lifecycle.rs:845-847" in f)
                               for f in fnd(root)), f"{needle}: {fnd(root)}")

    # ---- F5: the cites, and the two zeroes ----------------------------------------------------------------------

    def test_a_line_at_the_top_of_the_file_moves_every_cite_it_quotes(self) -> None:
        root = stage()
        _write(root, guard.RECEIVE, "\n" + (root / guard.RECEIVE).read_text(encoding="utf-8"))
        f = fnd(root)
        self.assertTrue(any("F5" in x and "receive.rs:444-446" in x for x in f), f)
        self.assertTrue(any("F5" in x and "receive.rs:511" in x for x in f), f)

    def test_renumbering_the_page_alone_does_not_move_the_pins(self) -> None:
        # A line at the top of `receive.rs`, with the page's cites renumbered to match: the gate still refuses,
        # because the pin list is the gate's own claim about where the needles live. Moving it is a deliberate
        # edit to the gate, not something a re-citation can do by itself.
        root = stage()
        _write(root, guard.RECEIVE, "\n" + (root / guard.RECEIVE).read_text(encoding="utf-8"))
        raw = (root / guard.DOC).read_text(encoding="utf-8")

        def bump(m: re.Match) -> str:
            a, b = m.group(1), m.group(2)
            return f"`receive.rs:{int(a) + 1}`" if not b else f"`receive.rs:{int(a) + 1}-{int(b) + 1}`"

        _write(root, guard.DOC, re.sub(r"`receive\.rs:(\d+)(?:-(\d+))?`", bump, raw))
        f = fnd(root)
        self.assertTrue(any("F5" in x and "no longer carries `receive.rs:505-512`" in x for x in f), f)

        # …and with the gate's pins shifted by the same line, the page is exactly as true as it was.
        moved = {(rel, a + (1 if rel == guard.RECEIVE else 0), b + (1 if rel == guard.RECEIVE else 0)): needle
                 for (rel, a, b), needle in guard.PINS.items()}
        saved = guard.PINS
        try:
            guard.PINS = moved
            self.assertEqual([], fnd(root))
        finally:
            guard.PINS = saved

    def test_a_cite_past_the_end_of_the_file_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`MlsAtomicCommit.kt:551`", "`MlsAtomicCommit.kt:99999`")
        self.assertTrue(any("F5" in f and "out of bounds" in f for f in fnd(root)), fnd(root))

    def test_a_dropped_cite_drops_its_pin(self) -> None:
        root = stage()
        doc_edit(root, "(`receive.rs:512`, `map_err(|_| MlsNativeReceiveError::MessageInvalid)`)",
                 "(the `map_err` at the admission site)")
        self.assertTrue(any("F5" in f and "no longer carries `receive.rs:512`" in f for f in fnd(root)), fnd(root))

    def test_a_device_field_that_decides_something_ends_the_pages_zero(self) -> None:
        root = stage()
        insert_after(root, guard.PROC, "        val routeMatches = envelope.context.clientMessageId == row.clientId &&",
                     "        if (envelope.context.senderDeviceId.isBlank()) return keepSealed(base, existing)")
        self.assertTrue(any("F5" in f and "MlsIncomingMessageProcessor.kt" in f and "production at lines" in f
                            for f in fnd(root)), fnd(root))

    def test_a_sender_query_on_the_application_path_is_the_finding_that_matters_most(self) -> None:
        root = stage()
        insert_after(root, guard.RECEIVE, "        let authenticated_data = processed.aad().to_vec();",
                     "        let _who = processed.sender();")
        f = fnd(root)
        self.assertEqual(1, keys(root)[K[7]])
        self.assertTrue(any("F2" in x and "sender leaf credential" in x for x in f), f)
        self.assertTrue(any("F5" in x and "central asymmetry" in x for x in f), f)

    def test_the_pages_sender_witnesses_have_to_stay_in_lifecycle(self) -> None:
        root = stage()
        edit(root, guard.LIFECYCLE, "    let sender = match message.sender() {", "    let sender = match 1usize {")
        f = fnd(root)
        self.assertTrue(any("F5" in x and "is called in production at" in x for x in f), f)
        self.assertEqual(4, len([1 for rel in guard.NATIVE_FILES for _ in
                                 guard.prod_line_hits(root, rel, r"\.sender\(\)")]))

    def test_calling_the_native_release_gate_from_lifecycle_is_a_finding(self) -> None:
        root = stage()
        insert_after(root, guard.LIFECYCLE, "    let processed = group",
                     "    let _ = crate::transport_aad::release_application_plaintext(&processed, &[]);")
        f = fnd(root)
        self.assertEqual(1, keys(root)[K[8]])
        self.assertTrue(any("F2" in x and "release gate" in x for x in f), f)

    def test_unmarking_a_test_module_makes_its_call_sites_production(self) -> None:
        root = stage()
        src = (root / guard.SEND).read_text(encoding="utf-8")
        _write(root, guard.SEND, src.replace("#[cfg(test)]\nmod tests {", "mod tests {", 1))
        self.assertEqual(1, keys(root)[K[8]])
        self.assertTrue(any("F2" in f and "release gate" in f for f in fnd(root)), fnd(root))

    def test_a_gate_that_loses_its_definition_has_to_lose_its_section(self) -> None:
        root = stage()
        edit(root, guard.AAD, "pub(crate) fn release_application_plaintext(", "pub(crate) fn offer_application_plaintext(")
        self.assertTrue(any("F5" in f and "release_application_plaintext" in f for f in fnd(root)), fnd(root))
        root = stage()
        edit(root, guard.AAD, "pub(crate) fn require_expected_aad(", "pub(crate) fn aad_matches_or_refuses(")
        self.assertTrue(any("F5" in f and "transport_aad.rs:73-95" in f for f in fnd(root)), fnd(root))

    # ---- F6: overreach -----------------------------------------------------------------------------------------

    def test_calling_a_receive_hop_atomic_is_overreach(self) -> None:
        root = stage()
        doc_edit(root, "Hop 4 is the transport's identity question,",
                 "Hop 4 is atomic and durable, and is the transport's identity question,")
        self.assertTrue(any("F6" in f and "atomic" in f for f in fnd(root)), fnd(root))

    def test_a_de_duplication_promise_borrows_p04_009s_box(self) -> None:
        root = stage()
        doc_edit(root, "The server half of that promise is not assumed — §6 reads it.",
                 "The ledger key means a duplicate delivery is handled. The server half of that promise is not "
                 "assumed — §6 reads it.")
        self.assertTrue(any("F6" in f and "de-duplication" in f for f in fnd(root)), fnd(root))

    def test_a_server_side_digest_check_is_not_what_the_triggers_do(self) -> None:
        root = stage()
        doc_edit(root, "Uniqueness, as the tree has it:",
                 "The server verifies the digest against the transport bytes. Uniqueness, as the tree has it:")
        self.assertTrue(any("F6" in f and "digest" in f for f in fnd(root)), fnd(root))

    def test_an_identity_proof_the_tree_never_makes_is_overreach(self) -> None:
        root = stage()
        doc_edit(root, "What \"the claim is authenticated\" means mechanically:",
                 "The tree verifies the sender's identity is who the message claims. What \"the claim is "
                 "authenticated\" means mechanically:")
        self.assertTrue(any("F6" in f and "identity-to-device" in f for f in fnd(root)), fnd(root))

    def test_the_honest_negative_sent_still_passes(self) -> None:
        root = stage()
        doc_edit(root, "and it is a test.", "and it is a test. The digest column is never deduplicated by the "
                                            "server, and the device field decides nothing here.")
        self.assertEqual([], fnd(root))

    # ---- F7: the live read, the layers, the two pegs, the baseline -----------------------------------------------

    def test_a_read_without_its_marker_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "**Read from the tree.** 2026-11-17,", "2026-11-17,")
        self.assertTrue(any("F7" in f and "Read from the tree" in f for f in fnd(root)), fnd(root))

    def test_a_read_that_does_not_say_select_only_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`select`-only against", "against")
        self.assertTrue(any("F7" in f and "`select`-only" in f for f in fnd(root)), fnd(root))

    def test_a_read_without_the_project_ref_cannot_be_re_checked(self) -> None:
        root = stage()
        doc_edit(root, "project `wflcfgmqwymgqnuuxwqc`,", "the project,")
        self.assertTrue(any("F7" in f and "wflcfgmqwymgqnuuxwqc" in f for f in fnd(root)), fnd(root))

    def test_a_read_that_omits_the_trigger_it_relies_on_is_a_finding(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        _write(root, guard.DOC, text.replace("`public.enforce_mls_attempt_binding_update()`", "`a trigger`"))
        self.assertTrue(any("F7" in f and "enforce_mls_attempt_binding_update" in f for f in fnd(root)), fnd(root))

    def test_the_immutability_read_has_to_say_what_is_not_indexed(self) -> None:
        root = stage()
        doc_edit(root, "`mls_message_digest` is in **no** index", "`mls_message_digest` is not indexed")
        self.assertTrue(any("F7" in f and "no index" in f for f in fnd(root)), fnd(root))

    def test_the_cargo_figure_is_pegged_to_the_crate_test_census(self) -> None:
        root = stage()
        # A dated validate.sh quote may lag; an explicit census claim may not. F7 fires
        # when the page claims the census equals the cargo figure and the tree disagrees.
        doc_edit(root, "current Rust source census is **55**", "current Rust source census is **36**")
        self.assertTrue(any("F7" in f and "census" in f for f in fnd(root)), fnd(root))

    def test_a_new_crate_test_moves_the_peg_and_the_page_together(self) -> None:
        root = stage()
        # Align the page's census claim with the cargo figure so the relaxed F7 can fire.
        doc_edit(root, "current Rust source census is **55**", "current Rust source census is **36**")
        src = (root / guard.RECEIVE).read_text(encoding="utf-8")
        _write(root, guard.RECEIVE, src.replace("#[cfg(test)]\nmod tests {",
                                                "#[cfg(test)]\nmod tests {\n    #[test]\n    fn one_more() {}", 1))
        self.assertTrue(any("F7" in f and "disagree" in f for f in fnd(root)), fnd(root))
        census = sum(len(re.findall(r"#\[test\]", (root / f"{guard.NATIVE_DIR}/{p}").read_text()))
                     for p in __import__("os").listdir(root / guard.NATIVE_DIR) if p.endswith(".rs"))
        doc_edit(root, "current Rust source census is **36**", f"current Rust source census is **{census}**")
        self.assertEqual([], fnd(root))

    def test_a_device_verdict_that_stops_confessing_is_a_finding(self) -> None:
        root = stage()
        doc_edit(root, "`device`: none — the experiment is a second", "`device`: ran — the experiment is a second")
        self.assertTrue(any("F7" in f and "device" in f for f in fnd(root)), fnd(root))

    def test_the_unit_test_figure_has_to_be_a_run_the_baseline_records(self) -> None:
        # Keyed on the number the *page* quotes, not on the row's newest entry: a later box closure prepends a
        # fresh count to that chain, and dropping the older figure out of the chain is the mutation this case
        # is actually about.
        root = stage()
        base = (root / guard.BASELINE).read_text(encoding="utf-8")
        quoted = re.search(r"Ran (\d+) tests", (root / guard.DOC).read_text(encoding="utf-8")).group(1)
        row = re.search(r"discover -s tools[^\n]*", base).group(0)
        self.assertIn(quoted, row)
        _write(root, guard.BASELINE, base.replace(row, row.replace(f"{quoted}, ", "", 1), 1))
        self.assertTrue(any("F7" in f and "does not record as a run" in f for f in fnd(root)), fnd(root))

    def test_a_page_quoting_an_older_recorded_run_stays_green(self) -> None:
        # The baseline's discover row is a chain; the page quotes the run it was written against. A later box
        # closure must not force this box's dated quote to be rewritten.
        root = stage()
        page = (root / guard.DOC).read_text(encoding="utf-8")
        current = re.search(r"Ran (\d+) tests", page).group(1)
        row = re.search(r"discover -s tools[^\n]*", (root / guard.BASELINE).read_text(encoding="utf-8")).group(0)
        chain = re.findall(r"\b\d{2,4}\b", re.sub(r"\d{4}-\d{2}-\d{2}", "", row))
        older = next(n for n in chain if n != current)
        doc_edit(root, f"`Ran {current} tests`, OK", f"`Ran {older} tests`, OK")
        self.assertEqual([], fnd(root))

    def test_an_unregistered_gate_is_a_finding(self) -> None:
        root = stage()
        base = (root / guard.BASELINE).read_text(encoding="utf-8")
        _write(root, guard.BASELINE, "\n".join(l for l in base.split("\n")
                                               if "verify-mls-group-epoch-sender-authentication.py" not in l))
        self.assertTrue(any("F7" in f and "not registered" in f for f in fnd(root)), fnd(root))

    def test_a_baseline_row_that_loses_the_box_is_a_finding(self) -> None:
        root = stage()
        base = (root / guard.BASELINE).read_text(encoding="utf-8")
        _write(root, guard.BASELINE, base.replace(f"**{guard.BOX}", "**P04-099", 1))
        self.assertTrue(any("F7" in f and "must name the box" in f for f in fnd(root)), fnd(root))


if __name__ == "__main__":
    unittest.main(verbosity=2)
