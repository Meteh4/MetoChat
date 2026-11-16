"""Mutation cases for the sign-out separation guard (P02-029).

The box's acceptance is a prohibition, so a suite that only proves the guard is green on the shipped tree would
prove nothing: a rule that can never fire is also a rule that passes. Every case below edits a copy of the real
tree and re-runs the guard, which settles two things at once -- each rule fires on the code or copy shape it
describes, and the shipped tree is not passing because the needles are too narrow to see it.

Two cases exist to protect against the opposite mistake, the over-broad needle this session has already paid
for once: `test_a_comment_naming_the_forbidden_scope_is_not_a_use_of_it` (a file may document a danger without
taking it) and `test_the_sticker_disclosure_is_not_read_as_an_erasure_claim` (the shipped copy says unsynced
sticker edits "are lost when you log out", which is honest and must not be silenced).
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-signout-separation.py")
SPEC = importlib.util.spec_from_file_location("verify_signout_separation", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]

REPO = Path(guard.REPOSITORY)
SESSION = Path(guard.SESSION_REPOSITORY)
DEVICES = Path(guard.DEVICE_SESSIONS)
CENTER = Path(guard.SECURITY_CENTER)
STRINGS = Path("feature/profile/impl/src/commonMain/composeResources/values/strings.xml")

#: Copied whole so the guard's directory walk sees the same shape it sees in the real tree.
TREES = (
    Path("core/data/src/commonMain"),
    Path("core/domain/src/commonMain"),
    STRINGS.parents[2],  # feature/profile/impl/src
)


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for tree in TREES:
            src = ROOT / tree
            dst = self.root / tree
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copytree(src, dst, dirs_exist_ok=True)

    def edit(self, relative: Path, old: str, new: str, count: int = 1) -> None:
        path = self.root / relative
        text = path.read_text(encoding="utf-8")
        assert text.count(old) >= 1, f"fixture lost its anchor: {old[:60]!r}"
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def errors(self) -> list[str]:
        errors, _ = guard.check(self.root)
        return errors

    def write(self, relative: Path, text: str) -> None:
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


class TestShippedTree(Fixture):
    def test_the_tree_as_it_stands_passes(self) -> None:
        errors, notes = guard.check(ROOT)
        self.assertEqual([], errors, "\n".join(errors))
        joined = "\n".join(notes)
        self.assertIn("S1 scopes named on the auth path: 1 (LOCAL)", joined)
        self.assertIn("S3 sign-out strings scanned: 12", joined)

    def test_no_shipped_sign_out_copy_trips_the_prohibition(self) -> None:
        """The needle-breadth check: 12 keys are scanned and none of them is an erasure claim."""
        entries = guard.string_entries(ROOT)
        sign_out = [(k, v) for _, k, v in entries if guard.SIGN_OUT_KEY.search(k)]
        self.assertEqual(12, len(sign_out))
        for key, value in sign_out:
            self.assertIsNone(
                guard.ERASURE_CLAIM.search(value), f"{key} would fire the guard as shipped: {value!r}"
            )

    def test_the_sticker_disclosure_is_not_read_as_an_erasure_claim(self) -> None:
        """'stays on this device only and is lost when you log out' is honest copy, not a destruction claim."""
        value = "It stays on this device only and is lost when you log out."
        self.assertIsNone(guard.ERASURE_CLAIM.search(value))
        self.assertIn("this device", value)

    def test_the_unreachable_failure_copy_is_recorded_as_a_note(self) -> None:
        """P02-031's finding has to stay visible; the guard notes it instead of silently 'fixing' it."""
        _, notes = guard.check(ROOT)
        self.assertTrue(
            any("profile_error_sign_out" in note for note in notes),
            f"the note about unreachable logout copy disappeared: {notes}",
        )


class TestScopeDiscipline(Fixture):
    def test_a_wider_scope_fires_s1(self) -> None:
        self.edit(REPO, "auth.signOut(SignOutScope.LOCAL)", "auth.signOut(SignOutScope.GLOBAL)")
        self.assertTrue(any("wider scope than LOCAL: GLOBAL" in e for e in self.errors()), self.errors())

    def test_a_bare_call_that_inherits_the_default_fires_s1(self) -> None:
        self.edit(REPO, "auth.signOut(SignOutScope.LOCAL)", "auth.signOut()")
        self.assertTrue(any("inherits its scope" in e for e in self.errors()), self.errors())

    def test_dropping_the_local_clear_fires_s1(self) -> None:
        """The offline guarantee: local data ends even when the remote call fails."""
        self.edit(REPO, "auth.clearSession()", "log.w { \"skipped\" }")
        self.assertTrue(any("clears the local session" in e for e in self.errors()), self.errors())

    def test_a_second_call_site_with_a_wider_scope_fires_s1(self) -> None:
        path = self.root / REPO
        text = path.read_text(encoding="utf-8")
        added = text.replace(
            "    private suspend fun signOutLocally",
            "    private suspend fun signOutEverywhere() {\n"
            "        auth.signOut(SignOutScope.GLOBAL)\n"
            "    }\n\n    private suspend fun signOutLocally",
            1,
        )
        self.assertNotEqual(text, added)
        path.write_text(added, encoding="utf-8")
        self.assertTrue(any("wider scope than LOCAL" in e for e in self.errors()), self.errors())

    def test_a_comment_naming_the_forbidden_scope_is_not_a_use_of_it(self) -> None:
        path = self.root / REPO
        text = path.read_text(encoding="utf-8")
        path.write_text(
            text.replace("    private suspend fun signOutLocally", "    // never GLOBAL: a normal logout ends one session\n"
                         "    private suspend fun signOutLocally", 1),
            encoding="utf-8",
        )
        self.assertEqual([], self.errors())


class TestThreeOwners(Fixture):
    def test_giving_logout_a_flag_fires_s2(self) -> None:
        self.edit(SESSION, "suspend fun signOut(): EmptyResult<AuthError>", "suspend fun signOut(endEverySession: Boolean): EmptyResult<AuthError>")
        self.assertTrue(any("gained a parameter" in e for e in self.errors()), self.errors())

    def test_absorbing_other_sessions_into_logout_fires_s2(self) -> None:
        self.edit(SESSION, "public suspend fun signOut(): EmptyResult<AuthError>",
                  "public suspend fun revokeOthers(): EmptyResult<AuthError>\n\n    public suspend fun signOut(): EmptyResult<AuthError>")
        self.assertTrue(any("current-session logout absorbed another operation" in e for e in self.errors()), self.errors())

    def test_losing_the_bulk_member_fires_s2(self) -> None:
        self.edit(DEVICES, "public suspend fun revokeOthers()", "public suspend fun revokeOthersOnServer()")
        self.assertTrue(any("other-session end and logout are one act again" in e for e in self.errors()), self.errors())

    def test_losing_the_cryptographic_revocation_member_fires_s2(self) -> None:
        text = (self.root / CENTER).read_text(encoding="utf-8")
        self.assertTrue(re.search(r"suspend fun revoke\w*\(", text), "the center's revocation member moved")
        self.edit(CENTER, "public suspend fun revoke(deviceId: String", "public suspend fun retireDevice(deviceId: String")
        self.assertTrue(any("MLS device revocation needs an owner" in e for e in self.errors()), self.errors())


    def test_a_revocation_that_stops_answering_nothing_fires_s2(self) -> None:
        """DeviceRevokeOutcome is the shape P02-031 wants for logout; flattening it is the regression."""
        self.edit(CENTER, "public suspend fun revoke(deviceId: String, keyVersion: Int): DeviceRevokeOutcome",
                  "public suspend fun revoke(deviceId: String, keyVersion: Int): EmptyResult<DeviceSessionError>")
        self.assertTrue(any("answers EmptyResult" in e for e in self.errors()), self.errors())


class TestCopyClaims(Fixture):
    def test_a_body_promising_erasure_fires_s3(self) -> None:
        self.edit(STRINGS, "<string name=\"profile_sign_out_body\">You will need to sign in again to see your chats on this device.</string>",
                  "<string name=\"profile_sign_out_body\">Your chat history is deleted from every device.</string>")
        self.assertTrue(any("S3: strings.xml profile_sign_out_body" in e for e in self.errors()), self.errors())

    def test_losing_the_this_device_scope_fires_s3(self) -> None:
        self.edit(STRINGS, "to see your chats on this device.", "to see your chats again.")
        self.assertTrue(any("reads as a global logout" in e for e in self.errors()), self.errors())

    def test_a_new_locale_is_covered_the_day_it_appears(self) -> None:
        self.write(
            STRINGS.parent.parent / "values-tr" / "strings.xml",
            "<?xml version=\"1.0\"?><resources>\n"
            "    <string name=\"profile_sign_out_body\">Tüm cihazlarınızdan çıkış yapıldı ve geçmişiniz silindi.</string>\n"
            "</resources>\n",
        )
        errors = self.errors()
        self.assertTrue(any("erasure claim (tr)" in e for e in errors), errors)

    def test_renaming_the_keys_out_of_the_pattern_is_caught(self) -> None:
        """S3 refuses to pass vacuously: if no shipped key matches the pattern any more, that is a failure.

        Renaming while keeping the substring would not test it -- `moved_profile_sign_out_body` is still a
        sign-out key by any reasonable reading -- so the mutation drops the phrase from every name.
        """
        text = (self.root / STRINGS).read_text(encoding="utf-8")
        renamed = re.sub(
            r"name=\"([^\"]*sign_out[^\"]*)\"",
            lambda match: 'name="' + match.group(1).replace("sign_out", "exit_session") + '"',
            text,
        )
        self.assertNotEqual(text, renamed, "the mutation found no key to rename")
        self.assertFalse(
            re.search(r"name=\"[^\"]*sign_out", renamed),
            "the mutation left a key inside the pattern (a comment may still name it; only attributes count)",
        )
        (self.root / STRINGS).write_text(renamed, encoding="utf-8")
        self.assertTrue(any("stopped matching the tree" in e for e in self.errors()), self.errors())


class TestS4OfflineLogoutClaims(Fixture):
    """P02-031: an offline logout may not report that the server session was definitely revoked.

    The box's acceptance is a prohibition on a claim, and the tree already satisfies it — so these cases are what
    keeps it satisfied: the auth-path copy, the interface contract that tells a caller why the result type is not
    a promise, and the pairing that forces a re-review if anyone un-flattens signOut().
    """

    def test_the_shipped_error_copy_is_honest_about_both_halves(self) -> None:
        entries = guard.string_entries(self.root)
        value = next(v for _, k, v in entries if k == "profile_error_sign_out").strip()
        self.assertIn("This device was signed out", value)
        self.assertIn("may still be active", value, "the remote half must stay uncertain: " + value)

    def test_a_string_claiming_a_global_logout_is_refused(self) -> None:
        self.edit(
            STRINGS,
            "<string name=\"profile_sign_out_body\">You will need to sign in again to see your chats on this "
            "device.</string>",
            "<string name=\"profile_sign_out_body\">You will need to sign in again to see your chats on this "
            "device. You are now signed out on all devices.</string>",
        )
        self.assertTrue(any("S4:" in e and "global logout" in e for e in self.errors()), self.errors())

    def test_the_devices_path_is_exempt_because_it_performs_the_operation(self) -> None:
        """The negative case that keeps the rule honest: ending another session is that screen's own job."""
        self.edit(
            STRINGS,
            "<string name=\"profile_devices_sign_out_others\">Sign out all other devices</string>",
            "<string name=\"profile_devices_sign_out_others\">All other devices were signed out everywhere</string>",
        )
        self.assertEqual([], self.errors())

    def test_copy_that_says_the_logout_itself_failed_is_refused(self) -> None:
        """'Couldn't log out' would be false: the local clear happens whatever the server answers."""
        self.edit(
            STRINGS,
            "<string name=\"profile_error_sign_out\">This device was signed out. Other sessions may still be "
            "active.</string>",
            "<string name=\"profile_error_sign_out\">Couldn't log out. Please try again.</string>",
        )
        self.assertTrue(any("local clear is unconditional" in e for e in self.errors()), self.errors())

    def test_the_contract_must_state_the_certain_half(self) -> None:
        self.edit(SESSION, "The local clear is unconditional: an", "The local clear is scoped: an")
        self.assertTrue(any("contract no longer states the certain half" in e for e in self.errors()), self.errors())

    def test_the_contract_must_keep_the_forbidden_claim_named(self) -> None:
        self.edit(
            SESSION,
            "must not report that the server session was revoked",
            "should stay quiet about the server session",
        )
        self.assertTrue(any("contract no longer states the forbidden claim" in e for e in self.errors()), self.errors())

    def test_a_signout_without_a_contract_comment_is_refused(self) -> None:
        text = (self.root / SESSION).read_text(encoding="utf-8")
        start = text.index("    /**\n     * Ends the current session on this device.")
        end = text.index("     */\n", start) + len("     */\n")
        (self.root / SESSION).write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(any("lost its contract comment" in e for e in self.errors()), self.errors())

    def test_unflattening_the_repository_forces_a_re_read(self) -> None:
        """The guard's note is derived from code, so a change of shape cannot leave it asserting the old truth."""
        self.edit(
            REPO,
            "    override suspend fun signOut(): EmptyResult<AuthError> {\n"
            "        signOutLocally()\n"
            "        recoveryInProgress.value = false\n"
            "        return AppResult.Success(Unit)\n"
            "    }",
            "    override suspend fun signOut(): EmptyResult<AuthError> = runAuth(\"signOut\") {\n"
            "        signOutLocally()\n"
            "    }",
        )
        errors = self.errors()
        self.assertEqual(1, len(errors), f"expected exactly the pairing error, got: {errors}")
        self.assertIn("no longer flattens", errors[0])


if __name__ == "__main__":
    unittest.main()
