"""Mutation cases for the three-operations guard (P02-054).

Two of these rules forbid phrasing, so the suite has to prove both directions: that a crossover fires, and that
the honest sentences — the ones saying what an action does NOT do — are not what the guard is reacting to.
`test_the_honest_limit_sentence_is_not_read_as_a_claim` is the one that matters most: a copy rule that punishes
"It is not removed from encrypted conversations" gets deleted within a week, and the tree would keep a green
check and lose the disclosure.

C5 copies the real owners of the two RPC families, so its cases move actual references rather than invented ones.
The paths and the anchor line below were read from the files, not guessed: `SupabaseDeviceSessionRemoteDataSource`
is the only session-family file, and `touchDeviceSession()` is where a stray neighbour would land.
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-session-device-copy.py")
SPEC = importlib.util.spec_from_file_location("verify_session_device_copy", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
STRINGS = Path("feature/profile/impl/src/commonMain/composeResources/values/strings.xml")
ADR_0038 = Path(guard.ADR)

NETWORK = "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/user"
SESSION_SOURCES = (
    Path(f"{NETWORK}/SupabaseDeviceSessionRemoteDataSource.kt"),
    Path(f"{NETWORK}/dto/DeviceSessionDto.kt"),
    Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/user/DeviceSessionMapper.kt"),
)
CRYPTO_SOURCES = (
    Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenter.kt"),
    Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"),
    Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/common/RemoteErrorCodes.kt"),
    Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"),
    Path("core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/device/DeviceSecurityCenter.kt"),
)
KT = SESSION_SOURCES + CRYPTO_SOURCES


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        for rel in (STRINGS, ADR_0038, *KT):
            src = ROOT / rel
            self.assertTrue(src.is_file(), f"fixture source missing: {rel}")
            dst = self.root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, dst)

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def assert_fires(self, keyword: str) -> None:
        errors = self.errors()
        self.assertTrue(any(keyword in e for e in errors), f"expected {keyword!r}, got: {errors}")

    def edit(self, rel: Path, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"mutation anchor {old[:52]!r} left {rel.name}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")


class TestShippedTree(Fixture):
    def test_the_tree_as_it_stands_passes(self) -> None:
        errors, _ = guard.check(ROOT)
        self.assertEqual([], errors, "\n".join(errors))

    def test_the_note_carries_the_measured_counts(self) -> None:
        _, notes = guard.check(self.root)
        self.assertIn("C1 crypto 39 / session 50", notes[0])
        self.assertIn("negation: 3", notes[0])


class TestFamiliesAreTheOnesTheBoxNames(Fixture):
    def test_the_split_is_devices_sessions_versus_devices_keys(self) -> None:
        entries = guard.string_entries(self.root)
        keys = {k for _, k, _ in entries}
        crypto = {k for k in keys if guard.CRYPTO_KEY.match(k)}
        session = {k for k in keys if guard.SESSION_KEY.match(k) and k not in crypto}
        self.assertTrue(crypto and session)
        self.assertFalse(crypto & session, "a key belongs to both families, so a crossover could hide there")
        self.assertIn("profile_devices_security_revoke_body", crypto)
        self.assertIn("profile_devices_confirm_one_body", session)

    def test_backup_and_recovery_copy_is_deliberately_outside_this_box(self) -> None:
        """P08 recovery talks about passwords and deleting a backup; folding it in made C2 fire at correct copy."""
        entries = guard.string_entries(self.root)
        backup = {k for _, k, _ in entries if "_backup_" in k or "_restore_" in k}
        self.assertTrue(backup, "the recovery strings moved or were renamed; re-check the scope decision")
        for key in backup:
            self.assertIsNone(guard.CRYPTO_KEY.match(key), key)


class TestVocabularyCrossover(Fixture):
    def test_a_session_word_in_the_key_copy(self) -> None:
        self.edit(
            STRINGS,
            "<string name=\"profile_devices_security_revoked_toast\">Key distribution to that device stopped</string>",
            "<string name=\"profile_devices_security_revoked_toast\">That session and its keys were closed</string>",
        )
        self.assert_fires("presents the two acts as one")

    def test_a_key_word_in_the_session_copy(self) -> None:
        self.edit(
            STRINGS,
            "<string name=\"profile_devices_signed_out_toast\">%1$s was signed out.</string>",
            "<string name=\"profile_devices_signed_out_toast\">%1$s was signed out and its keys revoked.</string>",
        )
        self.assert_fires("presents the two acts as one")

    def test_the_honest_limit_sentence_is_not_read_as_a_claim(self) -> None:
        body = next(v for _, k, v in guard.string_entries(self.root) if k == "profile_devices_security_revoke_body")
        self.assertIn("It is not removed", body)
        self.assertEqual([], self.errors())

    def test_turning_that_negation_into_a_promise_is_caught(self) -> None:
        self.edit(
            STRINGS,
            "It is not removed from encrypted conversations",
            "It is removed from encrypted conversations",
        )
        self.assert_fires("C3:")

    def test_removing_both_limit_sentences_is_caught_as_blindness(self) -> None:
        text = (self.root / STRINGS).read_text(encoding="utf-8")
        stripped = re.sub(
            r"(?s)<string name=\"profile_devices_security_revoke_body\">.*?</string>",
            "<string name=\"profile_devices_security_revoke_body\">The server stops treating this device as an "
            "approved recipient.</string>",
            text,
        )
        stripped = re.sub(
            r"(?s)<string name=\"profile_e2ee_link_security_warning\">.*?</string>",
            "<string name=\"profile_e2ee_link_security_warning\">A linked device receives the account key and can "
            "read its encrypted message history.</string>",
            stripped,
        )
        # The last remaining deletion verb in the crypto family lives in the self-update hint.
        stripped = re.sub(
            r"(?s)<string name=\"profile_devices_security_self_update_hint\">.*?</string>",
            "<string name=\"profile_devices_security_self_update_hint\">If you suspect this device’s MLS leaf is "
            "compromised, request an immediate self-update for joined groups.</string>",
            stripped,
        )
        self.assertNotEqual(text, stripped)
        (self.root / STRINGS).write_text(stripped, encoding="utf-8")
        self.assert_fires("the honest limit sentences were removed")

    def test_a_rename_that_empties_a_family_is_reported(self) -> None:
        text = (self.root / STRINGS).read_text(encoding="utf-8")
        renamed = text.replace('name="profile_devices_security_', 'name="profile_widget_gizmo_')
        self.assertNotEqual(text, renamed, "the mutation found no key to rename")
        (self.root / STRINGS).write_text(renamed, encoding="utf-8")
        self.assert_fires("the classification changed")


class TestDocumentation(Fixture):
    def test_a_lost_row_of_the_table(self) -> None:
        self.edit(ADR_0038, "| **Delete local data** |", "| **Fourth row** |")
        self.assert_fires("lost the sentence 'Delete local data'")

    def test_the_section_being_removed_wholesale(self) -> None:
        text = (self.root / ADR_0038).read_text(encoding="utf-8")
        start = text.index("## The three operations the Devices screen offers")
        end = text.index("## References")
        section = text[start:end]
        (self.root / ADR_0038).write_text(text[:start] + text[end:], encoding="utf-8")
        self.assert_fires("lost the sentence '## The three operations")
        # A copy parked somewhere else must not satisfy the check: ADR 0038 is the cited place.
        (self.root / "docs/adr/0099-somewhere-else.md").write_text(section, encoding="utf-8")
        self.assert_fires("lost the sentence")


class TestRpcOwnership(Fixture):
    def test_a_crypto_rpc_moving_into_the_session_data_source(self) -> None:
        self.edit(
            SESSION_SOURCES[0],
            "    override suspend fun touchDeviceSession() {",
            "    override suspend fun revokeKeyForSession(deviceId: String) {\n"
            "        supabase.postgrest.rpc(function = \"revoke_mls_device\")\n"
            "    }\n\n"
            "    override suspend fun touchDeviceSession() {",
        )
        self.assert_fires("revoking a key and signing out a session became one call path")

    def test_a_rename_that_leaves_the_check_blind(self) -> None:
        path = self.root / SESSION_SOURCES[0]
        text = path.read_text(encoding="utf-8")
        renamed = text.replace('"revoke_device_session"', '"revoke_widget_gizmo"')
        self.assertNotEqual(text, renamed, "the RPC name is not spelled as a literal in this file any more")
        path.write_text(renamed, encoding="utf-8")
        self.assert_fires("the check went blind")


if __name__ == "__main__":
    unittest.main()
