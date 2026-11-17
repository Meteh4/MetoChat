"""Mutation cases for the group-creation config / identity-binding gate (roadmap P04-003).

Two acceptance clauses and one box title, all of them properties of source: the config comes from the approved policy,
group state does not reach the store before the DS agrees, and the creator's leaf carries the registered device's
identity. Each case breaks the *fact* — in a copy of the tree — and expects the finding that names it, so the gate
fails when the tree moves in either direction and not merely when the page is edited.

Two cases exist because of how this gate was written rather than how the code is: a quoted sentence that spans two
`//!` lines is one sentence, not two, and identifier-shaped needles must allow digits. A matcher that strips comments
outright — which is the obvious implementation — would have made the source-quote rule unfalsifiable, because the
sentences it looks for are all inside comments.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-group-creation-config.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_group_creation_config", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
NATIVE_RELS = sorted(f"{guard.SRC}/{p.name}" for p in (ROOT / guard.SRC).glob("*.rs")
                     if not p.name.startswith("uniffi-bindgen"))
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="mls-create-"))
    for rel in [guard.DOC, guard.ROADMAP] + NATIVE_RELS:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / "supabase/migrations").mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / "supabase/migrations").glob("*.sql")):
        shutil.copy2(extra, root / "supabase/migrations" / extra.name)
    STAGED.append(root)
    return root


def _path(root: Path, rel: str) -> Path:
    return root / rel


def _write(root: Path, rel: str, text: str) -> Path:
    _path(root, rel).write_text(text, encoding="utf-8")
    return root


def edit(root: Path, rel: str, old: str, new: str) -> Path:
    text = _path(root, rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    return _write(root, rel, text.replace(old, new, 1))


def edit_all(root: Path, rel: str, old: str, new: str) -> Path:
    text = _path(root, rel).read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    return _write(root, rel, text.replace(old, new))


def edit_span(root: Path, rel: str, pattern: str, new: str) -> Path:
    text = _path(root, rel).read_text(encoding="utf-8")
    hit = re.search(pattern, text)
    assert hit, f"pattern found nothing in {rel}: {pattern[:60]!r}"
    return _write(root, rel, text[: hit.start()] + new + text[hit.end():])


def doc_edit(root: Path, old: str, new: str) -> Path:
    return edit(root, guard.DOC, old, new)


def find_accept_file(root: Path) -> str:
    """The migration holding the definition the gate reads — the last one in filename order."""
    winner = ""
    for path in sorted((root / "supabase/migrations").glob("*.sql")):
        text = guard.strip_sql_comments(guard.read(path))
        if re.search(r"create(?:\s+or\s+replace)?\s+function\s+public\." + guard.ACCEPT_FN + r"\s*\(", text, re.I):
            winner = path.name
    assert winner, "no definition of the accept path in the staged tree"
    return f"supabase/migrations/{winner}"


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
        _path(root, guard.DOC).unlink()
        self.assertTrue(any("is missing" in f for f in guard.findings(root)))

    # ---- C2: the data line is the page's only load-bearing paragraph ------------------------------------------

    def test_a_stale_count_is_reported_with_both_numbers(self) -> None:
        root = stage()
        doc_edit(root, "explicit leaf capability declarations in native = 0",
                 "explicit leaf capability declarations in native = 3")
        found = guard.findings(root)
        self.assertTrue(any("`explicit leaf capability declarations in native` reads 3 but the tree gives 0" in f
                            for f in found), found)

    def test_a_prose_value_is_one_finding_about_the_line(self) -> None:
        root = stage()
        doc_edit(root, "ratchet-tree extension flags in the policy = 2",
                 "ratchet-tree extension flags in the policy = two, in create and join")
        found = [f for f in guard.findings(root) if "not an integer after" in f]
        self.assertEqual(1, len(found), found)
        self.assertIn("ratchet-tree extension flags in the policy", found[0])

    def test_a_key_the_gate_cannot_derive_is_refused(self) -> None:
        root = stage()
        doc_edit(root, "DS predicates binding a commit sender to an active registered device = 1",
                 "DS predicates binding a commit sender to an active registered device = 1; "
                 "commit throughput per second = 40")
        self.assertTrue(any("not a figure this gate can re-derive" in f for f in guard.findings(root)))

    # ---- C3: the single door -----------------------------------------------------------------------------------

    def test_a_second_production_creation_site_is_two_findings(self) -> None:
        root = stage()
        rel = f"{guard.SRC}/receive.rs"
        edit(root, rel, "pub(crate) fn", "pub(crate) fn spare_group(\n    provider: &NativeOpenMlsProvider,\n"
                                         "    signing_key: &SignatureKeyPair,\n"
                                         "    group_id: GroupId,\n"
                                         "    credential: CredentialWithKey,\n"
                                         ") -> MlsGroup {\n"
                                         "    MlsGroup::new(provider, signing_key, &Default::default(), credential)\n"
                                         "        .expect(\"spare\")\n}\n\npub(crate) fn")
        found = guard.findings(root)
        self.assertTrue(any("production group-creation call sites" in f for f in found), found)
        self.assertTrue(any("reads 1 but the tree gives 2" in f for f in found), found)

    def test_a_default_config_at_the_creation_site_is_the_fallback_this_gate_exists_for(self) -> None:
        root = stage()
        edit_span(root, f"{guard.SRC}/lifecycle.rs",
                  r"&crate::operational_policy::MlsOperationalConfig::approved\(\)\n\s*\.create_group_config\(\)",
                  "&openmls::prelude::MlsGroupCreateConfig::default()")
        found = guard.findings(root)
        self.assertTrue(any("no longer takes its config from" in f for f in found), found)

    def test_a_config_built_outside_the_policy_file_is_counted(self) -> None:
        root = stage()
        rel = f"{guard.SRC}/lifecycle.rs"
        edit(root, rel, "fn validate_group_input(",
             "fn spare_config() -> MlsGroupCreateConfig {\n"
             "    MlsGroupCreateConfig::builder().build()\n}\n\nfn validate_group_input(")
        found = guard.findings(root)
        self.assertTrue(any("MLS group config(s) are built outside" in f for f in found), found)

    def test_a_group_created_without_an_explicit_id_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, f"{guard.SRC}/lifecycle.rs", r"MlsGroup::new_with_group_id\(", "MlsGroup::new(")
        self.assertTrue(any("no longer creates the group with `MlsGroup::new_with_group_id`" in f
                            for f in guard.findings(root)))

    # ---- C4: quotes live in comments, so the matcher has to read them ---------------------------------------

    def test_a_deleted_comment_is_a_changed_contract(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/storage.rs",
            "//! database, file, memory, or plaintext fallback.", "//! database or file layer.")
        found = guard.findings(root)
        self.assertTrue(any("no longer contains the sentence this page quotes" in f for f in found), found)

    def test_a_quote_that_wraps_across_two_source_lines_is_still_one_quote(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/storage.rs",
             "//! database, file, memory, or plaintext fallback.",
             "//! database,\n//! file, memory, or plaintext fallback.")
        self.assertEqual([], guard.findings(root))

    def test_the_staging_comment_may_not_be_softened(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs",
             "// epoch-0 bootstrap, but never flush a group that contains an unaccepted Add commit.",
             "// epoch-0 bootstrap; an unaccepted Add commit is flushed lazily.")
        found = guard.findings(root)
        self.assertTrue(any("no longer contains the sentence" in f for f in found), found)

    # ---- C5: the identity binding and the receipt guard --------------------------------------------------------

    def test_a_credential_built_from_caller_bytes_is_a_finding(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs", "credential: BasicCredential::new(identity.binding.clone()).into(),",
             "credential: BasicCredential::new(caller_supplied_binding.clone()).into(),")
        self.assertTrue(any("no longer built from `identity.binding`" in f for f in guard.findings(root)))

    def test_a_missing_signing_key_reference_check_is_a_finding(self) -> None:
        root = stage()
        # Both occurrences must go: provisioning reads the key by the same reference, and a lone surviving check
        # would leave C5 silent while the create path stopped refusing a foreign key.
        edit_all(root, f"{guard.SRC}/lifecycle.rs", ".ok_or(MlsNativeOutgoingError::SigningKeyMissing)?",
                 ".unwrap_or_else(SignatureKeyPair::zeroed)")
        self.assertTrue(any("`SigningKeyMissing` is gone" in f for f in guard.findings(root)))

    def test_merging_on_the_epoch_alone_is_a_finding(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs",
             "if accepted_epoch != pending.epoch || accepted_commit_hash != pending.commit_hash.as_slice()",
             "if accepted_epoch != pending.epoch")
        self.assertTrue(any("no longer requires the exact epoch" in f for f in guard.findings(root)))

    def test_an_accept_path_that_drops_the_liveness_check_is_a_finding(self) -> None:
        root = stage()
        rel = find_accept_file(root)
        edit(root, rel, """          and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active'""", """    ) then
        raise exception 'device_not_active'""")
        found = guard.findings(root)
        self.assertTrue(any("no longer binds the sender to an `active` registered device" in f for f in found),
                        found)
        # The count of `device_not_active` raises is unchanged, so C2 must stay silent: the two rules see different
        # things, and a page whose number still matches is not stale even when its predicate is.
        self.assertFalse(any("registered device` reads" in f for f in found), found)

    def test_a_device_check_renamed_away_is_counted_too(self) -> None:
        root = stage()
        rel = find_accept_file(root)
        edit(root, rel, "raise exception 'device_not_active'", "raise exception 'sender_unbound'")
        found = guard.findings(root)
        self.assertTrue(any("`DS predicates binding a commit sender to an active registered device` reads 1 but the "
                            "tree gives 0" in f for f in found), found)

    # ---- C6: overreach, and the direction the box is most likely to overstate ---------------------------------

    def test_a_sentence_handing_the_server_the_credential_check_is_a_finding(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, "## 6. What would make this page wrong",
                  "The DS verifies each commit signer's leaf credential against the registered signing key. "
                  "This is the trust anchor for the group.\n\n## 6. What would make this page wrong")
        self.assertTrue(any("C6:" in f and "verifies the creator's credential" in f for f in guard.findings(root)))

    def test_the_honest_denial_of_the_same_words_stays_legal(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, "## 6. What would make this page wrong",
                  "No claim that the DS verifies the creator's credential: it compares the device only. "
                  "A page that claimed otherwise would be overclaiming.\n\n## 6. What would make this page wrong")
        self.assertEqual([], guard.findings(root))

    def test_capabilities_arriving_in_native_must_move_the_page(self) -> None:
        root = stage()
        edit(root, f"{guard.SRC}/lifecycle.rs", "fn validate_group_input(",
             "fn spare_capabilities() -> LeafNodeCapabilities {\n"
             "    LeafNodeCapabilities::empty()\n}\n\nfn validate_group_input(")
        found = guard.findings(root)
        self.assertTrue(any("`explicit leaf capability declarations in native` reads 0 but the tree gives 2" in f
                            for f in found), found)
        self.assertTrue(any("C6:" in f and "still says the word is" in f for f in found), found)

    def test_the_admission_may_not_be_dropped_while_the_count_is_zero(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"is not implemented as a capability list, and this page will not pretend it is\.",
                  "is realised as a conjunction of refusals.")
        self.assertTrue(any("C6:" in f and "no longer records that native declares no capability list" in f
                            for f in guard.findings(root)))

    # ---- C7: the roadmap, the read-back, and the admission -----------------------------------------------------

    def test_an_unchecked_box_while_the_page_exists_is_a_finding(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "- [x] **P04-003 [IMPL]**", "- [ ] **P04-003 [IMPL]**")
        self.assertTrue(any("still has P04-003 unchecked" in f for f in guard.findings(root)))

    def test_a_closing_note_must_name_the_gate(self) -> None:
        root = stage()
        edit(root, guard.ROADMAP, "`tools/verify-mls-group-creation-config.py`", "`a gate`")
        self.assertTrue(any("closing note must name both" in f for f in guard.findings(root)))

    def test_an_undated_live_read_is_not_a_measurement(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*Live read-back \(2026-11-17,", "**Live read-back (")
        self.assertTrue(any("C7:" in f and "carries no date" in f for f in guard.findings(root)))

    def test_a_read_back_and_an_admission_of_none_cannot_coexist(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"\*\*Live read-back \(2026-11-17,",
                  "**Live read-back (2026-11-17, `select`-only, project `wflcfgmqwymgqnuuxwqc`).** No live catalog "
                  "read was made and none was run for this box.")
        self.assertTrue(any("C7:" in f and "one of the two" in f for f in guard.findings(root)))

    def test_an_undated_run_is_not_a_verdict(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`unit-test`: the tools suite ran on 2026-11-17 \(`Ran 793 tests`,\nOK\)",
                  "`unit-test`: the tools suite ran and the gates are green")
        self.assertTrue(any("unit-test" in f and "reads as a run" in f for f in guard.findings(root)))

    def test_a_missing_layer_verdict_is_named(self) -> None:
        root = stage()
        edit_span(root, guard.DOC, r"`gradle`: none for this box — the create path is Rust and SQL, and no Kotlin "
                                   r"file changed\.", "`gradle` and `device` are discussed together elsewhere.")
        found = guard.findings(root)
        self.assertTrue(any("carries no verdict for `gradle`" in f for f in found), found)


if __name__ == "__main__":
    unittest.main()
