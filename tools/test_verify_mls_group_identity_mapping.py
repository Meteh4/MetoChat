"""Mutation cases for the MLS group-identity / suite-mapping gate (roadmap P04-002).

The page claims four things: the GroupId is a binding and never a derivation, one ciphersuite is spoken across three
layers, the row itself carries the format discriminator, and no client can relabel a legacy conversation. Each is a
fact about a file, so each case breaks that fact *in a copy of the tree* and expects the finding that names it.

Two cases are here because the first version of this gate was wrong rather than the page: `FN_DEF` used an identifier
class of `[a-z_]+`, which truncates `set_group_e2ee_enabled` at the first digit, and the scanner required
`create or replace function`, which the rollout migration does not say. Both made the tool report "no mutator of the
encryption flag exists" — a green that would have survived an actual client-callable conversion. The gate now finds
356 function definitions where it found 353; `test_a_mutator_written_with_a_bare_create_function_is_still_seen` keeps
that difference from being lost.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-group-identity-mapping.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_group_identity_mapping", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
RELS = [guard.DOC, guard.ROADMAP, guard.ENVELOPE, guard.PROCESSOR, guard.NATIVE_LIFECYCLE, guard.NATIVE_AAD]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-identity-"))
    for rel in RELS:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def _write(root: Path, rel: str, text: str) -> None:
    (root / rel).write_text(text, encoding="utf-8")


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    _write(root, rel, text.replace(old, new, 1))
    return root


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    _write(root, rel, text.replace(old, new))
    return root


def edit_span(root: Path, rel: str, pattern: str, new: str) -> Path:
    path = root / rel
    text = path.read_text(encoding="utf-8")
    hit = re.search(pattern, text)
    assert hit, f"pattern found nothing in {rel}: {pattern[:60]!r}"
    _write(root, rel, text[: hit.start()] + new + text[hit.end():])
    return root


def add_migration(root: Path, name: str, body: str) -> Path:
    _write(root, f"{guard.MIG}/{name}", body.strip() + "\n")
    return root


def drop_clause(root: Path, heading: str) -> Path:
    """Remove a whole numbered section — the way a successor edit would: heading plus its body."""
    text = (root / guard.DOC).read_text(encoding="utf-8")
    start = text.index(heading)
    nxt = text.find("\n## ", start + len(heading))
    _write(root, guard.DOC, text[:start].rstrip() + "\n" + (text[nxt:] if nxt > 0 else ""))
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    # ---- baseline --------------------------------------------------------------------------------------------

    def test_the_real_page_passes_the_real_gate(self) -> None:
        self.assertEqual([], guard.findings(ROOT))

    def test_a_missing_page_has_no_fallback(self) -> None:
        root = stage()
        (root / guard.DOC).unlink()
        self.assertTrue(any("is missing" in f for f in guard.findings(root)))

    # ---- B2/B5: the row-level discriminator ------------------------------------------------------------------

    def test_a_fourth_row_shape_is_reported_twice_on_purpose(self) -> None:
        root = stage()
        add_migration(root, "20270302000000_fourth_binding_branch.sql", f"""
            alter table public.messages drop constraint {guard.CONSTRAINT};
            alter table public.messages add constraint {guard.CONSTRAINT} check (
                (mls_transport is null and mls_group_id is null and mls_epoch is null and mls_message_digest is null)
                or (mls_transport is not null and mls_group_id is null and mls_epoch is null and mls_message_digest is null)
                or (mls_transport is not null and mls_group_id ~ '^[A-Za-z0-9_-]{{2,340}}$' and mls_epoch >= 0
                    and mls_message_digest is not null)
                or (mls_transport is null and mls_group_id is not null)
            ) not valid;
            """)
        found = guard.findings(root)
        self.assertTrue(any("B2:" in f and "gives 4" in f for f in found), found)
        self.assertTrue(any("B5:" in f and "defines 4 row shape(s)" in f for f in found), found)

    def test_a_tombstone_free_clearing_makes_relabelling_possible(self) -> None:
        root = stage()
        add_migration(root, "20270302000100_unbind_rows.sql", """
            create function public.unbind_mls_attempt(p_message_id uuid)
            returns void
            language plpgsql
            security definer
            set search_path = ''
            as $$
            begin
                update public.messages
                   set mls_transport = null
                 where id = p_message_id;
            end;
            $$;
            """)
        found = guard.findings(root)
        self.assertTrue(any("clear a bound mls_transport without tombstoning" in f for f in found), found)

    def test_a_history_clause_may_not_be_dropped(self) -> None:
        root = stage()
        drop_clause(root, "## 4. The row-level discriminator")
        self.assertTrue(any("lost the clause" in f and "row-level discriminator" in f
                            for f in guard.findings(root)))

    # ---- B5: the flag, seen through both scanner traps -------------------------------------------------------

    def test_a_mutator_written_with_a_bare_create_function_is_still_seen(self) -> None:
        root = stage()
        add_migration(root, "20270302000200_client_rollout.sql", """
            create function public.set_group_e2ee_flag_for_all(p_conversation_id uuid, p_enabled boolean)
            returns void
            language plpgsql
            security definer
            set search_path = ''
            as $$
            begin
                update public.conversations set group_e2ee_enabled = p_enabled where id = p_conversation_id;
            end;
            $$;
            grant execute on function public.set_group_e2ee_flag_for_all(uuid, boolean) to authenticated;
            """)
        found = guard.findings(root)
        self.assertTrue(any("client-callable function(s) can flip a conversation's MLS flag" in f for f in found),
                        found)
        self.assertTrue(any("reads 0 but the tree gives 1" in f for f in found), found)

    def test_the_real_mutator_is_visible_even_though_it_is_not_or_replace(self) -> None:
        # The metric is 0 because the one mutator has no client grant, not because the scanner found nothing.
        root = stage()
        self.assertEqual([], guard.findings(root))
        _found, notes = guard.check(root)
        joined = " ".join(notes)
        self.assertIn("flag mutators: set_group_e2ee_enabled", joined)
        self.assertIn("client-granted: (none)", joined)
        # 361 after later migrations grew the function set past the sequence migration's +3.
        self.assertIn("361 function definitions", joined)

    # ---- B3: one suite, three layers -------------------------------------------------------------------------

    def test_a_second_ciphersuite_in_the_migrations_is_a_protocol_change(self) -> None:
        root = stage()
        add_migration(root, "20270302000300_second_suite.sql", """
            alter table public.mls_key_packages add constraint mls_key_packages_suite_alt
                check (ciphersuite in ('MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519',
                                       'MLS_256_DHKEM521_AES256GCM_SHA512_Ed448'));
            """)
        found = guard.findings(root)
        self.assertTrue(any("`ciphersuite values named in the migration tree` reads 1 but the tree gives 2" in f
                            for f in found), found)

    def test_native_diverging_from_the_sql_suite_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.NATIVE_LIFECYCLE,
             'const SUPPORTED_CIPHERSUITE: &str = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";',
             'const SUPPORTED_CIPHERSUITE: &str = "MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519";')
        self.assertTrue(any("B3:" in f and "have diverged" in f for f in guard.findings(root)))

    def test_a_quiet_envelope_prefix_change_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.NATIVE_AAD, "const VERSION_AND_CIPHERSUITE: [u8; 3] = [2, 0, 1];",
             "const VERSION_AND_CIPHERSUITE: [u8; 3] = [2, 0, 2];")
        self.assertTrue(any("B3:" in f and "envelope prefix is" in f for f in guard.findings(root)))

    # ---- B2: the envelope's own shape -------------------------------------------------------------------------

    def test_a_seventh_envelope_field_moves_the_count_and_the_promise(self) -> None:
        root = stage()
        edit(root, guard.ENVELOPE, "            messageBytes,\n        )",
             "            messageBytes,\n            context.senderDeviceId.encodeToByteArray(),\n        )")
        found = guard.findings(root)
        self.assertTrue(any("`length-prefixed fields in the version-2 envelope` reads 6 but the tree gives 7" in f
                            for f in found), found)
        # The same edit leaves the AAD projection at six, and that divergence is the more dangerous half.
        self.assertTrue(any("B3:" in f and "authenticated-data projection covers 6" in f for f in found), found)

    def test_a_refusal_removed_from_the_enum_is_reported(self) -> None:
        root = stage()
        edit(root, guard.ENVELOPE, "    /** The envelope's epoch does not match the caller's expected committed epoch. */\n    WrongEpoch,\n", "")
        self.assertTrue(any("`envelope refusal kinds` reads 6 but the tree gives 5" in f
                            for f in guard.findings(root)))

    # ---- B1/B4: citations, quotes, and the forbidden sentence --------------------------------------------------

    def test_borrowed_authority_may_not_be_reclaimed(self) -> None:
        root = stage()
        edit_all(root, guard.DOC, "tools/verify-admin-sql-authority.py", "the submit-path guard")
        found = guard.findings(root)
        self.assertTrue(any("B1:" in f and "tools/verify-admin-sql-authority.py" in f for f in found), found)

    def test_the_envelopes_prohibition_must_be_quoted_not_paraphrased(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\"Typed parse/encode refusal; callers must not retry\s+these bytes through the "
                                   r"legacy decoder\"\*",
                  "*the legacy path is documented as unsupported*")
        found = guard.findings(root)
        self.assertTrue(any("B4:" in f and "no longer quoted" in f for f in found), found)

    def test_a_sentence_about_converting_stored_rows_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"Two more edges of the same guarantee",
                  "The rollout converts every stored legacy row into an MLS group message, and the flag upgrades "
                  "existing ciphertext. Two more edges of the same guarantee")
        found = guard.findings(root)
        self.assertTrue(any("B4:" in f and "convert stored rows" in f for f in found), found)

    def test_the_honest_sentence_about_the_same_words_stays_legal(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"Two more edges of the same guarantee",
                  "The rollout flag never converts stored rows: it selects the shape of the next one, because the "
                  "constraint set forbids relabelling a bound row. Two more edges of the same guarantee")
        self.assertEqual([], guard.findings(root))

    # ---- B7: the live read-back has to be a read-back ----------------------------------------------------

    def test_an_undated_live_read_is_not_a_measurement(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*Live read-back \(2026-11-17,", "**Live read-back (")
        self.assertTrue(any("B7:" in f and "carries no date" in f for f in guard.findings(root)))

    def test_a_read_back_and_an_admission_of_none_cannot_coexist(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"Three catalog reads, no DDL and no",
                  "No live database read was made for this box and none was run for this box. Three catalog reads, no DDL and no")
        found = guard.findings(root)
        self.assertTrue(any("B7:" in f and "one of the two" in f for f in found), found)

    def test_a_read_back_must_quote_numbers_and_the_project(self) -> None:
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        start = text.index(guard.LIVE_MARKER)
        stop = text.find("\n\n", start)
        _write(root, guard.DOC, text[:start] + "**Live read-back (2026-11-17).** We also checked the database."
               + text[stop:])
        found = guard.findings(root)
        self.assertTrue(any("B7:" in f and "does not name the project" in f for f in found), found)
        self.assertTrue(any("B7:" in f and "quotes no numbers" in f for f in found), found)

    # ---- B5: the roadmap, and B6: the admission ----------------------------------------------------------------

    def test_an_unchecked_box_while_the_page_exists_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-002 [IMPL]**", "- [ ] **P04-002 [IMPL]**")
        self.assertTrue(any("still has P04-002 unchecked" in f for f in guard.findings(root)))

    def test_a_closing_note_must_name_the_gate(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "`tools/verify-mls-group-identity-mapping.py`", "`a gate`")
        self.assertTrue(any("closing note must name both" in f for f in guard.findings(root)))

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`unit-test`: the tools suite ran on 2026-11-17 \(`Ran \d+ tests`, OK\)",
                  "`unit-test`: the tools suite ran and the gates are green")
        self.assertTrue(any("unit-test" in f and "reads as a run" in f for f in guard.findings(root)))

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`probe`: not run;", "probe is not mentioned by label here;")
        self.assertTrue(any("carries no verdict for `probe`" in f for f in guard.findings(root)))


if __name__ == "__main__":
    unittest.main()
