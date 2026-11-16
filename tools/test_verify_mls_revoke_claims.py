"""Mutation cases for the device-revoke guard (P03-098).

Every case here breaks the guard by editing the *subject* it reads — a copied tree, one real file at a time —
so a rule that only passes because its input was never installed cannot hide here. The two cases that matter
most are r3_negated_claim_passes (a word ban that a deleted disclosure would "pass" is not a rule) and
r4_server_side_change_moves_the_rule (proof that R4 reads the migration rather than a constant).
"""

from __future__ import annotations

import importlib.util
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-mls-revoke-claims.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_revoke_claims", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)

ROOT = Path(__file__).resolve().parents[1]

# The chain in order, because `latest_rpc_body` takes the *last* definition it can find: leaving P02-039's file
# out would have this whole suite interrogating the body the deployed database no longer runs, and every
# `MIGRATIONS[-1]` case below silently mutating a superseded file.
MIGRATIONS = (
    "supabase/migrations/20270118123900_mls_device_registration.sql",
    "supabase/migrations/20270118130400_mls_refusal_errcodes.sql",
    "supabase/migrations/20270118131400_mls_revocation_audit.sql",
)


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for rel in (*verifier.ALL_FILES, *MIGRATIONS):
            dest = self.root / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dest)

    def mutate(self, rel: str, old: str, new: str, count: int = 1) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertEqual(count, text.count(old), f"mutation target appeared {text.count(old)}x in {rel}")
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def errors(self) -> list[str]:
        return verifier.check(self.root)[0]

    def rules_that_fired(self, prefix: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(prefix)]

    # ---- the tree as shipped -------------------------------------------------------------

    def test_shipped_tree_passes(self):
        self.assertEqual([], self.errors())

    def test_the_guard_sees_its_subject(self):
        # A verdict with no parse is unfalsifiable: these are the numbers the rules were derived from.
        _, detail = verifier.check(self.root)
        self.assertEqual(["active", "pending_approval"], detail["server lifecycle (from the migration)"])
        self.assertEqual(["Active", "AwaitingApproval"], detail["client standings (from canBeRevoked)"])
        self.assertTrue(detail["current device excluded"])
        self.assertEqual(["lifecycle", "retired_at"], detail["rpc writes"])
        self.assertEqual(14, detail["hops verified"])

    def test_the_real_repository_passes_too(self):
        result = subprocess.run(
            [sys.executable, str(MODULE_PATH)], capture_output=True, text=True, cwd=ROOT, check=False
        )
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    # ---- R1 wiring ------------------------------------------------------------------------

    def test_r1_drops_the_supabase_override(self):
        # Deleting the whole implementation, not renaming it: a rename would keep the `revoke_mls_device`
        # call site alive and the second hop would legitimately still pass. The first draft of this case
        # asserted otherwise and the guard was right.
        path = self.root / verifier.SRC
        text = path.read_text(encoding="utf-8")
        start = text.index("    override suspend fun revokeDeviceAttempt(")
        end = text.index("    private suspend fun rpcText(", start)
        path.write_text(text[:start] + text[end:], encoding="utf-8")
        fired = self.rules_that_fired("R1")
        self.assertTrue(any("Supabase source implements it" in e for e in fired), fired)
        self.assertTrue(any("the call names the deployed RPC" in e for e in fired), fired)

    def test_r1_unmapped_refusal_code(self):
        # A new `Revoke...` entry in the rejection enum that the center never maps becomes Unavailable, i.e.
        # "the server did not answer" — the one sentence that must not be said about a definite refusal.
        self.mutate(
            verifier.REJ,
            '    RevokeDeviceNotFound("revoke_mls_device", "EE022"',
            '    RevokeBusy("revoke_mls_device", "EE030"',
        )
        fired = self.rules_that_fired("R1")
        self.assertTrue(any("does not map these revoke refusals: RevokeBusy" in e for e in fired), fired)

    # ---- R2 resources ---------------------------------------------------------------------

    def test_r2_missing_string_definition(self):
        # Deleting the definition while the Kotlin keeps referencing it is exactly the mistake a Gradle-less
        # review cannot catch, so the guard reads the XML itself.
        path = self.root / verifier.STR
        text = path.read_text(encoding="utf-8")
        path.write_text(
            text.replace('    <string name="profile_devices_security_revoke_title">Revoke device %1$s?</string>\n', ""),
            encoding="utf-8",
        )
        fired = self.rules_that_fired("R2")
        self.assertTrue(any("revoke_title is referenced in Kotlin but not defined" in e for e in fired), fired)
        self.assertTrue(any("is missing from" in e for e in fired), fired)

    def test_r2_orphaned_disclosure(self):
        # The copy survives while the button that showed it is gone: that is how a disclosure becomes fiction.
        self.mutate(
            verifier.SCR,
            "            body = stringResource(Res.string.profile_devices_security_revoke_body),",
            "            body = stringResource(Res.string.profile_devices_security_confirm_one_body),",
        )
        fired = self.rules_that_fired("R2")
        self.assertTrue(any("revoke_body is defined but never referenced" in e for e in fired), fired)

    # ---- R3 wording -----------------------------------------------------------------------

    def test_r3_eviction_claim_fails(self):
        path = self.root / verifier.STR
        text = path.read_text(encoding="utf-8")
        start = text.index('name="profile_devices_security_revoke_body">') + len('name="profile_devices_security_revoke_body">')
        end = text.index("</string>", start)
        path.write_text(
            text[:start]
            + "The device has been removed from all encrypted groups and can no longer read those messages."
            + text[end:],
            encoding="utf-8",
        )
        fired = self.rules_that_fired("R3")
        self.assertTrue(any("claims more than the write does" in e and "removed from" in e for e in fired), fired)
        self.assertTrue(any("no longer states that the device is NOT removed" in e for e in fired), fired)

    def test_r3_negated_claim_passes(self):
        # Same banned phrase, same sentence, honest negation: this is what the shipped body does, and a rule
        # that failed it would be a word ban that rewards deleting the disclosure.
        path = self.root / verifier.STR
        text = path.read_text(encoding="utf-8")
        start = text.index('name="profile_devices_security_revoke_body">') + len('name="profile_devices_security_revoke_body">')
        end = text.index("</string>", start)
        replacement = (
            "The revocation is recorded in the key history. The device is not removed from encrypted "
            "conversations, and it keeps the messages it already received."
        )
        path.write_text(text[:start] + replacement + text[end:], encoding="utf-8")
        self.assertEqual([], self.rules_that_fired("R3"))

    def test_r3_cannot_be_silenced_by_deleting_the_body(self):
        # Losing the body entirely must also fail — via R2 (orphan/undefined) or R3's disclosure check, not
        # by slipping between them.
        self.mutate(
            verifier.SCR,
            "            body = stringResource(Res.string.profile_devices_security_revoke_body),",
            "            body = stringResource(Res.string.profile_devices_security_hint),",
        )
        self.assertTrue(
            any(e.startswith(("R2", "R3")) for e in self.errors()),
            self.errors(),
        )

    # ---- R4 eligibility -------------------------------------------------------------------

    def test_r4_client_narrows_below_the_server(self):
        self.mutate(
            verifier.CTR,
            """canBeRevoked = !listRow.isCurrentDevice &&
                    (listRow.standing == DeviceStanding.Active || listRow.standing == DeviceStanding.AwaitingApproval),""",
            "canBeRevoked = !listRow.isCurrentDevice &&\n                    listRow.standing == DeviceStanding.Active,",
        )
        fired = self.rules_that_fired("R4")
        self.assertTrue(any("the client offers revoke for ['active']" in e for e in fired), fired)

    def test_r4_server_side_change_moves_the_rule(self):
        # The rule reads the WHERE clause out of the migration. Widen the server and the same client predicate
        # is now too narrow — a revoke the user is entitled to becomes unreachable.
        self.mutate(
            MIGRATIONS[-1],
            "       and lifecycle in ('pending_approval', 'active');",
            "       and lifecycle in ('pending_approval', 'active', 'replaced');",
        )
        fired = self.rules_that_fired("R4")
        self.assertTrue(any("but the server accepts ['active', 'pending_approval', 'replaced']" in e for e in fired), fired)

    def test_prose_in_the_body_moves_no_verdict(self):
        # P02-039 filled the function with reasoning, so a sentence became a possible input to three regexes:
        # R4's lifecycle union, R5's group-write list (which includes the bare word `welcome`) and the SET-column
        # read behind `rpc writes`. This comment quotes all of them and must change nothing.
        _, before = verifier.check(self.root)
        self.mutate(
            MIGRATIONS[-1],
            "    if v_user is null then",
            "    -- lifecycle in ('replaced'); insert into public.mls_group_commits; welcome; retired_at = now()\n"
            "    if v_user is null then",
        )
        errors, after = verifier.check(self.root)
        self.assertEqual([], errors, errors)
        for key in ("server lifecycle (from the migration)", "rpc writes"):
            self.assertEqual(before[key], after[key], f"{key} was read out of a comment, not out of code")

    def test_r4_current_device_exclusion_cannot_be_dropped(self):
        self.mutate(
            verifier.CTR,
            "canBeRevoked = !listRow.isCurrentDevice &&",
            "canBeRevoked = true &&",
        )
        fired = self.rules_that_fired("R4")
        self.assertTrue(any("dropped the !isCurrentDevice exclusion" in e for e in fired), fired)

    def test_r4_unknown_standing_is_a_failure_not_a_default(self):
        self.mutate(
            verifier.CTR,
            "listRow.standing == DeviceStanding.AwaitingApproval",
            "listRow.standing == DeviceStanding.NeedsAttention",
        )
        fired = self.rules_that_fired("R4")
        self.assertTrue(any("unknown DeviceStanding.NeedsAttention" in e for e in fired), fired)

    # ---- R5 scope -------------------------------------------------------------------------

    def test_r5_rpc_gaining_group_writes_reopens_the_copy(self):
        self.mutate(
            MIGRATIONS[-1],
            "    insert into public.mls_device_revocation_audit (",
            "    insert into public.mls_group_commits (group_id) select group_id from public.mls_devices where device_id = p_device_id;\n\n    insert into public.mls_device_revocation_audit (",
        )
        fired = self.rules_that_fired("R5")
        self.assertTrue(any("now writes group state" in e for e in fired), fired)


if __name__ == "__main__":
    unittest.main()
