"""Mutation cases for the Realtime authorization-cache limits document gate.

The page this gate owns makes one argument in three sections: the hint channel is authorized once, the reads are
authorized per query, and neither of those says anything about keys. Every link in that chain is a fact about a
policy, a function body or a count of call sites, so each case here breaks one link *in the tree* (not in the
prose) and expects the finding that describes it. Two cases exist because of how my first draft behaved: one
caught the claim rule firing on the document's own data line, the other proves a policy that a later migration
drops is not counted as living.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-realtime-authz-cache-limits-doc.py")
SPEC = importlib.util.spec_from_file_location("verify_realtime_authz_cache_limits_doc", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MESSAGING = "supabase/migrations/20261008200000_messaging.sql"
HARDENING = "supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
GROUP_EVENTS = "supabase/migrations/20261015120800_group_photos_and_membership_events.sql"
REL = [guard.DOC, guard.ADR002, guard.ROADMAP, MESSAGING, HARDENING, GROUP_EVENTS]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="realtime-authz-"))
    for rel in REL:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    keep = {Path(r).name for r in (MESSAGING, HARDENING, GROUP_EVENTS)}
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        if extra.name not in keep:
            shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    """Replace every occurrence — a page may cite a borrowed invariant twice, and the rule asks whether it cites it
    at all, so removing one mention proves nothing."""
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new), encoding="utf-8")
    return root


def edit_span(root: Path, rel: str, pattern: str, new: str) -> Path:
    """Replace a wrapped prose span by regex, because the document reflows at ~110 columns and the gate reads it
    flattened — a needle with a single space would match the rule's text and not the file's."""
    path = root / rel
    text = path.read_text(encoding="utf-8")
    hit = re.search(pattern, text)
    assert hit, f"pattern found nothing in {rel}: {pattern[:60]!r}"
    path.write_text(text[: hit.start()] + new + text[hit.end():], encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_tree_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_derivation_agrees_with_the_document(self):
        root = stage()
        want = guard.measured(root)
        self.assertEqual(1, want["membership-gated SELECT policies on realtime.messages"])
        self.assertEqual(1, want["membership-gated SELECT policies on public.messages"])
        self.assertEqual(0, want["membership writes inside accept_mls_group_commit"])
        self.assertEqual(1, want["membership deletes inside remove_group_member"])
        self.assertEqual(0, want["client paths that can produce a leaf-evicting commit"])
        self.assertEqual([], guard.findings(root))

    def test_missing_document_is_the_only_finding(self):
        root = stage()
        (root / guard.DOC).unlink()
        self.assertEqual([f"{guard.DOC} is missing; the box has no written answer to check"], guard.findings(root))

    def test_each_clause_is_a_head(self):
        for heading in guard.CLAUSES:
            root = edit(stage(), guard.DOC, heading, "## Renamed for no reason")
            found = guard.findings(root)
            self.assertTrue(any("D1:" in f and heading in f for f in found), (heading, found))

    def test_borrowed_invariants_must_be_attributed(self):
        # The page's "a stale hint is a limit, not a leak" argument is only true while another gate keeps hints
        # payload-free; it may rely on that gate but may not present the reliance as its own finding.
        root = edit_all(stage(), guard.DOC, guard.HINTS_GATE, "some other checker")
        self.assertTrue(any("D1:" in f and "no payload" in f for f in guard.findings(root)), guard.findings(root))
        other = edit_all(stage(), guard.DOC, guard.GROUP_DOC, "another page")
        self.assertTrue(any("D1:" in f and "already-held rows" in f for f in guard.findings(other)),
                        guard.findings(other))

    def test_a_policy_dropped_by_a_later_migration_is_not_alive(self):
        root = stage()
        drop = root / guard.MIG / "99991231235959_drop_realtime_broadcast_policy.sql"
        text = (ROOT / MESSAGING).read_text(encoding="utf-8")
        name = re.search(r"create policy \"([^\"]+)\"\s+on realtime\.messages for select", text).group(1)
        drop.write_text(f'drop policy "{name}" on realtime.messages;\n', encoding="utf-8")
        # The inbox policy survives, which is the point: counting *policies* would report a smaller change than the
        # one that matters, so the gate counts the membership-gated ones.
        state = guard.policy_state(root, "realtime.messages", "select")
        # Presence and inbox policies survive — only the membership-gated one is gone, which is exactly the
        # distinction the gate counts. A case asserting "no policies at all" would be measuring the wrong thing.
        self.assertNotIn(name, state)
        self.assertEqual([], [n for n, clause in state.items() if guard.MEMBERSHIP in clause])
        found = guard.findings(root)
        self.assertTrue(any("D2:" in f and "membership-gated SELECT policies on realtime.messages" in f for f in found),
                        found)
        self.assertTrue(any("no winning SELECT policy" in f for f in found), found)

    def test_a_read_path_that_stops_being_membership_gated_is_a_finding(self):
        root = edit(stage(), MESSAGING, "using (public.is_conversation_participant(conversation_id));",
                    "using (true);")
        found = guard.findings(root)
        self.assertTrue(any("D2:" in f and "public.messages" in f and "the tree gives 0" in f for f in found), found)

    def test_the_commit_path_gaining_a_membership_write_is_a_finding(self):
        # §3's whole point is that a merged commit changes epochs, not membership. If that stops being true, the
        # page is wrong — and the page has to be told before someone reads "the two acts are separate" again.
        root = stage()
        body = guard.function_body(root, guard.COMMIT_FN)
        needle = "    insert into public.mls_group_commit_events"
        assert needle in body
        path = root / HARDENING
        text = path.read_text(encoding="utf-8")
        path.write_text(text.replace(needle,
                                     "    delete from public.conversation_participants where false;\n" + needle, 1),
                        encoding="utf-8")
        self.assertEqual(1, guard.measured(root)["membership writes inside accept_mls_group_commit"])
        found = guard.findings(root)
        self.assertTrue(any("D2:" in f and "membership writes inside accept_mls_group_commit" in f for f in found),
                        found)

    def test_a_measured_line_that_is_only_stale_by_one_is_still_stale(self):
        root = edit(stage(), guard.DOC, "leaf-evicting commit = 0", "leaf-evicting commit = 2")
        found = guard.findings(root)
        self.assertTrue(any("D2:" in f and "the tree gives 0" in f for f in found), found)
        other = edit(stage(), guard.DOC, "membership writes inside accept_mls_group_commit = 0; ", "")
        self.assertTrue(any("D2:" in f and "dropped `membership writes" in f for f in guard.findings(other)),
                        guard.findings(other))
        third = edit(stage(), guard.DOC, "leaf-evicting commit = 0", "leaf-evicting commit = zero")
        self.assertTrue(any("D2:" in f and "not an integer" in f for f in guard.findings(third)),
                        guard.findings(third))

    def test_the_claim_rule_fires_on_the_false_sentence_and_not_the_honest_one(self):
        root = edit(stage(), guard.DOC, "## 2. Old ciphertext",
                    "The membership policy prevents a removed device from reading future messages.\n\n## 2. Old ciphertext")
        found = guard.findings(root)
        self.assertTrue(any("D4:" in f and "transport boundary" in f for f in found), found)
        honest = edit(stage(), guard.DOC, "## 2. Old ciphertext",
                      "The membership policy stops the server serving them new rows. It does not evict the leaf.\n\n"
                      "## 2. Old ciphertext")
        self.assertEqual([], guard.findings(honest))

    def test_the_data_line_is_not_prose(self):
        # The first draft scanned the `MEASURED:` line as a sentence, so it reported a claim the page never made
        # (and would have been silenced by adding a full stop, which is the sign of a rule aimed at the wrong text).
        root = edit(stage(), guard.DOC, "client paths that can produce a leaf-evicting commit = 0",
                    "client paths that can produce a leaf-evicting commit = 0; policy stops nothing later = 1")
        found = guard.findings(root)
        self.assertTrue(any("D2:" in f for f in found), found)
        self.assertFalse(any("D4:" in f for f in found), found)

    def test_the_balancing_clause_is_required(self):
        root = edit_span(stage(), guard.DOC, r"transport revocation\s+is real and\s+cryptographic eviction is not",
                        "the two boundaries are simply different")
        self.assertTrue(any("D4:" in f and "balancing clause" in f for f in guard.findings(root)), guard.findings(root))

    def test_the_reason_on_record_in_adr_0002_cannot_vanish(self):
        root = edit(stage(), guard.ADR002, "Postgres Changes runs an RLS check per subscriber per change",
                    "Broadcast was chosen for scale")
        self.assertTrue(any("D3:" in f and "per-change RLS" in f for f in guard.findings(root)), guard.findings(root))

    def test_the_boxes_have_to_move_with_the_page(self):
        root = edit(stage(), guard.ROADMAP, "- [x] **P04-020", "- [ ] **P04-020")
        self.assertTrue(any("D5:" in f and "unchecked" in f for f in guard.findings(root)), guard.findings(root))
        other = edit(stage(), guard.ROADMAP, "- [ ] **P04-068", "- [x] **P04-068")
        self.assertTrue(any("D5:" in f and "P04-068 is checked" in f for f in guard.findings(other)),
                        guard.findings(other))
        third = stage()
        path = third / guard.ROADMAP
        lines = [l for l in path.read_text(encoding="utf-8").split("\n") if not l.startswith("- [ ] **P04-068")]
        path.write_text("\n".join(lines), encoding="utf-8")
        self.assertTrue(any("D5:" in f and "lost P04-068" in f for f in guard.findings(third)),
                        guard.findings(third))

    def test_layer_status_is_per_layer_and_accepts_real_evidence(self):
        root = edit(stage(), guard.DOC, guard.STATUS_MARKER, "**Status:**")
        self.assertTrue(any("no `**Layer status.**` bullet" in f for f in guard.findings(root)), guard.findings(root))
        boast = edit(stage(), guard.DOC, "`device`: none; how the removal refusal renders in the UI is P04-044/P04-046's observation.",
                     "`device`: verified end to end, all green.")
        self.assertTrue(any("the `device` verdict reads as a run but cites no date" in f for f in guard.findings(boast)),
                        guard.findings(boast))
        # A layer whose probe finally ran must be writable down as evidence, not confessed as a gap.
        evidenced = edit(stage(), guard.DOC, "`probe`: **not run**,",
                         "`probe`: executed 2026-11-18 on two devices, `4 passed; 0 failed`,")
        self.assertFalse(any("the `probe` verdict" in f for f in guard.findings(evidenced)),
                         guard.findings(evidenced))


if __name__ == "__main__":
    unittest.main()
