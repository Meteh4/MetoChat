"""Mutation cases for the P04-012 gate.

The gate reads an authority chain out of a `SECURITY DEFINER` function body. A rule that only greps the migration
*file* passes when a check moves into a different function of the same file — measured, not hypothetical: three of
six needles already live in `acknowledge_mls_group_commit`/`get_mls_group_commit_events` rather than in the commit
RPC, so whole-file matching would have called `commit_mls_message` a guarded path.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-admin-sql-authority.py")
SPEC = importlib.util.spec_from_file_location("verify_admin_sql_authority", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
RPC_FILE = "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="admin-sql-"))
    for rel in [RPC_FILE, guard.REJECT, guard.DOC]:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        if extra.name != Path(RPC_FILE).name:
            shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def mutate(rel: str, old: str, new: str, root: Path | None = None) -> Path:
    root = root or stage()
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert old in text, f"needle gone from {rel}: {old[:60]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_body_scan_finds_the_winning_definition(self):
        body = guard.bodies(ROOT)[guard.COMMIT_RPC]
        self.assertGreater(len(body), 5000)
        self.assertIn("select coalesce(max(e.commit_seq), 0) + 1", body)
        self.assertNotRegex(body, guard.UNINSPECTED_EPOCH_HARD_GATE)
        for label, rx in guard.BODY_CHECKS:
            self.assertTrue(rx.search(body), label)

    def test_a_hard_gate_on_uninspected_event_epoch_is_a_finding(self):
        insertion = (
            "if p_epoch <> coalesce((select max(e.epoch) + 1 "
            "from public.mls_group_commit_events e), 1) then\n"
            "        raise exception 'mls_epoch_conflict';\n"
            "    end if;\n    "
        )
        root = mutate(
            RPC_FILE,
            "select coalesce(max(e.commit_seq), 0) + 1",
            insertion + "select coalesce(max(e.commit_seq), 0) + 1",
        )
        found = guard.findings(root)
        self.assertTrue(any("hard-gates on `max(e.epoch)`" in f for f in found), found)

    def test_a_weakened_hash_check_is_a_finding(self):
        # The file contains the hash comparison exactly once, inside the commit RPC; `pg_get_functiondef` prints the
        # same body normalised. Rewriting the predicate to `is not null` keeps the *file* mentioning sha256 nowhere
        # and the epoch row still insertable — precisely the softening the box's first half is about.
        root = mutate(RPC_FILE, "if encode(sha256(decoded_commit), 'hex') <> lower(p_commit_hash) then",
                      "if p_commit_hash is not null then")
        self.assertTrue(any("hash binding" in f for f in guard.findings(root)), guard.findings(root))

    def test_membership_test_removal_is_a_finding(self):
        root = mutate(RPC_FILE, "           and c.kind = 'group'\n           and c.group_e2ee_enabled\n",
                      "           and c.kind = 'group'\n")
        self.assertTrue(any("membership" in f for f in guard.findings(root)), guard.findings(root))

    def test_device_binding_relaxation_is_a_finding(self):
        root = mutate(RPC_FILE, "        where d.user_id = me\n          and d.device_id = p_sender_device_id",
                      "        where d.device_id = p_sender_device_id")
        found = guard.findings(root)
        self.assertTrue(any("own active device" in f for f in found), found)

    def test_a_later_regrant_to_public_is_a_finding(self):
        root = stage()
        (root / guard.MIG / "99990101000001_regrant.sql").write_text(
            "grant execute on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, "
            "text[]) to public;\n", encoding="utf-8")
        self.assertTrue(any("executable by `anon`" in f for f in guard.findings(root)), guard.findings(root))

    def test_acl_survives_a_later_redefinition_by_design(self):
        # The hardening file's revoke is not the only one: `create or replace function` preserves the ACL, so
        # commenting it out must not read as an opening. Recorded in the document's grant paragraph on purpose.
        root = mutate(RPC_FILE, "revoke all on function public.accept_mls_group_commit",
                      "-- revoke all on function public.accept_mls_group_commit")
        self.assertEqual([], [f for f in guard.findings(root) if "executable by `anon`" in f])

    def test_invoker_rights_are_refused_for_a_definer_rpc(self):
        # This file defines exactly one function and it is the commit RPC, so the finding must name that one and not
        # the three defined elsewhere.
        root = mutate(RPC_FILE, "security definer\nset search_path = ''", "set search_path = ''")
        found = guard.findings(root)
        self.assertTrue(any("no longer SECURITY DEFINER" in f and "accept_mls_group_commit" in f for f in found),
                        found)
        self.assertEqual([], [f for f in found if "commit_mls_message" in f])

    def test_both_search_path_spellings_are_accepted(self):
        # `pg_get_functiondef` renders `SET search_path TO ''`; the file writes `= ''`. Accepting only the rendered
        # form made the first run of this gate call four correctly pinned functions unpinned.
        root = mutate(RPC_FILE, "security definer\nset search_path = ''\nas $$",
                      "security definer\nset search_path to ''\nas $$")
        self.assertEqual([], [f for f in guard.findings(root) if "search_path" in f])

    def test_a_policy_on_a_commit_table_breaks_the_only_write_path_claim(self):
        root = stage()
        path = root / guard.MIG / "99990101000000_test_policy.sql"
        path.write_text("create policy member_insert on public.mls_group_commit_events for insert to authenticated "
                        "with check (sender_user_id = auth.uid());\n", encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("only write path" in f for f in found), found)

    def test_claiming_a_role_check_is_refused_and_denial_passes(self):
        root = stage()
        doc = root / guard.DOC
        doc.write_text(doc.read_text(encoding="utf-8") +
                       "\nAdministrators are recognised through `users.role = \'admin\'`, which the RPC reads "
                       "first.\n", encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("authority source" in f and "users.role" in f for f in found), found)
        # The same column, named to say it is absent, is the honest form and must stay green.
        other = mutate(guard.DOC, "content-agnostic about membership changes",
                       "content-agnostic about membership changes: `users.role` is never consulted")
        self.assertEqual([], guard.findings(other))

    def test_losing_the_content_agnostic_sentence_is_a_finding(self):
        root = mutate(guard.DOC, "there is **no admin concept on this path at all**", "there is a role check here")
        root = mutate(guard.DOC, "content-agnostic about membership changes", "selective about membership changes",
                      root=root)
        self.assertTrue(any("no admin concept" in f or "content-agnostic" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_rejection_table_drift_both_ways(self):
        root = stage()
        path = root / guard.REJECT
        text = path.read_text(encoding="utf-8")
        path.write_text(text.replace('"accept_mls_group_commit", "EM018"', '"accept_mls_group_commit", "EM099"', 1),
                        encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("EM099" in f for f in found), found)
        self.assertTrue(any("generated rejection table" in f for f in found), found)

    def test_fabricated_row_in_the_document_is_a_finding(self):
        root = stage()
        path = root / guard.DOC
        text = path.read_text(encoding="utf-8")
        path.write_text(text.replace("| `commit_mls_message` | `EE028` |",
                                     "| `commit_mls_message` | `EE028` |\n| `accept_mls_group_commit` | `EM999` |",
                                     1), encoding="utf-8")
        self.assertTrue(any("generated rejection table" in f for f in guard.findings(root)), guard.findings(root))

    def test_live_pin_must_stay_data(self):
        root = mutate(guard.DOC, "mls_tables = 10", "mls_tables = 11")
        self.assertTrue(any("read-back `mls_tables`" in f for f in guard.findings(root)), guard.findings(root))
        other = mutate(guard.DOC, "mode = read-only", "mode = operator")
        self.assertTrue(any("read-back `mode`" in f for f in guard.findings(other)), guard.findings(other))

    def test_missing_document_or_missing_function_is_reported(self):
        root = stage()
        (root / guard.DOC).unlink()
        self.assertTrue(guard.findings(root)[0].endswith("has no written answer to check"))
        other = stage()
        for p in sorted((other / guard.MIG).glob("*.sql")):
            if "create or replace function public.accept_mls_group_commit(" in p.read_text(
                encoding="utf-8", errors="ignore"
            ).lower():
                p.unlink()
        self.assertTrue(any("no migration defines" in f for f in guard.findings(other)), guard.findings(other))


if __name__ == "__main__":
    unittest.main()
