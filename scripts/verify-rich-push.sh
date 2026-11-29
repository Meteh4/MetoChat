#!/usr/bin/env bash
# Toolchain-free structural verification of ADR 0050 (Android + iOS rich notifications).
# This is NOT a Kotlin/Swift build, cryptographic test or APNs/device test. It checks wiring,
# trust boundaries and fallback markers before manual builds and real-device QA.
set -euo pipefail

cd "$(dirname "$0")/.."
python3 - <<'PY'
from __future__ import annotations

import pathlib
import plistlib
import re
import sys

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


def exists(path: str) -> bool:
    return (root / path).is_file()


def field(source: str, pattern: str) -> str:
    """One captured group, or "" so a missing constant fails its check instead of crashing the gate."""
    match = re.search(pattern, source)
    return match.group(1) if match else ""


DOMAIN_PORT = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/notification/RichPushPreview.kt"
DATA_ACCESS_PORT = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/PushMessageAccess.kt"
DATA_ACCESS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/OfflineFirstPushMessageAccess.kt"
DATA_PREVIEW = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/OfflineFirstRichPushPreview.kt"
DATA_TEXT = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MessagePreviewText.kt"
DATA_MODULE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/di/DataModule.kt"
SEALED_PREVIEWS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/conversation/SealedPreviews.kt"
ENRICHER = "androidApp/src/main/kotlin/com/metoly/metochat/push/PushPreviewEnricher.kt"
SERVICE = "androidApp/src/main/kotlin/com/metoly/metochat/push/MetoFirebaseMessagingService.kt"
PAYLOAD = "androidApp/src/main/kotlin/com/metoly/metochat/push/PushPayload.kt"
CONTENT_TS = "supabase/functions/_shared/content.ts"
APNS_TS = "supabase/functions/_shared/apns.ts"
SEND_PUSH = "supabase/functions/send-push/index.ts"
BUNDLE_SCRIPT = "scripts/bundle-send-push.sh"
ADR = "docs/adr/0050-locally-decrypted-rich-notifications.md"
QA = "docs/qa/rich-notifications-release-checklist.md"
TEST = "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/notification/OfflineFirstRichPushPreviewTest.kt"
REPOSITORY_TEST = "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/notification/OfflineFirstNotificationRepositoryTest.kt"

new_kotlin = [DOMAIN_PORT, DATA_ACCESS_PORT, DATA_ACCESS, DATA_PREVIEW, DATA_TEXT, ENRICHER, TEST, REPOSITORY_TEST]

# --- 1. Every new file exists -------------------------------------------------------
for path in new_kotlin + [BUNDLE_SCRIPT, ADR, QA]:
    check(exists(path), f"missing file: {path}")

# --- 2. The common port and its bindings -------------------------------------------
port = text(DOMAIN_PORT)
check("interface RichPushPreview" in port, "the RichPushPreview port is missing")
check("suspend fun open(conversationId: ConversationId, messageId: MessageId): String?" in port,
      "the port must return a nullable text, never the whole content")
check("core:domain" not in port or "import com.metoly.metochat.core.data" not in port,
      "the domain port must not import core:data")

module = text(DATA_MODULE)
check("single<RichPushPreview>" in module, "RichPushPreview is not bound in Koin")
check("single<PushMessageAccess>" in module, "PushMessageAccess is not bound in Koin")
check("OfflineFirstRichPushPreview(" in module and "OfflineFirstPushMessageAccess(" in module,
      "the Koin bindings do not name the implementations")

# --- 3. The preview-text mapping lives in exactly one place ------------------------
check("internal fun MessageContent.previewText()" in text(DATA_TEXT),
      "MessageContent.previewText() is not the shared internal mapping")
check("fun MessageContent.previewText()" not in text(SEALED_PREVIEWS),
      "SealedPreviews.kt still has its own copy of previewText()")
check("import com.metoly.metochat.core.data.message.previewText" in text(SEALED_PREVIEWS),
      "SealedPreviews.kt does not import the shared previewText()")

# --- 4. The privacy and fallback rules ---------------------------------------------
preview = text(DATA_PREVIEW)
for rule in (
    "owner.userId.value == null",
    "previewsAllowed()",
    "stored.conversationId == conversationId",
    "stored.content is MessageContent.Encrypted",
    "network.isOnline.value",
    "MAX_PREVIEW_LENGTH",
    "WHITESPACE",
    "withTimeoutOrNull",
):
    check(rule in preview, f"OfflineFirstRichPushPreview is missing: {rule}")
check("previewText()" in preview, "the resolver must use the shared one-line mapping")
check(re.search(r"log\.[a-z]+ \{[^}]*\$\{?(text|opened|collapsed)", preview) is None,
      "the resolver must never log the opened plaintext")
check("previewEnabled" in preview, "the resolver does not check preview_enabled locally")
check("confirmedPreferences()" in preview,
      "the resolver must require a server-confirmed preference, not a fresh-process default")
check("isPushedSealedRow" in preview,
      "a plaintext row must be rejected before any preference request or sync")
check("CancellationException" not in preview or "throw cancellation" in preview,
      "a caught CancellationException must be rethrown in the resolver")
check("catch (error: Exception)" in preview,
      "the common port must also fall back on an unexpected database/crypto error")

NOTIFICATION_REPOSITORY = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/notification/repository/NotificationRepository.kt"
NOTIFICATION_DATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/OfflineFirstNotificationRepository.kt"
repository_interface = text(NOTIFICATION_REPOSITORY)
notification_data = text(NOTIFICATION_DATA)
check("suspend fun confirmedPreferences(): NotificationPreferences?" in repository_interface,
      "NotificationRepository.confirmedPreferences() is missing")
check("override suspend fun confirmedPreferences()" in notification_data,
      "the offline-first repository must override confirmedPreferences()")
check("remote.fetchPreferences()" in notification_data and
      "if (!network.isOnline.value) return null" in notification_data,
      "confirmedPreferences() must ask the server again and refuse to guess while offline")

access = text(DATA_ACCESS)
check("DecryptMessageUseCase" in access, "the access object must reuse DecryptMessageUseCase")
check("storedMessage(messageId)" in access, "the access object must read Room")
check("firstOrNull" in access and "withTimeoutOrNull" in access,
      "the pager sync must be bounded and must cancel its subscription")
check("observeMessages(conversationId)" in access, "the sync must use the ordinary keyset pager")

# --- 5. Android glue: enrich BEFORE the first post ---------------------------------
enricher = text(ENRICHER)
service = text(SERVICE)
payload = text(PAYLOAD)
check("PushPreviewEnricher.enrich(payload)" in service,
      "the FCM service does not enrich the payload")
check(service.index("PushPreviewEnricher.enrich(payload)") < service.index("AppNotifications.show("),
      "enrichment must happen before the notification is posted")
check("AndroidPushSession.awaitOwner" in enricher, "the enricher must wait for the account")
check("RichPushPreview" in enricher, "the enricher must resolve the port")
check("withTimeoutOrNull" in enricher, "the enricher has no hard timeout")
check("CancellationException" not in enricher or "throw cancellation" in enricher,
      "a caught CancellationException must be rethrown")
check("catch (error: Exception)" in enricher,
      "an unexpected Koin/database failure must fall back to the generic wording")
check("payload.type != PushPayload.TYPE_MESSAGE && payload.type != PushPayload.TYPE_MENTION" in enricher,
      "the enricher must accept direct, group and mention message pushes only")
check("if (payload.isGroup) return payload" not in enricher,
      "group E2EE must not be skipped")
check("payload.locallyOpened" in text("androidApp/src/main/kotlin/com/metoly/metochat/push/ConversationNotifications.kt"),
      "a locally opened mention must update the visible summary as well as its message line")
check(re.search(r"log\.[a-z]+ \{[^}]*\$opened", enricher) is None,
      "the enricher must not log the opened text")
check("fun withPreview(text: String): PushPayload" in payload,
      "PushPayload.withPreview() is missing")
check("KEY_PREVIEW" in payload, "the preview key must be a named constant")
check("withLocalContent(opened)" in enricher and "sealedPicture = content.picture" in payload,
      "the verified image source must reach Android only in memory")
check("RichPushContent" in preview and "notificationPicture()" in preview,
      "the common resolver must return authenticated image sources")
check("5L * 1024 * 1024" in preview, "the Android E2EE image limit is missing")

# --- 6. No forbidden Kotlin patterns in the new sources ----------------------------
for path in new_kotlin:
    source = text(path)
    check("!!" not in source, f"{path}: no !! is allowed")
    check("println(" not in source, f"{path}: logging goes through Kermit, never println")
    check("catch (error: CancellationException)" not in source,
          f"{path}: never swallow CancellationException")

# --- 7. APNs carries ciphertext only; FCM stays free of keys -----------------------
content = text(CONTENT_TS)
apns = text(APNS_TS)
send_push = text(SEND_PUSH)
check("const MAX_PREVIEW_LENGTH = 140" in content, "the server preview bound changed")
check("MAX_PREVIEW_LENGTH = 140" in preview, "the device preview bound no longer matches the server")
check("if (message.is_encrypted) return null" in content,
      "the server must never attach a sealed Storage object as a plaintext picture")
check("if (message.is_encrypted) return null" in send_push,
      "send-push must not look up sealed attachment paths")
check('"mutable-content": 1' in apns and "sealed_message" in apns,
      "APNs must wake the NSE for messages and carry only a bounded ciphertext envelope")
check("<= 4096" in apns and "? rich : base" in apns,
      "oversized APNs payloads must keep the original generic alert")
check("notification.silent" in apns and "if (!isMessage || !notification.sealedMessage)" in apns,
      "read/social pushes and disabled previews must not carry ciphertext")
check("sealedMessage: previewEnabled" in send_push and "recipient_id: participant.user_id" in send_push,
      "send-push must scope ciphertext to a preview-enabled recipient")
check("ciphertext: message.ciphertext" in send_push and "nonce: message.nonce" in send_push,
      "the APNs envelope must contain sealed fields, not plaintext")
check("sealedMessage" not in text("supabase/functions/_shared/fcm.ts"),
      "FCM must not receive the iOS ciphertext envelope")

# --- 8. iOS Keychain and extension wiring (static only) ----------------------------
APP_ENTITLEMENT = "iosApp/Configuration/MetoChat.entitlements"
RELEASE_ENTITLEMENT = "iosApp/Configuration/MetoChatProduction.entitlements"
SHARE_ENTITLEMENT = "iosApp/Configuration/MetoChatShare.entitlements"
NSE_ENTITLEMENT = "iosApp/NotificationServiceExtension/NotificationServiceExtension.entitlements"
WIDGET_ENTITLEMENT = "iosApp/WidgetExtension/WidgetExtension.entitlements"
for file in (APP_ENTITLEMENT, RELEASE_ENTITLEMENT, SHARE_ENTITLEMENT, NSE_ENTITLEMENT, WIDGET_ENTITLEMENT):
    check(exists(file), f"missing entitlement: {file}")
notification_group = "$(AppIdentifierPrefix)com.metoly.metochat.notifications"
for file in (APP_ENTITLEMENT, RELEASE_ENTITLEMENT, SHARE_ENTITLEMENT, NSE_ENTITLEMENT):
    groups = plistlib.loads((root / file).read_bytes()).get("keychain-access-groups", [])
    check(notification_group in groups, f"{file} does not join the notification Keychain group")
for file in (WIDGET_ENTITLEMENT, "iosApp/ShareExtension/ShareExtension.entitlements"):
    check(notification_group not in text(file), f"{file} must not read the notification identity")
for file in ("iosApp/iosApp/Info.plist", "iosApp/NotificationServiceExtension/Info.plist"):
    check(plistlib.loads((root / file).read_bytes()).get("MetoNotificationKeychainGroup") == notification_group,
          f"{file} has the wrong Keychain group name")
project = text("iosApp/iosApp.xcodeproj/project.pbxproj")
# Embed shape: this pbxproj embeds extensions via a PBXCopyFilesBuildPhase named CopyFiles
# (dstSubfolderSpec 13 = PlugIns), not the older "Embed App Extensions" phase name. The NSE
# build-file id is C101…; C105… is only the target dependency, which is not an embed.
check("NotificationServiceExtension.appex in CopyFiles" in project and
      "C10100000000000000000001 /* NotificationServiceExtension.appex in CopyFiles */" in project and
      "A33333333333333333333333 /* CopyFiles */" in project,
      "the NSE is not embedded in the app target")
check('NotificationShared */' in project and 'fileSystemSynchronizedGroups' in project,
      "the Keychain store must compile into the app and the NSE")
for file in ("iosApp/NotificationShared/NotificationSnapshotStore.swift",
             "iosApp/NotificationServiceExtension/NotificationPreviewCrypto.swift",
             "iosApp/NotificationServiceExtension/NotificationPhoto.swift",
             "iosApp/NotificationServiceExtension/NotificationPreviewPermission.swift",
             "iosApp/NotificationServiceExtension/NotificationService.swift",
             "iosApp/iosApp/Push/NotificationSnapshotBridge.swift"):
    check(exists(file), f"missing iOS source: {file}")
bridge = text("shared/src/iosMain/kotlin/com/metoly/metochat/di/IosKoinInitializer.kt")
publisher = text("core/data/src/iosMain/kotlin/com/metoly/metochat/core/data/notification/IosNotificationSnapshotPublisher.kt")
service_swift = text("iosApp/NotificationServiceExtension/NotificationService.swift")
crypto_swift = text("iosApp/NotificationServiceExtension/NotificationPreviewCrypto.swift")
check("single<DataNotificationSnapshotBridge>" in bridge and
      "IosNotificationSnapshotPublisher(" in text("core/data/src/iosMain/kotlin/com/metoly/metochat/core/data/di/PlatformDataModule.ios.kt") and
      exists("shared/src/iosMain/kotlin/com/metoly/metochat/push/IosNotificationSnapshotBridge.kt"),
      "the Swift-visible snapshot bridge must adapt into the iOS data publisher")
check("forgetSnapshot()" in publisher and "confirmedPreferences()" in publisher,
      "the account-bound Keychain publisher must remove stale keys and confirmed preferences")
# P07-047: the two clauses below used to be grepped *inside* the publisher, and they left the file when
# AUDIT-308 pulled the snapshot allow-list into commonMain. Deleting them would have weakened the gate, so
# they are bound to what owns them now instead: the publisher must route its snapshot through the selection
# function, and that function must sanitize the group-sender rows. A session it cannot parse is dropped, and
# a private signing key never reaches the extension -- and re-typing either name in the publisher as a
# comment no longer satisfies anything, which is exactly how the old scoping could be fooled.
selection = text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/"
                 "NotificationSnapshotSelection.kt")
check("selectNotificationSnapshotSecrets(" in publisher and
      "sanitizeGroupSession(value)" in selection and
      "GROUP_SENDER_KEY_ROW" in selection,
      "group-sender signing material must be sanitized on the path the publisher actually takes")
# The Swift extension reads the identity row by literal, so the literal is checked against the Kotlin
# construction that produces it rather than being repeated here: renaming either half of that name now
# fails this gate, which the old in-file grep could not see in either direction.
prefix = field(text("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/"
                    "MetadataCryptoKeyStore.kt"), r'const val PREFIX: String = "([^"]+)"')
name = field(text("core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/KeyStoreNames.kt"),
             r'const val IDENTITY_KEY_NAME: String = "([^"]+)"')
check(prefix != "" and name != "" and f'secrets["{prefix}{name}"]' in crypto_swift and
      "IDENTITY_ROW: String = MetadataCryptoKeyStore.PREFIX + IDENTITY_KEY_NAME" in selection,
      "the iOS reader must look up the identity row under the name the publisher builds for it")
check("NotificationPreviewPermission.confirmed(snapshot)" in service_swift and
      "NotificationSnapshotStore.read()" in service_swift and "self.finish()" in service_swift,
      "the NSE must check fresh preference + local keys and keep the original alert on failure")
check('payload["conversationId"] as? String == conversationId' in crypto_swift and
      'payload["clientId"] as? String == wire.client_id' in crypto_swift and
      "isRejected" in crypto_swift and "isValidSignature" in crypto_swift,
      "the NSE must bind authenticated content to the chat/client and enforce pinned trust")
check('source["key"]' in crypto_swift and "5 * 1024 * 1024" in crypto_swift and
      "AES.GCM.open" in text("iosApp/NotificationServiceExtension/NotificationPhoto.swift"),
      "sealed iOS photos must use the authenticated source/key and verify encrypted chunks")

# --- 9. Reproducible deployment and documentation ---------------------------------
bundle = text(BUNDLE_SCRIPT)
adr = text(ADR)
qa = text(QA)
check('ESBUILD_VERSION="0.28.2"' in bundle, "the bundle script must pin esbuild")
check("--bundle --format=esm --platform=neutral --target=es2022 --minify" in bundle,
      "the bundle flags drifted from the deployed build")
check("version **14**" in adr, "the ADR does not record the deployed function version")
check("## 13. 2026-11-05" in adr and "Keychain" in adr,
      "the ADR must document the current iOS trust boundary and manual release gate")
check("adb logcat" in qa and "previews off" in qa, "the QA checklist is incomplete")
check("@Test" in text(TEST), "there are no unit tests for the resolver")
check("@Test" in text(REPOSITORY_TEST), "there are no unit tests for the fresh preference answer")

# The roadmap changelog is a markdown table, so one row must occupy one physical line. A scripted row
# insert once welded six rows onto one line — and every existing gate stayed green, because the census
# counts task lines (`- [x] **Pxx-nnn`), not table rows (found while closing P02-054 on 2026-11-16).
roadmap_lines = text("MetoChat_E2EE_Remediation_Roadmap.md").splitlines()
row_start = re.compile(r"\| 20\d\d-\d\d-\d\d \|")
check(max((len(row_start.findall(line)) for line in roadmap_lines), default=0) <= 1,
      "two Roadmap status update rows share one physical line, so the table renders as prose")
check(not any(row_start.search(line) and line.startswith(" ") for line in roadmap_lines),
      "a Roadmap status update row continues on an orphaned line")


# The baseline's entry-point census is a sentence in a document, and every closed box adds a gate to the tree.
# The §1.3 roadmap table drifted exactly this way until `tools/count-roadmap-census.py` was written for it, so the
# two numbers in that sentence are compared to the filesystem instead of being maintained by hand.
baseline = text("docs/qa/static-verification-baseline.md")
tool_gates = sorted(x.name for x in root.glob("tools/verify-*.py"))
script_gates = sorted(x.name for x in root.glob("scripts/verify-*"))
census = re.search(
    r"has \*\*(\d+) separate verifier entry points\*\* and no aggregate runner — (\d+) `tools/verify-\*\.py`",
    baseline,
)
check(census is not None,
      "the baseline no longer states its entry-point census where this check can read it")
if census:
    check(int(census.group(2)) == len(tool_gates),
          f"the baseline counts {census.group(2)} `tools/verify-*.py`; the tree has {len(tool_gates)}")
    check(int(census.group(1)) == len(tool_gates) + len(script_gates) + 1,
          f"the baseline counts {census.group(1)} entry points; the tree gives {len(tool_gates)} in tools/ "
          f"+ {len(script_gates)} in scripts/ + design-system-reuse-check.py")

print(f"{checks} checks, {len(failures)} failure(s)")
for failure in failures:
    print(f"  FAIL: {failure}")
sys.exit(1 if failures else 0)
PY
