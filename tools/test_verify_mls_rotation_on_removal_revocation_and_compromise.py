"""Mutation suite for tools/verify-mls-rotation-on-removal-revocation-and-compromise.py (P04-010).

P04-010 is left open on purpose: its second acceptance half (old secrets are not reused for new messages) holds
across native encryption, client outbox retries, and commit_mls_message, while its first half (leaf exclusion on
membership removal, device revocation, and suspected compromise) measures zero across Rust, Kotlin, and SQL. This
suite drives every rule F1-F7 in both directions: flipping each of the four zero figures to non-zero, breaking each
non-reuse fence, moving the checkbox either way, injecting positive and contrast-clause overreach sentences, and
proving that honest prose re-wording, same-line bare cites, test-only Rust additions, and full renumberings stay
green.
"""
from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-rotation-on-removal-revocation-and-compromise.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_rotation_p04_010", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SOURCES = (
    (
        guard.DOC,
        guard.ROADMAP,
        guard.BASELINE,
        guard.HANDOFF,
        guard.GATE,
        guard.SUITE,
        guard.ADR_0068,
        guard.ADR_0078,
        guard.SEC_REQS,
        guard.FS_PCS_DOC,
        guard.RT_DOC,
        guard.REV_DOC,
        guard.REVOKE_GATE,
        guard.COUNT_CENSUS,
        guard.RICH_PUSH,
        guard.STRINGS,
    )
    + guard.KOTLIN_PROD_FILES
    + guard.SQL_FILES
)
STAGED: list[Path] = []
K = guard.MEASURED_KEYS


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-rot-p04010-"))
    for rel in SOURCES:
        src = ROOT / rel
        if src.is_file():
            dst = root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)
    for rs in sorted((ROOT / guard.NATIVE_DIR).glob("*.rs")):
        dst = root / guard.NATIVE_DIR / rs.name
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(rs, dst)
    STAGED.append(root)
    return root


def write(root: Path, rel: str, text: str) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    text = (root / rel).read_text(encoding="utf-8")
    assert old in text, f"needle missing from {rel}: {old[:80]!r}"
    return write(root, rel, text.replace(old, new, 1))


def doc_edit(root: Path, old: str, new: str) -> Path:
    text = (root / guard.DOC).read_text(encoding="utf-8")
    pattern = r"\s+".join(map(re.escape, old.split()))
    hit = re.search(pattern, text)
    assert hit is not None, f"words missing from {guard.DOC}: {old[:80]!r}"
    return write(root, guard.DOC, text[: hit.start()] + new + text[hit.end():])


def inject_sentence(root: Path, sentence: str) -> Path:
    anchor = "Two consequences follow from reading the table as one system rather than file by file."
    return doc_edit(root, anchor, f"{sentence}\n\n{anchor}")


def bump_cites(root: Path, short_name: str, delta: int) -> Path:
    text = (root / guard.DOC).read_text(encoding="utf-8")

    def repl(match: re.Match[str]) -> str:
        a = int(match.group("a")) + delta
        b = int(match.group("b") or match.group("a")) + delta
        return f"`{short_name}:{a}`" if a == b else f"`{short_name}:{a}-{b}`"

    updated = re.sub(rf"`{re.escape(short_name)}:(?P<a>\d+)(?:-(?P<b>\d+))?`", repl, text)
    return write(root, guard.DOC, updated)


def sync_measured_on_page(root: Path) -> None:
    got = guard.measured(root)
    pieces = [f"{key}={val}" for key, val in got.items()]
    body = "MEASURED: " + "; ".join(pieces) + "."
    words = body.split(" ")
    wrapped: list[str] = []
    cur: list[str] = []
    for word in words:
        if cur and len(" ".join(cur + [word])) > 100:
            wrapped.append(" ".join(cur))
            cur = [word]
        else:
            cur.append(word)
    if cur:
        wrapped.append(" ".join(cur))
    lines = (root / guard.DOC).read_text(encoding="utf-8").split("\n")
    start = next(idx for idx, line in enumerate(lines) if line.startswith("MEASURED:"))
    stop = start + 1
    while stop < len(lines) and lines[stop].strip():
        stop += 1
    write(root, guard.DOC, "\n".join(lines[:start] + wrapped + lines[stop:]))


def blank_line_in(root: Path, rel: str) -> int:
    lines = (root / rel).read_text(encoding="utf-8").split("\n")
    for idx in range(1, len(lines) - 1):
        if not lines[idx].strip() and lines[idx - 1].strip() and lines[idx + 1].strip():
            return idx + 1
    raise AssertionError(f"no interior blank line in {rel}")


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for path in STAGED:
            shutil.rmtree(path, ignore_errors=True)
        STAGED.clear()

    def assertGreen(self, root: Path) -> None:
        got = guard.findings(root)
        self.assertEqual(got, [], "unexpected findings:\n" + "\n".join(got))

    def assertFails(self, root: Path, *needles: str) -> None:
        got = guard.findings(root)
        self.assertTrue(got, "expected the gate to fail, but it returned zero findings")
        for needle in needles:
            self.assertTrue(
                any(needle in item for item in got),
                f"no finding contains {needle!r}; actual findings:\n" + "\n".join(got[:10]),
            )


class Baseline(Case):
    def test_shipped_repository_is_green(self) -> None:
        self.assertGreen(ROOT)

    def test_measured_returns_all_ten_integers_in_key_order(self) -> None:
        got = guard.measured(ROOT)
        self.assertEqual(tuple(got), K)
        self.assertEqual(
            got,
            {
                K[0]: 1,
                K[1]: 1,
                K[2]: 6,
                K[3]: 0,
                K[4]: 2,
                K[5]: 5,
                K[6]: 0,
                K[7]: 1,
                K[8]: 5,
                K[9]: 17,
            },
        )

    def test_page_measured_block_matches_recomputed_tree(self) -> None:
        stated = guard.parse_measured((ROOT / guard.DOC).read_text(encoding="utf-8"))
        self.assertEqual(stated, guard.measured(ROOT))

    def test_measured_lines_stay_within_104_columns(self) -> None:
        lines = (ROOT / guard.DOC).read_text(encoding="utf-8").split("\n")
        start = next(i for i, line in enumerate(lines) if line.startswith("MEASURED:"))
        stop = start + 1
        while stop < len(lines) and lines[stop].strip():
            stop += 1
        self.assertTrue(all(len(line) <= 104 for line in lines[start:stop]))

    def test_pins_and_hops_cover_full_page(self) -> None:
        self.assertEqual(len(guard.HOPS), 10)
        self.assertGreaterEqual(len(guard.PINS), 65)
        self.assertEqual(len(guard.MEASURED_KEYS), 10)


class HonestMovesStayGreen(Case):
    def test_rewording_ordinary_prose_stays_green(self) -> None:
        root = stage()
        doc_edit(
            root,
            "The acceptance splits cleanly down its conjunction.",
            "The two clauses of the acceptance have opposite states today.",
        )
        self.assertGreen(root)

    def test_same_line_bare_cite_inherits_named_file(self) -> None:
        root = stage()
        doc_edit(
            root,
            "(`MlsReceiveRecoveryStartup.kt:332` and `MlsReceiveRecoveryStartup.kt:460`",
            "(`MlsReceiveRecoveryStartup.kt:332` and `:460`",
        )
        self.assertGreen(root)

    def test_renumber_pair_requires_shifting_pins_and_then_passes(self) -> None:
        root = stage()
        write(
            root,
            guard.OP_POLICY,
            "// header comment inserted by unrelated change\n"
            + (root / guard.OP_POLICY).read_text(encoding="utf-8"),
        )
        bump_cites(root, "operational_policy.rs", 1)
        self.assertFails(root, "no longer cites pinned witness `operational_policy.rs:16-22`")

        shifted = {
            (rel, a + (1 if rel == guard.OP_POLICY else 0), b + (1 if rel == guard.OP_POLICY else 0)): needle
            for (rel, a, b), needle in guard.PINS.items()
        }
        saved = guard.PINS
        try:
            guard.PINS = shifted
            self.assertGreen(root)
        finally:
            guard.PINS = saved

    def test_new_rust_unit_test_even_mentioning_remove_members_is_masked_and_cargo_tracks_it(self) -> None:
        root = stage()
        edit(
            root,
            guard.OP_POLICY,
            "#[cfg(test)]\nmod tests {",
            "#[cfg(test)]\nmod tests {\n    #[test]\n    fn dummy() { let _ = \"x\"; /* fake.remove_members() */ if false { dummy_g().remove_members(); } }",
        )
        before = guard.rust_test_count(ROOT)
        self.assertEqual(guard.rust_test_count(root), before + 1)
        doc_edit(root, f"**{before}** `#[test]`", f"**{before + 1}** `#[test]`")
        self.assertGreen(root)

    def test_page_quoting_an_earlier_recorded_discover_run_stays_green(self) -> None:
        root = stage()
        page = (root / guard.DOC).read_text(encoding="utf-8")
        cur = re.search(r"`Ran (\d+) tests`, OK", page)
        assert cur is not None
        disc = next(l for l in (root / guard.BASELINE).read_text(encoding="utf-8").split("\n") if "discover -s tools" in l)
        nums = re.findall(r"\b\d{3,5}\b", re.sub(r"20\d\d-\d\d-\d\d", "", disc))
        older = next(n for n in nums if n != cur.group(1))
        doc_edit(root, f"`Ran {cur.group(1)} tests`, OK", f"`Ran {older} tests`, OK")
        self.assertGreen(root)


class F1IdentityAndLayout(Case):
    def test_missing_page_fails_f1(self) -> None:
        root = stage()
        (root / guard.DOC).unlink()
        self.assertFails(root, "F1: missing security page")

    def test_missing_box_line_fails_f1(self) -> None:
        root = stage()
        edit(root, guard.DOC, "**Box:** P04-010", "Box: P04-010")
        self.assertFails(root, "F1: missing `**Box:**` header line")

    def test_contradictory_box_line_fails_f1(self) -> None:
        root = stage()
        edit(
            root,
            guard.DOC,
            "left open on purpose on 2026-11-17; this page does not tick it.",
            "closed by measurement yet left open on purpose; this page does not tick it.",
        )
        self.assertFails(root, "F1: `**Box:**` line says the box is both closed and left open")

    def test_paraphrased_demand_fails_f1(self) -> None:
        root = stage()
        doc_edit(root, "and suspected compromise.", "and possible key compromise.")
        self.assertFails(root, "F1: the page does not quote the roadmap demand verbatim")

    def test_paraphrased_acceptance_fails_f1(self) -> None:
        root = stage()
        doc_edit(root, "old secrets are not reused for new messages.", "prior keys are never reused for sends.")
        self.assertFails(root, "F1: the page does not quote the acceptance clause verbatim")

    def test_missing_numbered_section_fails_f1(self) -> None:
        root = stage()
        edit(root, guard.DOC, "## 5. Closure contract:", "## Closure contract:")
        self.assertFails(root, "F1: the page must keep all six numbered sections")

    def test_todo_or_fenced_block_or_overlong_prose_line_fails_f1(self) -> None:
        root = stage()
        inject_sentence(root, "TODO: revisit this paragraph.")
        self.assertFails(root, "F1: the page carries a TODO/TBD/FIXME/placeholder")

        root2 = stage()
        inject_sentence(root2, "```\nraw block\n```")
        self.assertFails(root2, "F1: fenced code block found")

        root3 = stage()
        inject_sentence(root3, "A " + ("very " * 26) + "wide prose line.")
        self.assertFails(root3, "limit 118")

    def test_dropping_non_claim_bullet_fails_f1(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        head, sep, tail = text.partition("**What is deliberately not claimed.**")
        bullets = re.split(r"(?=^- )", tail, flags=re.M)
        write(root, guard.DOC, head + sep + "".join(bullets[:4]))
        self.assertFails(root, "F1: `**What is deliberately not claimed.**` must list at least four")


class F2MeasuredDerivations(Case):
    def test_native_remove_members_adds_a_second_native_rotation_site(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".add_members(&staged_provider, &signing_key, &new_packages)",
            ".add_members(&staged_provider, &signing_key, &new_packages)?; group.remove_members(&staged_provider, &signing_key, &[])",
        )
        self.assertFails(root, f"F2: `{K[0]}` is 1 on the page but the tree measures 2")

    def test_another_native_self_update_makes_the_measured_count_two(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".add_members(&staged_provider, &signing_key, &new_packages)",
            ".add_members(&staged_provider, &signing_key, &new_packages)?; group.self_update(&staged_provider, &signing_key, Default::default())",
        )
        self.assertFails(root, f"F2: `{K[0]}` is 1 on the page but the tree measures 2")

    def test_commenting_out_native_add_members_flips_one_to_zero(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".add_members(&staged_provider, &signing_key, &new_packages)",
            "// .add_members(&staged_provider, &signing_key, &new_packages)",
        )
        self.assertFails(root, f"F2: `{K[1]}` is 1 on the page but the tree measures 0")

    def test_client_remove_device_caller_adds_to_six_self_update_references(self) -> None:
        root = stage()
        edit(
            root,
            guard.GROUP_REPO,
            "remote.removeMember(conversationId.value, memberId.value)",
            "remote.removeMember(conversationId.value, memberId.value); MlsProposalIntent.RemoveDevice(memberId)",
        )
        self.assertFails(root, f"F2: `{K[2]}` is 6 on the page but the tree measures 7")

    def test_mls_group_write_inside_remove_or_revoke_rpc_flips_zero_to_one(self) -> None:
        root = stage()
        edit(
            root,
            guard.SQL_REVOKE,
            "perform 'p02-039:end';",
            "update public.mls_conversation_groups set leaf_count = leaf_count where false; perform 'p02-039:end';",
        )
        self.assertFails(root, f"F2: `{K[3]}` is 0 on the page but the tree measures 1")

    def test_readding_blank_welcome_refusal_flips_server_blockers_to_three(self) -> None:
        # 20270118131700 drops both `..._welcome_nonempty` and the `p_welcome = ''` refusal on purpose. Putting the
        # refusal back is the live mutation now, because the count rests at 2 and the page must move with it.
        root = stage()
        edit(root, guard.SQL_ACCEPT, "       or p_welcome is null",
             "       or p_welcome is null or p_welcome = ''")
        self.assertFails(root, f"F2: `{K[4]}` is 2 on the page but the tree measures 3")

    def test_dropping_welcome_not_null_flips_server_blockers_to_one(self) -> None:
        root = stage()
        write(
            root,
            f"{guard.SQL_DIR}/20270201000000_nullable_welcome.sql",
            "alter table public.mls_group_commit_events alter column welcome drop not null;\n",
        )
        self.assertFails(root, f"F2: `{K[4]}` is 2 on the page but the tree measures 1")

    def test_dropping_active_device_predicate_flips_five_to_four(self) -> None:
        root = stage()
        edit(root, guard.SQL_ACK, "and d.lifecycle = 'active'", "and d.lifecycle <> 'deleted'")
        self.assertFails(root, f"F2: `{K[5]}` is 5 on the page but the tree measures 4")

    def test_adding_active_device_check_to_commit_mls_message_flips_zero(self) -> None:
        root = stage()
        edit(
            root,
            guard.SQL_COMMIT,
            "    -- `p_mls_epoch` is an authenticated-envelope claim, not the Delivery Service's epoch truth.",
            "    if not exists (select 1 from public.mls_devices d where d.device_id = envelope_sender_device and d.lifecycle = 'active') then raise exception 'device_not_active' using errcode = 'EE025'; end if;\n    -- `p_mls_epoch` is an authenticated-envelope claim, not the Delivery Service's epoch truth.",
        )
        self.assertFails(root, f"F2: `{K[6]}` is 0 on the page but the tree measures 2")

    def test_removing_post_ratchet_digest_guard_flips_one_to_zero(self) -> None:
        root = stage()
        edit(root, guard.SEND, "if pre_digest == post_digest", "if false")
        self.assertFails(root, f"F2: `{K[7]}` is 1 on the page but the tree measures 0")

    def test_changing_max_past_epochs_flips_five_to_six(self) -> None:
        root = stage()
        edit(root, guard.OP_POLICY, "const MAX_PAST_EPOCHS: usize = 5;", "const MAX_PAST_EPOCHS: usize = 6;")
        self.assertFails(root, f"F2: `{K[8]}` is 5 on the page but the tree measures 6")

    def test_removing_one_group_tombstone_guard_flips_seventeen_to_sixteen(self) -> None:
        root = stage()
        edit(root, guard.SEND, "if group_is_deleted(&host, &group_deletion_tombstone_key(&group_id.0))", "if false")
        self.assertFails(root, f"F2: `{K[9]}` is 17 on the page but the tree measures 16")

    def test_editing_measured_number_on_page_without_code_change_fails_f2(self) -> None:
        root = stage()
        doc_edit(root, "opaque GroupId=17.", "opaque GroupId=12.")
        self.assertFails(root, f"F2: `{K[9]}` is 12 on the page but the tree measures 17")

    def test_missing_or_malformed_measured_block_fails_f2(self) -> None:
        root = stage()
        edit(root, guard.DOC, "MEASURED:", "COUNTS:")
        self.assertFails(root, "F2: missing or unparsable `MEASURED:` block")

        root2 = stage()
        edit(root2, guard.DOC, "opaque GroupId=17.", "opaque GroupId=11; surprise extra key=4.")
        self.assertFails(root2, "F2: MEASURED key mismatch")


class F3BidirectionalCheckbox(Case):
    def test_ticking_roadmap_while_gaps_are_zero_fails_f3(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [ ] **P04-010 [IMPL]**", "- [x] **P04-010 [IMPL]**")
        self.assertFails(root, "F3: P04-010 is ticked `[x]`")

    def test_dropping_left_open_phrase_while_gaps_are_zero_fails_f3(self) -> None:
        root = stage()
        edit(
            root,
            guard.DOC,
            "left open on purpose on 2026-11-17; this page does not tick it.",
            "recorded on 2026-11-17 against the repository tree.",
        )
        self.assertFails(root, "F3: P04-010's rotation triggers are still absent")

    def test_landing_all_first_half_producers_forces_reopening_the_open_status(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".add_members(&staged_provider, &signing_key, &new_packages)",
            ".add_members(&staged_provider, &signing_key, &new_packages)?; group.remove_members(&staged_provider, &signing_key, &[])",
        )
        edit(
            root,
            guard.GROUP_REPO,
            "remote.removeMember(conversationId.value, memberId.value)",
            "remote.removeMember(conversationId.value, memberId.value); MlsProposalIntent.RemoveDevice(memberId)",
        )
        write(
            root,
            f"{guard.SQL_DIR}/20270201000000_nullable_welcome.sql",
            "alter table public.mls_group_commit_events alter column welcome drop not null;\n",
        )
        edit(root, guard.SQL_ACCEPT, "       or p_welcome is null", "       or false")
        edit(
            root,
            guard.SQL_ACCEPT,
            "set leaf_count = leaf_count + coalesce(array_length(p_key_packages, 1), 0)",
            "set leaf_count = leaf_count - p_removed + coalesce(array_length(p_key_packages, 1), 0)",
        )
        sync_measured_on_page(root)
        self.assertFails(root, "F3: Remove/SelfUpdate producers and welcomeless commit support are all non-zero")

    def test_ticking_roadmap_fails_if_the_replay_identity_breaks_even_after_first_half_lands(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".add_members(&staged_provider, &signing_key, &new_packages)",
            ".add_members(&staged_provider, &signing_key, &new_packages)?; group.remove_members(&staged_provider, &signing_key, &[])",
        )
        edit(
            root,
            guard.GROUP_REPO,
            "remote.removeMember(conversationId.value, memberId.value)",
            "remote.removeMember(conversationId.value, memberId.value); MlsProposalIntent.RemoveDevice(memberId)",
        )
        write(
            root,
            f"{guard.SQL_DIR}/20270201000000_nullable_welcome.sql",
            "alter table public.mls_group_commit_events alter column welcome drop not null;\n",
        )
        edit(root, guard.SQL_ACCEPT, "       or p_welcome is null", "       or false")
        edit(
            root,
            guard.SQL_ACCEPT,
            "set leaf_count = leaf_count + coalesce(array_length(p_key_packages, 1), 0)",
            "set leaf_count = leaf_count - p_removed",
        )
        # P04-014 retired the server epoch gate, so §3's ledger fence is now the byte-exact replay identity.
        # Both the pre-insert lookup and the concurrent-insert re-read compare it; break both.
        text = (root / guard.SQL_COMMIT).read_text(encoding="utf-8")
        assert text.count("saved.epoch is distinct from p_mls_epoch") == 2
        write(
            root,
            guard.SQL_COMMIT,
            text.replace("saved.epoch is distinct from p_mls_epoch", "saved.epoch is not distinct from p_mls_epoch"),
        )
        edit(root, guard.ROADMAP, "- [ ] **P04-010 [IMPL]**", "- [x] **P04-010 [IMPL]**")
        # Re-derive the MEASURED line so the only reason the tick is refused is the broken non-reuse fence,
        # not a stale figure that hides it.
        sync_measured_on_page(root)
        self.assertFails(root, "F3: P04-010 is ticked `[x]`", "non_reuse_ok=False")

    def test_breaking_sender_ratchet_check_invalidates_holds_verdict(self) -> None:
        root = stage()
        edit(root, guard.SEND, "if pre_digest == post_digest", "if false")
        self.assertFails(root, "F3: §1 still marks the second acceptance clause `**Holds**`")


class F4CitesPinsAndHops(Case):
    def test_orphan_bare_cite_on_new_line_fails_f4(self) -> None:
        root = stage()
        inject_sentence(root, "See `send.rs:709` for encryption\nand `:726` on the next line without naming the file.")
        self.assertFails(root, "F4: line", "orphan bare cite `:726`")

    def test_out_of_range_cite_fails_f4(self) -> None:
        root = stage()
        inject_sentence(root, "Out of range witness at `operational_policy.rs:9999`.")
        self.assertFails(root, "falls outside file length")

    def test_blank_line_cite_fails_f4(self) -> None:
        root = stage()
        blank = blank_line_in(root, guard.OP_POLICY)
        inject_sentence(root, f"Blank line witness at `operational_policy.rs:{blank}`.")
        self.assertFails(root, "lands on blank line(s)")

    def test_unknown_filename_cite_fails_f4(self) -> None:
        root = stage()
        inject_sentence(root, "Phantom file witness at `ImaginaryRotator.kt:12`.")
        self.assertFails(root, "cites unknown file `ImaginaryRotator.kt`")

    def test_removing_pinned_cite_from_page_fails_f4(self) -> None:
        root = stage()
        edit(root, guard.DOC, "`MlsRemoteRejection.kt:173`", "the rejection enum")
        self.assertFails(root, "F4: the page no longer cites pinned witness `MlsRemoteRejection.kt:173`")

    def test_mutating_hop_heading_fails_f4(self) -> None:
        root = stage()
        edit(
            root,
            guard.DOC,
            "6. **Honest-sender deadlock and Add-before-checkpoint ordering.**",
            "6. **Sender behaviour after a change.**",
        )
        self.assertFails(root, "F4: chain hop 6")


class F5CrossLayerCoherence(Case):
    def test_weakening_committed_leaf_equality_fails_f5(self) -> None:
        root = stage()
        edit(root, guard.LEAF_SET, "committed == it.leaves", "committed.containsAll(it.leaves)")
        self.assertFails(root, "F5:", "weakened the active-only exact committed-leaf equality check")

    def test_fixing_36_byte_conversation_id_without_updating_hop_4_fails_f5(self) -> None:
        root = stage()
        edit(root, guard.DELETION, "conversationId.encodeToByteArray()", "decodeOpaqueGroupId(conversationId)")
        self.assertFails(root, "no longer encodes the 36-byte conversation UUID")

    def test_adding_self_removed_handler_challenges_stale_zero_in_hop_2(self) -> None:
        root = stage()
        edit(
            root,
            guard.LIFECYCLE,
            ".merge_staged_commit(&staged_provider, *staged_commit)",
            ".merge_staged_commit(&staged_provider, *staged_commit)?; let _ = staged.self_removed()",
        )
        self.assertFails(root, "gained a `self_removed()` handler while hop 2 still counts 0")

    def test_calling_native_prepare_inside_submit_fails_f5(self) -> None:
        root = stage()
        edit(
            root,
            guard.SENDER,
            "val authorization = ready[clientMessageId]",
            "native.prepare(conversationId); val authorization = ready[clientMessageId]",
        )
        self.assertFails(root, "`submit()` calls `native.prepare(`")

    def test_unguarded_second_create_message_fails_f5(self) -> None:
        root = stage()
        write(
            root,
            guard.SEND,
            (root / guard.SEND).read_text(encoding="utf-8")
            + "\nfn leak_send(g: &mut MlsGroup) { let _ = g.create_message(); }\n",
        )
        self.assertFails(root, "F5: found 2 production `.create_message(` call(s) but only 1 enforce")

    def test_drifting_kotlin_retained_epochs_or_keepall_rejection_fails_f5(self) -> None:
        root = stage()
        edit(root, guard.LEAF_STORE, "MAX_RETAINED_PAST_EPOCHS: Long = 5L", "MAX_RETAINED_PAST_EPOCHS: Long = 4L")
        self.assertFails(root, "MAX_RETAINED_PAST_EPOCHS does not match")

        root2 = stage()
        edit(
            root2,
            guard.OP_POLICY,
            "return Err(MlsOperationalConfigError::KeepAllForbidden)",
            "/* weakened */",
        )
        self.assertFails(root2, "lost KeepAll rejection")

    def test_adding_active_filter_to_get_mls_group_commit_events_fails_f5(self) -> None:
        root = stage()
        edit(root, guard.SQL_EVENTS, "where d.user_id = me;", "where d.user_id = me and d.lifecycle = 'active';")
        edit(
            root,
            guard.SQL_COMMIT,
            "     where d.user_id = me;",
            "     where d.user_id = me and d.lifecycle = 'active';",
        )
        self.assertFails(root, "F5: `get_mls_group_commit_events` gained an active-device filter")

    def test_dropping_p03_098_non_eviction_copy_fails_f5(self) -> None:
        root = stage()
        edit(
            root,
            guard.STRINGS,
            "It is not removed from encrypted conversations it has already joined",
            "It is immediately removed from every encrypted group",
        )
        self.assertFails(root, "changed the P03-098 non-eviction revoke copy")


class F6OverreachNegationAware(Case):
    def test_claiming_box_is_closed_fails_f6(self) -> None:
        root = stage()
        inject_sentence(root, "Therefore P04-010 is now closed across the client and server.")
        self.assertFails(root, "F6: overreach (claims P04-010 is closed")

    def test_claiming_revoke_or_remove_evicts_leaf_fails_f6(self) -> None:
        root = stage()
        inject_sentence(root, "Calling revoke_mls_device evicts the revoked leaf on the next send.")
        self.assertFails(root, "F6: overreach (claims a membership-removal or device-revocation RPC evicts")

    def test_claiming_shipped_self_update_or_pcs_fails_f6(self) -> None:
        root = stage()
        inject_sentence(root, "The coordinator schedules periodic self-update commits on active devices.")
        self.assertFails(root, "F6: overreach (claims the shipped tree performs self-update")

    def test_claiming_delete_conversation_group_erases_opaque_group_fails_f6(self) -> None:
        root = stage()
        inject_sentence(root, "On exit, deleteConversationGroup erases the opaque OpenMLS GroupId immediately.")
        self.assertFails(root, "F6: overreach (claims deleteConversationGroup erases the opaque")

    def test_claiming_commit_mls_message_checks_active_device_fails_f6(self) -> None:
        root = stage()
        inject_sentence(root, "At admission, commit_mls_message verifies the sending device is active.")
        self.assertFails(root, "F6: overreach (claims commit_mls_message or send_mls_message enforces")

    def test_negation_stays_green_while_post_contrast_overreach_fails(self) -> None:
        honest = stage()
        inject_sentence(honest, "In practice revoke_mls_device never evicts a leaf from any group.")
        self.assertGreen(honest)

        slip = stage()
        inject_sentence(slip, "Nothing crashes on exit, but revoke_mls_device evicts the target leaf immediately.")
        self.assertFails(slip, "F6: overreach")


class F7DeploymentLayersAndRegistration(Case):
    def test_dropping_select_only_or_project_ref_fails_f7(self) -> None:
        root = stage()
        edit(root, guard.DOC, "`select`-only", "read-only")
        self.assertFails(root, "F7: deployment read is missing read-only query discipline")

        root2 = stage()
        edit(root2, guard.DOC, "`wflcfgmqwymgqnuuxwqc`", "the production database")
        edit(root2, guard.DOC, "`wflcfgmqwymgqnuuxwqc`", "the production database")
        self.assertFails(root2, "F7: deployment read is missing Supabase project ref")

    def test_adding_last_resort_column_in_migration_fails_f7(self) -> None:
        root = stage()
        write(
            root,
            f"{guard.SQL_DIR}/20270201000001_last_resort.sql",
            "alter table public.mls_key_packages add column last_resort boolean not null default false;\n",
        )
        self.assertFails(root, "F7: migrations now define a `last_resort` column")

    def test_missing_probe_layer_fails_f7(self) -> None:
        root = stage()
        edit(root, guard.DOC, "- `probe`: **not run.**", "- probe summary: deferred.")
        self.assertFails(root, "F7: `**Layer status.**` carries no verdict for `probe`")

    def test_undated_device_run_claim_fails_f7(self) -> None:
        root = stage()
        doc_edit(
            root,
            "- `device`: **not run, and blocked for the reason the owner recorded on 2026-11-17**",
            "- `device`: **executed on two physical handsets and passed.** Note recorded on 2026-11-17",
        )
        self.assertFails(root, "F7: `device` verdict reads as a run without an ISO date")

    def test_unrecorded_gradle_quote_fails_f7(self) -> None:
        root = stage()
        p = root / guard.HANDOFF
        old = "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)"
        new = "TOTAL 580 tests 0 failed 0 errors 0 skipped (76 classes)"
        txt = p.read_text(encoding="utf-8")
        assert old in txt
        p.write_text(txt.replace(old, new), encoding="utf-8")
        self.assertFails(root, "F7: `gradle` layer quotes")

    def test_invented_unit_test_count_fails_f7(self) -> None:
        root = stage()
        page = (root / guard.DOC).read_text(encoding="utf-8")
        cur = re.search(r"`Ran (\d+) tests`, OK", page)
        assert cur is not None
        doc_edit(root, f"`Ran {cur.group(1)} tests`, OK", "`Ran 9876 tests`, OK")
        self.assertFails(root, "does not record as a run")

    def test_missing_or_incomplete_baseline_row_fails_f7(self) -> None:
        root = stage()
        base = (root / guard.BASELINE).read_text(encoding="utf-8")
        row = next(line for line in base.split("\n") if line.startswith(f"| `python3 {guard.GATE}` |"))
        write(root, guard.BASELINE, base.replace(row + "\n", "", 1))
        self.assertFails(root, "is not registered as an exit-0 entry point")

        root2 = stage()
        write(root2, guard.BASELINE, base.replace(row, row.replace("**P04-010", "**P04-01x"), 1))
        self.assertFails(root2, "must name both `**P04-010` and")

    def test_dropping_left_open_on_purpose_from_roadmap_subbullet_fails_f7(self) -> None:
        root = stage()
        edit(
            root,
            guard.ROADMAP,
            f"  * **MEASURED 2026-11-17 — left OPEN on purpose.** The page is `{guard.DOC}`",
            f"  * **MEASURED 2026-11-17 — documented.** The page is `{guard.DOC}`",
        )
        self.assertFails(root, "sub-bullet must say `left OPEN on purpose`")


if __name__ == "__main__":
    unittest.main(verbosity=2)
