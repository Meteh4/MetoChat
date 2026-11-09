#!/usr/bin/env bash
# Structural regression checks for the chat encryption indicator.
# These do not render Compose UI; also inspect the plaintext and encrypted chat previews.
set -euo pipefail

cd "$(dirname "$0")/.."
python3 - <<'PY'
import pathlib
import unittest
import xml.etree.ElementTree as ET

root = pathlib.Path("feature/chat/impl/src/commonMain")
ui = root / "kotlin/com/metoly/metochat/feature/chat/impl/ui"
screen = (ui / "ChatScreen.kt").read_text(encoding="utf-8")
top_bar = (ui / "component/ChatTopBar.kt").read_text(encoding="utf-8")
view_model = (ui / "ChatViewModel.kt").read_text(encoding="utf-8")
normal_details = (ui / "SafetyNumberVerificationDialog.kt").read_text(encoding="utf-8")
changed_key = (ui / "PeerKeyChangedDialog.kt").read_text(encoding="utf-8")


class ChatEncryptionUiTest(unittest.TestCase):
    def test_no_persistent_plaintext_or_optional_verification_notice(self):
        self.assertRegex(
            screen,
            # P00-105: holder renamed to availabilityUi; the branch shape is the invariant.
            r"else if \(!\w+\.isUnavailable\) \{\s*if \(securityAttention != null\)",
        )
        self.assertIn("directSecurity?.attention()", screen)
        self.assertNotIn("chat_e2ee_optional_verify", screen)
        self.assertIn("ChatComposer(", screen)
        for source in ui.rglob("*.kt"):
            with self.subTest(source=source):
                text = source.read_text(encoding="utf-8")
                self.assertNotIn("PlaintextNotice", text)
                self.assertNotIn("chat_plaintext_notice", text)
        for resource in (root / "composeResources").glob("values*/strings.xml"):
            with self.subTest(resource=resource):
                strings = ET.parse(resource).getroot().findall("string")
                self.assertFalse(any(item.get("name") == "chat_plaintext_notice" for item in strings))
                self.assertFalse(any(item.get("name") == "chat_e2ee_optional_verify" for item in strings))
                self.assertFalse(any("Not end-to-end encrypted" in "".join(item.itertext()) for item in strings))

    def test_lock_depends_on_encryption_not_the_local_verification_record(self):
        # P00-105: the screen now reads collected UI holders (securityUi/availabilityUi)
        # instead of `state`. Accept any holder name, but still require the flag to come from
        # an `isEncrypted` property and never from the local verification record.
        self.assertRegex(screen, r"isEncrypted\s*=\s*\w+\.isEncrypted\b")
        self.assertNotRegex(screen, r"isEncrypted\s*=\s*[^,\n]*isVerified")
        self.assertNotIn("isVerified = state.security?.isVerified == true", screen)
        self.assertRegex(
            top_bar,
            r"if\s*\(isEncrypted\)\s*\{[\s\S]*?painter\s*=\s*painterResource\(MetoIcons\.Lock\)",
        )
        self.assertIn("Res.string.chat_e2ee_encrypted", top_bar)
        self.assertNotIn("Res.string.chat_e2ee_unverified", top_bar)
        self.assertNotIn("if (!isVerified", top_bar)

    def test_normal_details_do_not_require_typing_the_local_number(self):
        self.assertIn("onCompared(safetyNumber)", normal_details)
        self.assertIn("if (isMismatch && isPeerIdentified)", normal_details)
        self.assertIn("PeerSafetyNumberField(", normal_details)
        self.assertIn("security.recordManualComparison(", view_model)
        self.assertIn("ChatAction.RecordManualComparison", screen)
        self.assertIn("PeerSafetyNumberField(", changed_key)
        self.assertIn("isCompletePeerNumber(newSafetyNumber, peerNumber)", changed_key)
        self.assertIn("ChatEffect.EncryptionKeyPending", view_model)

    def test_message_list_still_reserves_the_composer_height(self):
        self.assertIn("bottomInset = composerInset", screen)
        self.assertRegex(
            screen,
            r"ChatComposer\([\s\S]*?\.onSizeChanged\s*\{\s*size\s*->\s*composerHeight = size\.height\s*\}",
        )


if __name__ == "__main__":
    unittest.main(verbosity=2)
PY
