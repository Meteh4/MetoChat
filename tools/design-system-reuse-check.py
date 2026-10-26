#!/usr/bin/env python3
"""R-COMP-55 gate: features use the app's components, not Material's widgets.

Scans every feature module for imports of the Material widgets the design system already covers
(`AlertDialog`, `TextField`, `TextButton`, `Card`, `Scaffold`, `TopAppBar`, ... : see the list below
and R-COMP-55 in `core/designsystem/COMPONENT_RULES.md`). A hit means a screen was built out of
Material's parts instead of the app's own, which is exactly what the rule forbids — wrapping the
widget in a feature-local composable does not help, because the import is still here.

Files that predate the rule are listed in `DEBT` below with the widget they still use. They are
known, counted debt: the check passes for them so the tree stays honest and green, and a file is
deleted from the list in the same change that brings it up to the rule. **Nothing is ever added to
this list.** A new entry fails review, and the checker is what says so.

Usage:
    python3 tools/design-system-reuse-check.py           # check, exit 1 on a new violation
    python3 tools/design-system-reuse-check.py --list     # print the remaining debt
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

#: Material widgets a feature module must not import; the design system has its own of each.
FORBIDDEN = (
    "AlertDialog",
    "BasicAlertDialog",
    "TextField",
    "OutlinedTextField",
    "TextButton",
    "Button",
    "FilledTonalButton",
    "OutlinedButton",
    "ElevatedButton",
    "DropdownMenu",
    "DropdownMenuItem",
    "FilterChip",
    "AssistChip",
    "Slider",
    "RangeSlider",
    "Checkbox",
    "RadioButton",
    "Switch",
    "Card",
    "CardDefaults",
    "Snackbar",
    "SnackbarHost",
    "Scaffold",
    "TopAppBar",
    "CenterAlignedTopAppBar",
    "LargeTopAppBar",
)

#: Files that predate R-COMP-55, with what they still use. Debt, not precedent (see the module doc).
DEBT: dict[str, str] = {
    "feature/auth/impl/src/commonMain/kotlin/com/metoly/metochat/feature/auth/impl/ui/component/ResendCodeButton.kt": "TextButton",
    "feature/auth/impl/src/commonMain/kotlin/com/metoly/metochat/feature/auth/impl/ui/component/SocialSignInButtons.kt": "OutlinedButton",
    "feature/auth/impl/src/commonMain/kotlin/com/metoly/metochat/feature/auth/impl/ui/resetpassword/ResetPasswordScreen.kt": "Scaffold/TopAppBar",
    "feature/auth/impl/src/commonMain/kotlin/com/metoly/metochat/feature/auth/impl/ui/signin/SignInScreen.kt": "Scaffold",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/ChatScreen.kt": "Scaffold/TopAppBar",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/attachment/editor/ImageEditPanels.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/component/ArchivedChatBanner.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/component/actions/ReactionEmojiPicker.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/component/bubble/PollBody.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/component/composer/BlockedPeerBar.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/contact/ContactInfoScreen.kt": "Scaffold/TopAppBar",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/media/gallery/ConversationMediaScreen.kt": "Scaffold/TopAppBar",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/starred/StarredMessagesScreen.kt": "Scaffold/TopAppBar",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/sticker/editor/StickerEditorChrome.kt": "TextButton",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/sticker/picker/StickerBackupStatusRow.kt": "TextButton",
    "feature/contacts/impl/src/commonMain/kotlin/com/metoly/metochat/feature/contacts/impl/ui/addfriend/AddFriendParts.kt": "Button",
    "feature/contacts/impl/src/commonMain/kotlin/com/metoly/metochat/feature/contacts/impl/ui/addfriend/component/IncomingRequestItem.kt": "TextButton",
    "feature/contacts/impl/src/commonMain/kotlin/com/metoly/metochat/feature/contacts/impl/ui/createchat/CreateChatContent.kt": "Button",
    "feature/conversations/impl/src/commonMain/kotlin/com/metoly/metochat/feature/conversations/impl/ui/ConversationsScreen.kt": "Scaffold/TopAppBar",
    "feature/groups/impl/src/commonMain/kotlin/com/metoly/metochat/feature/groups/impl/ui/GroupInfoScreen.kt": "Scaffold/TopAppBar",
    "feature/groups/impl/src/commonMain/kotlin/com/metoly/metochat/feature/groups/impl/ui/GroupsDialogRows.kt": "TextButton",
    "feature/groups/impl/src/commonMain/kotlin/com/metoly/metochat/feature/groups/impl/ui/GroupsListComponents.kt": "TextButton",
    "feature/groups/impl/src/commonMain/kotlin/com/metoly/metochat/feature/groups/impl/ui/GroupsScreen.kt": "Scaffold/TopAppBar",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/ProfileDeleteAccountSheet.kt": "TextButton",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/ProfileScreen.kt": "Scaffold/TopAppBar",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/ProfileStickerBackupNotice.kt": "TextButton",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/blocked/BlockedUsersSheetParts.kt": "TextButton",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt": "Scaffold/TopAppBar",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/storage/StorageScreen.kt": "Scaffold/TopAppBar",
    "shared/src/commonMain/kotlin/com/metoly/metochat/navigation/ShareChooser.kt": "Button",
}

#: `import androidx.compose.material3.TextButton` — the widget itself, not `...material3.MaterialTheme`.
IMPORT = re.compile(r"^\s*import\s+androidx\.compose\.material3\.([A-Za-z0-9_]+)\s*$", re.MULTILINE)


def scan() -> dict[str, list[str]]:
    """Relative path -> the forbidden widgets it imports, for every Kotlin file under a module."""
    found: dict[str, list[str]] = {}
    for path in sorted(ROOT.glob("feature/**/*.kt")) + sorted(ROOT.glob("shared/**/*.kt")):
        uses = sorted({name for name in IMPORT.findall(path.read_text(encoding="utf-8")) if name in FORBIDDEN})
        if uses:
            found[path.relative_to(ROOT).as_posix()] = uses
    return found


def main(argv: list[str]) -> int:
    found = scan()
    if "--list" in argv:
        for path, uses in sorted({**DEBT, **{p: ", ".join(u) for p, u in found.items()}}.items()):
            print(f"{path}  [{uses}]")
        return 0

    violations = {path: uses for path, uses in found.items() if path not in DEBT}
    # A file that was cleaned up must leave the list: stale debt hides the next violation.
    stale = [path for path in DEBT if path not in found]

    for path, uses in violations.items():
        print(f"R-COMP-55: {path} imports Material's {', '.join(uses)} — use the design-system component.")
    for path in stale:
        print(f"R-COMP-55: {path} no longer imports Material's widgets — delete its DEBT entry.")

    if violations or stale:
        print("\nSee core/designsystem/COMPONENT_RULES.md, R-COMP-55 (reuse before you author).")
        return 1

    print(f"R-COMP-55: no new Material widgets in features ({len(DEBT)} files of known debt).")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
