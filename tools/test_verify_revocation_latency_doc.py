"""Mutation cases for the revocation-latency document gate (P02-035).

The gate reads three artifacts — the document, the migration chain, and the shipped strings — so the cases are
organised by which one is broken. The point is not that a rewrite of prose can fail a check; it is that every
sentence in this document is pinned to a measurement, and a measurement that moves has to drag the sentence with
it. Four of the cases below are that drift, in both directions, and one of them (the `revoke execute` line) is a
control on the gate's own precision: the first version of this check grepped files instead of bodies and read the
helper's grant statement as a call, which is the mistake the body parser exists to prevent.

Run: python3 -m unittest tools.test_verify_revocation_latency_doc  (or the whole tools suite).
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


guard = load("verify_revocation_latency_doc", ROOT / "tools" / "verify-revocation-latency-doc.py")

DOC = Path(guard.DOC)
MIG = Path("supabase/migrations")
SESSIONS_MIG = MIG / "20261101120000_device_sessions.sql"
AUDIT_MIG = MIG / "20270118131400_mls_revocation_audit.sql"
STRINGS = Path("feature/profile/impl/src/commonMain/composeResources/values/strings.xml")


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        (self.root / MIG.parent.parent).mkdir(parents=True)
        shutil.copytree(ROOT / MIG.parent, self.root / MIG.parent)
        for rel in (DOC, STRINGS):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)

    # -- helpers -------------------------------------------------------------------------------

    def red(self) -> list[str]:
        return guard.check(self.root).red

    def edit(self, path: Path, old: str, new: str = "", all_of: bool = False) -> None:
        target = self.root / path
        text = target.read_text(encoding="utf-8")
        assert text.count(old) >= 1, f"anchor vanished from {path}: {old[:60]!r}"
        n = len(text.split(old)) - 1 if all_of else 1
        target.write_text(text.replace(old, new, n), encoding="utf-8")

    def append_string(self, name: str, value: str) -> None:
        """Add a shipped string, exactly the way a feature author would."""
        self.edit(STRINGS, "</resources>", f'    <string name="{name}">{value}</string>\n</resources>')

    # -- the baseline --------------------------------------------------------------------------

    def test_shipped_tree_is_green(self):
        self.assertEqual([], self.red(), "the repository as it stands must pass this gate")

    def test_naming_the_marker_in_prose_is_not_declaring_it(self):
        # §5 has to describe the marker to explain the convention, and the tree is green while it does: a sentence
        # containing the token is not a line declaring it. The first anchored-token draft failed exactly here.
        self.assertIn("drift marker", (self.root / DOC).read_text(encoding="utf-8"))
        self.assertEqual([], self.red())

    def test_report_reads_without_judging(self):
        out = guard.main(["--report"])
        self.assertEqual(0, out)

    def test_missing_document_is_red(self):
        (self.root / DOC).unlink()
        self.assertEqual(1, len(self.red()))
        self.assertIn("does not exist", self.red()[0])

    # -- the document's own citations ----------------------------------------------------------

    def test_undated_number_is_red(self):
        # Other dates in the file must not be enough: the marker that introduces the numbers has to carry one.
        text = (self.root / DOC).read_text(encoding="utf-8")
        dated = re.search(r"\*\*measured\*\* \d{4}-\d{2}-\d{2}", text)
        assert dated
        (self.root / DOC).write_text(text.replace(dated.group(0), "**measured**", 1), encoding="utf-8")
        self.assertTrue(any("measured value AND the date" in e for e in self.red()), self.red())

    def test_value_without_a_dated_marker_is_red(self):
        self.edit(DOC, "**measured** 2026-11-16 against", "**measured** against")
        self.assertTrue(any("measured value AND the date" in e for e in self.red()), self.red())

    def test_dropping_the_recheck_route_is_red(self):
        # Either route satisfies the rule, so the case has to remove both.
        self.edit(DOC, "config/auth", "the auth settings", all_of=True)
        self.assertEqual([], self.red(), "the dashboard route alone is enough")
        self.edit(DOC, "Dashboard → Authentication", "the auth screen", all_of=True)
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn("route to re-check", red[0])

    def test_dropping_the_not_schema_point_is_red(self):
        # The claim that migrations cannot pin these values is what stops a reader "fixing" it in SQL.
        self.edit(DOC, "not schema", "not in a table")
        self.assertTrue(any("not schema" in e for e in self.red()), self.red())

    def test_dropping_the_token_claim_is_red(self):
        self.edit(DOC, "is not revoked", "is unaffected")
        self.assertTrue(any("is not revoked" in e for e in self.red()), self.red())

    def test_dropping_the_contrast_is_red(self):
        self.edit(DOC, "revoke_other_device_sessions", "the session RPCs")
        self.assertTrue(any("revoke_other_device_sessions" in e for e in self.red()), self.red())

    # -- the chain: the gate re-measures, in both directions -----------------------------------

    def test_a_lone_word_update_does_not_silence_the_rule(self):
        # Regression on the first draft of this gate: "after that UPDATE" is in §2 and used to disable the drift
        # check because the escape hatch looked for any mention of updating.
        self.edit(AUDIT_MIG, "    v_session uuid := public.current_auth_session_id();",
                  "    v_session uuid := public.current_auth_session_id();\n    perform public.require_auth_session();")
        self.edit(DOC, "§4's copy rule", "§4's copy rule, which the maintainer will update")
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn(guard.DRIFT_MARKER, red[0])

    def test_mls_path_gaining_the_check_is_red(self):
        self.edit(AUDIT_MIG, "    v_session uuid := public.current_auth_session_id();",
                  "    v_session uuid := public.current_auth_session_id();\n    perform public.require_auth_session();")
        self.assertTrue(any("revoke_mls_device now call" in e for e in self.red()), self.red())

    def test_mls_path_check_plus_doc_update_is_green(self):
        # The escape hatch is real: the failure message asks for a document update, so an updated document must be
        # able to pass. This case exists so the rule cannot become a ban on improving the schema.
        self.edit(AUDIT_MIG, "    v_session uuid := public.current_auth_session_id();",
                  "    v_session uuid := public.current_auth_session_id();\n    perform public.require_auth_session();")
        self.assertTrue(any("revoke_mls_device now call" in e for e in self.red()), "drift alone should be red")
        # The marker is the only thing that can satisfy it, and a word like "update" elsewhere must not.
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn(guard.DRIFT_MARKER, red[0])
        doc = self.root / DOC
        # Declared on its own line, which is what the gate anchors on; the prose mention in §5 is not a declaration.
        doc.write_text(doc.read_text(encoding="utf-8") + f"\n{guard.DRIFT_MARKER}\n", encoding="utf-8")
        self.assertEqual([], self.red())

    def test_marker_without_drift_is_red(self):
        # Symmetry: the token means "the schema moved", so writing it while nothing moved is its own error.
        doc = self.root / DOC
        doc.write_text(doc.read_text(encoding="utf-8") + f"\n{guard.DRIFT_MARKER}\n", encoding="utf-8")
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn("left behind", red[0])

    def test_session_path_losing_the_check_is_red(self):
        text = (self.root / SESSIONS_MIG).read_text(encoding="utf-8")
        chunk = re.search(r"(?ms)^create or replace function public\.touch_device_session.*?\n\$\$", text)
        assert chunk, "touch_device_session body not found"
        (self.root / SESSIONS_MIG).write_text(
            text.replace(chunk.group(0), chunk.group(0).replace("public.require_auth_session()", "auth.uid()::uuid"), 1),
            encoding="utf-8")
        self.assertTrue(any("touch_device_session no longer call" in e for e in self.red()), self.red())

    def test_grant_statement_is_not_counted_as_a_call(self):
        # Precision control: `revoke execute on function public.require_auth_session() from public` sits right after
        # the definition in the same file. A file-grep version of this gate called that a call and reported the MLS
        # path as clean only by accident. Bodies only.
        n_before = guard.facts(self.root)["checked"]
        self.edit(SESSIONS_MIG, "revoke execute on function public.require_auth_session() from public, anon, authenticated;",
                  "-- retired: revoke execute on function public.require_auth_session() from public, anon, authenticated;"
                  "\nrevoke execute on function public.require_auth_session() from public, anon, authenticated;")
        self.assertEqual(n_before, guard.facts(self.root)["checked"])

    # -- the shipped copy: where the acceptance actually bites ---------------------------------

    def test_promise_word_in_revocation_copy_is_red(self):
        self.append_string("profile_devices_security_revoke_done", "All sessions were revoked instantly.")
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn("profile_devices_security_revoke_done", red[0])

    def test_turkish_promise_word_is_red(self):
        # A promise word with no result verb: "anında" is the common Turkish adverb the copy writer reaches for.
        self.append_string("profile_devices_security_revoke_done_tr", "İptal anında geçerli.")
        red = self.red()
        self.assertEqual(1, len(red), red)
        self.assertIn("profile_devices_security_revoke_done_tr", red[0])

    def test_result_claim_in_turkish_is_red(self):
        self.append_string("profile_devices_security_revoke_done_tr", "Tüm oturumlarınız kapatıldı.")
        self.assertTrue(any("profile_devices_security_revoke_done_tr" in e for e in self.red()), self.red())

    def test_naming_the_object_of_the_action_is_not_a_promise(self):
        # "Sign out all other devices" is a button, not a claim about completeness. The shipped copy already contains
        # it; this case is here so the pattern never widens into banning the noun.
        self.append_string("profile_devices_sign_out_others_again", "Sign out all other devices")
        self.assertEqual([], self.red())

    def test_promise_outside_revocation_copy_is_not_found(self):
        # An instant notification is a different feature; `anlık bildirim` is ordinary Turkish for it.
        self.edit(STRINGS, "</resources>",
                  '    <string name="profile_instant_notifications">Anlık bildirimler</string>\n</resources>')
        self.assertEqual([], self.red())

    def test_unrelated_string_change_does_not_move_the_count(self):
        before = guard.facts(self.root)["revocation_copy"]
        self.edit(STRINGS, "</resources>", '    <string name="profile_theme">Dark</string>\n</resources>')
        self.assertEqual(before, guard.facts(self.root)["revocation_copy"])


if __name__ == "__main__":
    unittest.main()
