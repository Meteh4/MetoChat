#!/usr/bin/env bash
# Toolchain-free structural verification of ADR 0050 and first-release MLS rich push.
#
# This does NOT compile Kotlin, build Android or send a push. It catches the drift a static review
# can catch without a JDK/Gradle/Xcode: a missing Koin binding, an enrichment call that happens
# after the first post, a second copy of the preview-text mapping, plaintext leaking into a log or
# a persisted field, a preview bound that no longer matches the server, and an iOS phase-2 header
# sneaking into the phase-1 server source. The legacy sealed-direct path is retained in source but
# is not dispatched for chat events in the MLS-only first release. Run the Gradle commands in
# docs/qa/rich-notifications-release-checklist.md on a real toolchain as well.
set -euo pipefail

cd "$(dirname "$0")/.."
python3 - <<'PY'
from __future__ import annotations

import pathlib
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
check("payload.type != PushPayload.TYPE_MESSAGE || payload.isMention" in enricher,
      "the enricher must skip non-message and mention pushes")
check("payload.isMls || payload.isGroup) return payload" in enricher,
      "the legacy sealed resolver must skip MLS and plaintext group pushes")
check("safe.mlsRecipientId != recipientId" in enricher and "safe.deliveryOrder ?: return null" in enricher and
      "resolver.open(ConversationId(chat), MessageId(message), UserId(recipientId), order)" in enricher,
      "MLS previews must use the owner- and delivery-order-bound local resolver")
check(service.index("payload.genericMls(") < service.index("PushPreviewEnricher.openMls(") <
      service.index("AppNotifications.show("),
      "MLS display fields must be sanitized before a local open and the first notification post")
check(re.search(r"log\.[a-z]+ \{[^}]*\$opened", enricher) is None,
      "the enricher must not log the opened text")
check("fun withPreview(text: String): PushPayload" in payload,
      "PushPayload.withPreview() is missing")
check("KEY_PREVIEW" in payload, "the preview key must be a named constant")

# --- 6. No forbidden Kotlin patterns in the new sources ----------------------------
for path in new_kotlin:
    source = text(path)
    check("!!" not in source, f"{path}: no !! is allowed")
    check("println(" not in source, f"{path}: logging goes through Kermit, never println")
    check("catch (error: CancellationException)" not in source,
          f"{path}: never swallow CancellationException")

# --- 7. Server stays generic and phase 2 stays out of phase 1 ----------------------
content = text(CONTENT_TS)
apns = text(APNS_TS)
send_push = text(SEND_PUSH)
mls_push = text("supabase/functions/send-push/mls.ts")
check("const MAX_PREVIEW_LENGTH = 140" in content, "the server preview bound changed")
check("MAX_PREVIEW_LENGTH = 140" in preview, "the device preview bound no longer matches the server")
check("if (message.is_encrypted) return null" in content,
      "the retained legacy content helper must keep refusing sealed attachments")
check("ignoreLegacyChatPushEvent(event)" in send_push and 'case "mls_message"' in send_push,
      "first-release Edge must reject legacy chat events and route MLS separately")
check('select: "id,conversation_id,sender_id,client_id,created_at,delivery_order"' in send_push and
      "if (isSilentMlsAction(message.client_id))" in send_push,
      "MLS Edge must read only routing metadata and suppress persisted silent actions")
check('body: "New message"' in mls_push and 'preview: "New message"' in mls_push,
      "MLS provider fallback must remain generic without technical or plaintext content")
check("mutable-content" not in apns,
      "phase 2 (iOS NSE) must not land in the phase-1 server source")
check("mutable-content" not in send_push,
      "phase 2 (iOS NSE) must not land in the phase-1 server source")

# --- 8. Reproducible deployment and documentation ---------------------------------
bundle = text(BUNDLE_SCRIPT)
adr = text(ADR)
qa = text(QA)
check('ESBUILD_VERSION="0.28.2"' in bundle, "the bundle script must pin esbuild")
check("--bundle --format=esm --platform=neutral --target=es2022 --minify" in bundle,
      "the bundle flags drifted from the deployed build")
check("version **14**" in adr, "the ADR does not record the deployed function version")
check("Phase 2" in adr and "separate" in adr, "the ADR must keep iOS NSE in a separate phase")
check("adb logcat" in qa and "previews off" in qa, "the QA checklist is incomplete")
check("@Test" in text(TEST), "there are no unit tests for the resolver")
check("@Test" in text(REPOSITORY_TEST), "there are no unit tests for the fresh preference answer")

print(f"{checks} checks, {len(failures)} failure(s)")
for failure in failures:
    print(f"  FAIL: {failure}")
sys.exit(1 if failures else 0)
PY
