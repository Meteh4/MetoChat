#!/usr/bin/env bash
# Toolchain-free structural verification of ADR 0049 (home-screen widgets).
#
# This does NOT compile Kotlin, Swift or Android resources. It catches the mistakes that a static
# review can catch without a JDK/Gradle/Xcode: broken XML/plist, unresolved native resource
# references, deep-link constants drifting apart between Kotlin and Swift, a message id leaking back
# into a saved route, and forbidden logging/null-assertion patterns. Run the Gradle/Xcode commands
# in docs/qa/home-screen-widgets-release-checklist.md on a real toolchain as well.
set -euo pipefail

cd "$(dirname "$0")/.."
python3 - <<'PY'
from __future__ import annotations

import pathlib
import plistlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

root = pathlib.Path(".")
failures: list[str] = []
checks = 0


def check(condition: bool, message: str) -> None:
    global checks
    checks += 1
    if not condition:
        failures.append(message)


def text(path: str) -> str:
    return (root / path).read_text(encoding="utf-8")


# --- 1. Every XML / plist in the widget surface parses -------------------------------
xml_paths = sorted(
    list((root / "androidApp/src/main/res").rglob("*.xml"))
    + list((root / "iosApp").rglob("*.plist"))
)
for path in xml_paths:
    try:
        if path.suffix == ".plist":
            with path.open("rb") as handle:
                plistlib.load(handle)
        else:
            ET.parse(path)
    except Exception as error:  # noqa: BLE001 - a checker reports every parse error
        failures.append(f"{path}: {error}")

# --- 2. Native resource references resolve -----------------------------------------
values = "".join(p.read_text(encoding="utf-8") for p in (root / "androidApp/src/main/res/values").glob("*.xml"))
defined_strings = set(re.findall(r'<string name="([^"]+)"', values))
defined_colors = set(re.findall(r'<color name="([^"]+)"', values))
defined_drawables = {p.stem for p in (root / "androidApp/src/main/res/drawable").glob("*.xml")}
defined_layouts = {p.stem for p in (root / "androidApp/src/main/res/layout").glob("*.xml")}

widget_sources = list((root / "androidApp/src/main/kotlin/com/metoly/metochat/widget").glob("*.kt"))
widget_xml = list((root / "androidApp/src/main/res/xml").rglob("*.xml")) + list(
    (root / "androidApp/src/main/res/layout").glob("widget_*.xml")
)
android_manifest = text("androidApp/src/main/AndroidManifest.xml")

for path in widget_sources:
    source = path.read_text(encoding="utf-8")
    for name in re.findall(r"(?<![.\w])R\.string\.([A-Za-z0-9_]+)", source):
        check(name in defined_strings, f"{path.name}: R.string.{name} is not defined")
    for name in re.findall(r"(?<![.\w])R\.color\.([A-Za-z0-9_]+)", source):
        check(name in defined_colors, f"{path.name}: R.color.{name} is not defined")
    for name in re.findall(r"(?<![.\w])R\.drawable\.([A-Za-z0-9_]+)", source):
        check(name in defined_drawables, f"{path.name}: R.drawable.{name} is not defined")
    for name in re.findall(r"(?<![.\w])R\.layout\.([A-Za-z0-9_]+)", source):
        check(name in defined_layouts, f"{path.name}: R.layout.{name} is not defined")

for path in widget_xml + [root / "androidApp/src/main/AndroidManifest.xml"]:
    source = path.read_text(encoding="utf-8")
    for kind, defined in (
        ("string", defined_strings),
        ("color", defined_colors),
        ("drawable", defined_drawables),
        ("layout", defined_layouts),
    ):
        for name in re.findall(rf'@(?!android:){kind}/([A-Za-z0-9_]+)', source):
            check(name in defined, f"{path.name}: @{kind}/{name} is not defined")

check(".widget.WidgetConfigActivity" in android_manifest,
      "AndroidManifest.xml does not declare WidgetConfigActivity")
check("APPWIDGET_CONFIGURE" in android_manifest,
      "AndroidManifest.xml has no APPWIDGET_CONFIGURE intent filter")

# --- 3. The deep-link contract cannot drift between Kotlin and Swift ---------------
contract = text("core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/widget/WidgetContract.kt")


def const(name: str) -> str:
    match = re.search(rf'const val {name}: String = "([^"]+)"', contract)
    if match is None:
        failures.append(f"WidgetContract.{name} is missing")
        return ""
    return match.group(1)


prefix = const("CHAT_DEEP_LINK_PREFIX")
check(prefix == "metochat://chat/", "WidgetContract.CHAT_DEEP_LINK_PREFIX changed unexpectedly")
check(f'{const("SCHEME")}://{const("CHAT_HOST")}/' == prefix,
      "WidgetContract SCHEME/CHAT_HOST do not compose CHAT_DEEP_LINK_PREFIX")
for path in (
    "androidApp/src/main/kotlin/com/metoly/metochat/widget/WidgetActions.kt",
    "core/ui/src/commonMain/kotlin/com/metoly/metochat/core/ui/notification/ChatDeepLink.kt",
    "shared/src/commonMain/kotlin/com/metoly/metochat/DeepLinkRoutes.kt",
):
    source = text(path)
    check("metochat://chat/" not in source or "WidgetContract" in source,
          f"{path}: hard-coded chat URL without the shared contract")
check(f'static let chatPrefix = "{prefix}"' in text("iosApp/WidgetExtension/WidgetSnapshotStore.swift"),
      "iOS chatPrefix does not mirror WidgetContract.CHAT_DEEP_LINK_PREFIX")
check(f'private static let messageParam = "{const("MESSAGE_PARAM")}"' in
      text("iosApp/WidgetExtension/WidgetSnapshotStore.swift"),
      "iOS messageParam does not mirror WidgetContract.MESSAGE_PARAM")
app_group = const("APP_GROUP_ID")
check(app_group.startswith("group."), "iOS App Group identifier must start with group.")
for path in (
    "iosApp/Configuration/MetoChat.entitlements",
    "iosApp/Configuration/MetoChatShare.entitlements",
    "iosApp/ShareExtension/ShareExtension.entitlements",
    "iosApp/WidgetExtension/WidgetExtension.entitlements",
):
    with (root / path).open("rb") as handle:
        groups = plistlib.load(handle).get("com.apple.security.application-groups")
    check(groups == [app_group], f"{path}: entitlements do not match WidgetContract.APP_GROUP_ID")
for path in (
    "iosApp/iosApp/iOSApp.swift",
    "iosApp/ShareExtension/ShareViewController.swift",
    "iosApp/WidgetExtension/WidgetSnapshotStore.swift",
    "shared/src/iosMain/kotlin/com/metoly/metochat/NativeShareReceipt.ios.kt",
):
    check(f'"{app_group}"' in text(path), f"{path}: App Group access does not match WidgetContract.APP_GROUP_ID")
check(f'action android:name="{const("REFRESH_ACTION")}"' in android_manifest,
      "AndroidManifest.xml refresh action does not match WidgetContract.REFRESH_ACTION")
check(f'const val REFRESH_RECEIVER: String = "com.metoly.metochat.widget.WidgetRefreshReceiver"' in contract,
      "WidgetContract.REFRESH_RECEIVER does not match the Kotlin class")

# --- 4. Architectural rules of the fix ---------------------------------------------
routes = text("feature/chat/api/src/commonMain/kotlin/com/metoly/metochat/feature/chat/api/ChatRoutes.kt")
check("targetMessageId" not in routes, "ChatRoute still carries a message id (K3 regression)")
for path in (root / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/widget").glob("*.kt"):
    source = path.read_text(encoding="utf-8")
    check("println(" not in source, f"{path.name}: println is forbidden")
    check("!!" not in source, f"{path.name}: !! is forbidden")
    check("observeRecentIncoming(" not in source,
          f"{path.name}: the unbalanced DAO query must not be used")
check("onStart" in text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/widget/WidgetSnapshotPublisher.kt"),
      "Publisher has no onStart default for observePreferences() (K1 regression)")
check("publishSignedOut" in text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/widget/WidgetSnapshotSink.kt"),
      "WidgetSnapshotSink has no explicit signed-out publish (K2 regression)")
check("darkTheme" in text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/widget/WidgetSnapshotPublisher.kt"),
      "Publisher does not carry the app theme preference (Y1 regression)")

# A signed-in widget snapshot can now carry locally opened E2EE text. A clear App Group
# JSON or an unconfirmed default is therefore a privacy regression, not an old-format fallback.
publisher = text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/widget/WidgetSnapshotPublisher.kt")
android_sink = text("core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/widget/AndroidWidgetSnapshotSink.kt")
ios_sink = text("core/data/src/iosMain/kotlin/com/metoly/metochat/core/data/widget/IosWidgetSnapshotSink.kt")
check("confirmedPreferences()" in publisher and "showPreviews = allowed" in publisher,
      "E2EE widget text must require a fresh server-confirmed preview choice")
check("network?.isOnline ?: flowOf(true)" in publisher,
      "the widget must scrub on disconnect and retry on reconnect")
check("m.is_encrypted = 0" not in text("core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/dao/MessageDao.kt"),
      "the widget DAO still drops encrypted incoming rows")
check("AndroidWidgetSnapshotProtection.protect(snapshotJson)" in android_sink and
      "writeAtomically(snapshotFile, protected)" in android_sink,
      "Android must persist an encrypted signed-in snapshot")
check("protector.protect(snapshotJson)" in ios_sink and
      'writeText("$root/${WidgetContract.SNAPSHOT_FILE}", protected)' in ios_sink,
      "iOS must persist an encrypted signed-in snapshot")
check("AES/GCM/NoPadding" in text("core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/widget/AndroidWidgetSnapshotProtection.kt"),
      "Android widget protection must use authenticated encryption")
for path in (
    "iosApp/Configuration/MetoChat.entitlements",
    "iosApp/Configuration/MetoChatProduction.entitlements",
    "iosApp/Configuration/MetoChatShare.entitlements",
    "iosApp/WidgetExtension/WidgetExtension.entitlements",
):
    with (root / path).open("rb") as handle:
        groups = plistlib.load(handle).get("keychain-access-groups", [])
    check("$(AppIdentifierPrefix)com.metoly.metochat.widgets" in groups,
          f"{path}: widget-only shared Keychain group missing")
for path in (
    "iosApp/iosApp/Widget/WidgetSnapshotProtection.swift",
    "iosApp/WidgetExtension/WidgetSnapshotProtection.swift",
):
    source = text(path)
    check("AES.GCM" in source and f'let aad = Data("{const("SNAPSHOT_ENVELOPE_AAD")}".utf8)' in source,
          f"{path}: widget encryption/AAD contract drift")
    check(f'let prefix = "{const("SNAPSHOT_ENVELOPE_PREFIX")}"' in source,
          f"{path}: widget envelope version drift")
android_crypto = text("core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/widget/AndroidWidgetSnapshotProtection.kt")
check("WidgetContract.SNAPSHOT_ENVELOPE_PREFIX" in android_crypto and
      "WidgetContract.SNAPSHOT_ENVELOPE_AAD" in android_crypto,
      "Android snapshot encryption must use the common envelope contract")

# --- 5. Swift / pbxproj structural sanity ------------------------------------------
pbxproj = text("iosApp/iosApp.xcodeproj/project.pbxproj")
check(pbxproj.count("{") == pbxproj.count("}"), "project.pbxproj braces are unbalanced")
check(pbxproj.count("(") == pbxproj.count(")"), "project.pbxproj parentheses are unbalanced")
check("WidgetExtension" in pbxproj and "PBXFileSystemSynchronizedRootGroup" in pbxproj,
      "WidgetExtension target or its synchronized group is missing")
for swift in (root / "iosApp/WidgetExtension").glob("*.swift"):
    source = swift.read_text(encoding="utf-8")
    check(source.count("{") == source.count("}"), f"{swift.name}: braces are unbalanced")
    check(not re.search(r'URL\(string:[^)]*\)\s*!', source),
          f"{swift.name}: a force-unwrapped URL can crash the widget")

# --- 6. Whitespace / patch hygiene --------------------------------------------------
diff = subprocess.run(["git", "diff", "--check"], capture_output=True, text=True, check=False)
check(diff.returncode == 0 and not diff.stdout.strip(), f"git diff --check: {diff.stdout.strip()}")
check(subprocess.run(["git", "diff", "--check", "--cached"], capture_output=True, text=True,
                     check=False).returncode == 0, "staged diff has whitespace errors")

print(f"Widget structural checks: {checks} assertions, {len(failures)} failure(s)")
for failure in failures:
    print(f"  FAIL: {failure}")
sys.exit(1 if failures else 0)
PY
