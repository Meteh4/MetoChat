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


class ChatEncryptionUiTest(unittest.TestCase):
    def test_no_persistent_plaintext_notice(self):
        # The composer sits directly in the normal-chat branch, for encrypted and legacy chats.
        self.assertRegex(
            screen,
            r"else if \(!state\.isUnavailable\) \{\s*ChatComposer\(",
        )
        for source in ui.rglob("*.kt"):
            with self.subTest(source=source):
                text = source.read_text(encoding="utf-8")
                self.assertNotIn("PlaintextNotice", text)
                self.assertNotIn("chat_plaintext_notice", text)
        for resource in (root / "composeResources").glob("values*/strings.xml"):
            with self.subTest(resource=resource):
                strings = ET.parse(resource).getroot().findall("string")
                self.assertFalse(any(item.get("name") == "chat_plaintext_notice" for item in strings))
                self.assertFalse(any("Not end-to-end encrypted" in "".join(item.itertext()) for item in strings))

    def test_lock_remains_conditional_on_chat_encryption(self):
        self.assertIn("isEncrypted = state.isEncrypted", screen)
        self.assertIn("isNativeMls = state.isNativeMls", screen)
        self.assertNotIn("isVerified = state.security?.isVerified == true", screen)
        self.assertRegex(
            top_bar,
            r"if\s*\(isEncrypted\)\s*\{[\s\S]*?painter\s*=\s*painterResource\(MetoIcons\.Lock\)",
        )
        self.assertIn("Res.string.chat_e2ee_encrypted", top_bar)
        self.assertIn("if (isNativeMls && !isEncrypted)", top_bar)
        self.assertIn("Res.string.chat_mls_session_not_ready", top_bar)
        self.assertNotIn("Res.string.chat_e2ee_verified", top_bar)
        self.assertNotIn("Res.string.chat_e2ee_unverified", top_bar)

    def test_cold_timeline_error_precedes_the_loading_placeholder(self):
        self.assertIn("state.items.isEmpty() && state.timelineError != null -> CenteredMessage", screen)
        self.assertLess(
            screen.index("state.items.isEmpty() && state.timelineError != null -> CenteredMessage"),
            screen.index("state.isLoading -> MessageListPlaceholder"),
        )
        self.assertIn("Res.string.chat_mls_device_waiting", screen)

    def test_message_list_still_reserves_the_composer_height(self):
        self.assertIn("bottomInset = composerInset", screen)
        self.assertRegex(
            screen,
            r"ChatComposer\([\s\S]*?\.onSizeChanged\s*\{\s*size\s*->\s*composerHeight = size\.height\s*\}",
        )


if __name__ == "__main__":
    unittest.main(verbosity=2)
PY
