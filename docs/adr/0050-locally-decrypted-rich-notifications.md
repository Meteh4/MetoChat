# ADR 0050: Locally decrypted rich push notifications (Android and iOS)

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- Status: Accepted — Android text/photo path and iOS NSE implementation added; iOS signing,
  Xcode compilation and live APNs/photo verification remain **unverified** (manual gate).
- Date: 2026-10-27
- Platforms: Android, iOS (NSE), Desktop (already local, unchanged)
- Related: ADR 0013 (notifications), ADR 0023 (conversation notifications), ADR 0040 (mentions),
  ADR 0042 (desktop OS notifications), ADR 0048 (E2EE), ADR 0049 (widgets),
  R-OFF-1, R-LANG-3, R-NAV-13, section 17 (privacy)

The phase-1 narrative in §§1–11 records the earlier Android decision; **§13 supersedes its
iOS-deferral, no-photo and unchanged-server statements.** The 2026-10-27 deploy history is not a
claim that the new APNs wire is live.

> **Scope notice (2026-11-08):** ADR 0080 supersedes this ADR **for the new MLS suite only**. New-suite remote payloads and background rendering are generic; the locally decrypted rich previews described here remain the legacy behaviour until P09 retirement. This ADR's historical acceptance is unchanged, and its photo/preview evidence is not validation of the new protocol. See ADR 0080 §1 for the OS notification-storage evidence (CVE-2026-28950) behind that boundary.

## 1. Context

Since ADR 0048, a new direct conversation is end-to-end encrypted. Its row has `body = NULL`;
only `ciphertext`, `nonce` and `sender_key_id` reach Supabase. `send-push` therefore cannot put the
message text into an OS notification, and ADR 0048 §2.6 makes that explicit: the server sends a
generic line ("New message", "Photo", "Voice message", …) and attaches **no picture**, because the
object behind `storage_path` is ciphertext too. That is correct — but it is a poor notification.

The two obvious ways to fix it are both wrong:

1. **Decrypt on the server.** It would need the recipient's identity private key, which never
   leaves the device. This destroys the "server never sees plaintext" property of ADR 0048.
2. **Put the plaintext in the push payload.** The sender's app would have to send it to the Edge
   Function, which is the same leak with an extra network hop. It also makes FCM/APNs a permanent
   plaintext store for every message.

There is a third option. Android pushes are already **data-only** (`_shared/fcm.ts` builds
`message.data`, never a `notification` block), so `MetoFirebaseMessagingService` — not Firebase —
builds the OS notification (ADR 0023). The device that receives the push also holds the identity
key and the offline Room cache. It can open the ciphertext itself and replace one line of the
notification, with the server learning nothing new.

The user asked for this in two explicit steps: first redeploy `send-push` from the current source
and align the live version (§6), then prepare this ADR and the implementation, **Android first**,
with the iOS Notification Service Extension as a **separate** phase.

## 2. Decision

Leave the server exactly as it is. Add a device-side "open the pushed message" step that runs
before the Android notification is posted, behind a short, hard timeout. Every failure falls back
to the generic wording that is already deployed, so this change can only ever make a notification
*more* informative; it can never drop one.

Two phases:

- **Phase 1 (this change, Android).** `RichPushPreview` (a `core:domain` port) is resolved by
  `OfflineFirstRichPushPreview` in `core:data` and called by `PushPreviewEnricher` in `androidApp`.
- **Phase 2 (separate change, iOS).** A Notification Service Extension plus `mutable-content: 1`
  in the APNs alert payload, an App Group and shared Keychain access. Nothing of phase 2 is built
  here; §7 is its design and its prerequisites.

Desktop needs no change: `RealtimeInAppNotificationCenter` already opens sealed rows locally
through `SealedPreviewOpener` (ADR 0048 §2.10) before it announces anything (ADR 0042).

## 3. Scope and non-goals

- No server-side decryption, no plaintext in the FCM/APNs payload, no new Edge Function secret.
- No change to `send-push`'s SQL, triggers, preference/mute/mention decisions, badge counts,
  channels, shortcuts, deep links, read receipts or the two-phase avatar/picture enrichment.
- No pictures for sealed rows. A sealed photo's file is encrypted; showing it would mean
  downloading and decrypting media inside the FCM window, which is a different, larger change.
- Group/mention E2EE is now handled by the same resolver; it verifies the signed group epoch
  using the normal timeline decryption path (ADR 0057). A failed verification stays generic.
- Widget E2EE previews are covered separately by the 2026-11-05 addendum in ADR 0049;
  they are AES-GCM encrypted on disk, unlike notification text, which is never persisted.
- No iOS NSE target, no `mutable-content` header, no App Group entitlement in this change.

## 4. Phase 1 — Android, step by step

1. **Receive.** `MetoFirebaseMessagingService.onMessageReceived` already drops foreground pushes,
   silent `conversation_read` pushes and pushes for the chat on screen. Everything else reaches
   `runBlocking { AppNotifications.show(...) }`.
2. **Enrich first.** `PushPreviewEnricher.enrich(payload)` runs before `AppNotifications.show`, so
   the quick post and the silent avatar/picture re-post carry **the same line**; the
   `MessagingStyle` de-duplication by message id keeps one row in the thread.
   It considers `type == "message"` **or** `type == "mention"`, including encrypted groups.
   `conversation_read`, friend requests and group invitations are returned untouched. A mention
   keeps its own channel and prefix; after local opening both its thread line and summary use
   the decrypted text.
3. **Wait for the account.** `AndroidPushSession.awaitOwner(3 s)` — the identity key, Room and a
   usable access token all belong to the signed-in user. A push-only process is still restoring
   its session; waiting is what makes the first read correct.
4. **Resolve.** `RichPushPreview.open(conversationId, messageId)` in `core:data`:
   - `LocalDataOwner.userId` must be known;
   - `PushMessageAccess.stored(messageId)` reads the row from Room **first**. A cached plaintext row
     (or a row of another conversation) ends the attempt immediately, so a normal plaintext push
     pays only one local read — the server's own preview is already the real text;
   - `NotificationRepository.confirmedPreferences()` must then return a **current server answer**
     with `previewEnabled == true`. A process a push just started would otherwise read the in-memory
     `NotificationPreferences.Default` (everything on) before its first refresh, and a long-running
     process could hold a value changed on another device hours ago. `OfflineFirstNotificationRepository`
     therefore fetches the preference row again here (one small REST call, also refreshing the
     settings mirror) instead of trusting the cache. The read has a 2 s budget; offline, a
     failed request, a failed mapping or a timeout means **off**;
   - if the row was not cached, `sync(...)` briefly collects
     `MessageRepository.observeMessages(conversationId)`. That is the ordinary keyset pager: it
     refreshes the newest page on subscription and writes it in one transaction (R-OFF-1).
     `firstOrNull` cancels the subscription as soon as one emission contains the pushed id, so no
     pager watcher or Realtime channel is left behind. The whole wait is capped at 3 s; offline it
     is skipped entirely;
   - the resulting row's `conversationId` must equal the one in the push — a row of another chat is
     refused before any decryption — and it must be `MessageContent.Encrypted`;
   - `DecryptMessageUseCase` opens the row: `CryptoPlatform.decryptSession` with the conversation's
     pinned peer keys for direct chats, or the pinned epoch key plus independent sender signature
     for groups, then `SealedContent.open` with the envelope's conversation **and client id**
     binding. This is the exact path the chat timeline uses — no new crypto or trust decision;
   - `MessageContent.previewText()` (extracted from `SealedPreviews.kt` into
     `MessagePreviewText.kt`, shared with the chat list) yields the body, a caption or a place
     name. Whitespace is collapsed, and the result is capped at **140 characters with an
     ellipsis**, the same bound as `_shared/content.ts` `MAX_PREVIEW_LENGTH`. Kinds with no text
     (a captionless image, a voice note, a sticker, a poll, a deleted row) keep the server's kind
     wording.
5. **Replace only the text.** `PushPayload.withPreview(text)` returns a copy of the in-memory FCM
   map; `ConversationNotifications.post` uses `payload.preview` for its chat line and the
   `MessagingStyle.Message`; a locally opened mention also updates its visible summary. The FCM
   payload, badge, deep link and extras are unchanged. `PushPreviewEnricher` has a **total 8 s**
   budget (including the owner wait); on any miss the original payload is posted.

`PushMessageAccess` is deliberately narrow: a process FCM started has no screen, so it may read
Room, request one normal refresh and open one row — never send, edit, delete or react.

### 4.1 Files

| File | Role |
|---|---|
| `core/domain/.../notification/RichPushPreview.kt` | the port, common |
| `core/domain/.../notification/repository/NotificationRepository.kt` | `confirmedPreferences()` — a fresh server answer (default keeps fakes working) |
| `core/data/.../notification/OfflineFirstNotificationRepository.kt` | fetches that answer instead of trusting the in-memory mirror |
| `core/data/.../notification/PushMessageAccess.kt` | narrow read-only port, data-internal |
| `core/data/.../notification/OfflineFirstPushMessageAccess.kt` | Room → pager → `DecryptMessageUseCase` |
| `core/data/.../notification/OfflineFirstRichPushPreview.kt` | preference, conversation and length policy |
| `core/data/.../message/MessagePreviewText.kt` | one-line text mapping shared with the chat list |
| `core/data/.../di/DataModule.kt` | Koin bindings (lazy; a push resolves them on demand) |
| `androidApp/.../push/PushPreviewEnricher.kt` | session wait, timeout, FCM glue |
| `androidApp/.../push/PushPayload.kt` | `withPreview` (in-memory copy only) |
| `androidApp/.../push/MetoFirebaseMessagingService.kt` | enrich before the first post |
| `core/data/src/commonTest/.../OfflineFirstRichPushPreviewTest.kt` | 14 policy/crypto tests for the resolver |
| `core/data/src/commonTest/.../OfflineFirstNotificationRepositoryTest.kt` | 5 tests for the fresh preference answer |

## 5. Privacy and security invariants

- **R-PUSH-1.** Plaintext never goes to the server. No new RPC, no new Edge Function field, no
  analytics event and no log line contains the opened text. The only place it exists is the
  `String` returned to the notification poster.
- **R-PUSH-2.** Plaintext is never persisted. It is not written back to Room, to a file, to a
  `PendingIntent` extra, to a shortcut or to an app-owned `Bundle`; the OS notification itself
  displays the text while present. Sign-out and dismissal keep the existing
  `PushHousekeeping` / `ConversationNotifications.cancelAll` behaviour.
- **R-PUSH-3.** `preview_enabled` is honoured **twice**: the server builds a generic push when it
  is off, and the device refuses to replace that line unless the preference was **confirmed by the
  server in this process**. Unconfirmed defaults, failures and timeouts all mean off.
- **R-PUSH-4.** The row is trusted the way the chat trusts it: pinned peer keys, the v2 envelope's
  conversation/client-id binding, and a `conversationId` check against the push. A tampered or
  moved row cannot inject text into another chat's notification.
- **R-PUSH-5.** Timeouts are hard and every failure is a **fallback, not an error**: unsigned-in,
  offline, Koin missing, stale preference, missing row, sync timeout, wrong key, corrupt
  ciphertext, unsupported kind. No `!!`, no `println`, no swallowed `CancellationException`;
  Kermit logs carry no PII.
- **R-PUSH-6.** Every `send-push` redeploy goes through `scripts/bundle-send-push.sh` (pinned
  esbuild, recorded hashes), and the live version plus its E2EE markers are verified afterwards.
  iOS `mutable-content` and the NSE target belong to phase 2, never to an Android change.

The lock-screen visibility of the resulting text is still the user's OS + in-app
"show previews" choice; the app does not add a second, weaker gate.

## 6. Deploying `send-push` (the first requested step)

The live function was `send-push` **v13**, ACTIVE, `verify_jwt = false`, last updated
2026-10-26 11:46 UTC (14:46 TR). Its body was already E2EE-aware, but it had been minified by an
older esbuild (it still spelled `50*60` and `10*60*1e3` where the current toolchain writes `3e3`
and `600*1e3`), so "current source" and "live body" were not the same bytes.

- 2026-10-27, 02:01 TR (2026-10-26 23:01 UTC): `send-push` redeployed from
  `supabase/functions/send-push/index.ts` and everything it imports. Live version **14**,
  `updated_at = 1793055700030`, still ACTIVE and `verify_jwt = false`.
- Built with `esbuild 0.28.2`, `--bundle --format=esm --platform=neutral --target=es2022 --minify`.
  Raw bundle: 17 491 bytes, `sha256 841869795b30924561b5e75aef125056b5872929c165473a9f0fcaabc0a4f2d1`.
  Deployed body (the same bundle with string delimiters normalised to single quotes, §4):
  17 491 bytes, `sha256 41edcf320803f8ebba03c802a3e35d87c96237b5d294d3b916612ca03c32fad9`.
- `scripts/bundle-send-push.sh` reproduces both files and their hashes from the current source;
  it fails loudly if a future bundle contains an apostrophe and the normalisation would stop being
  lossless. It does **not** deploy by itself.
- Verification: `GET /functions/v1/send-push` answers `{"error":"Method not allowed"}` (the
  deployed module boots), `list_edge_functions` reports v14, and `get_edge_function` shows the
  E2EE markers (`is_encrypted` in the `messages` select, `loadFirstAttachment` returning `null`
  for a sealed row) and **no** `mutable-content`.

No SQL, trigger, Vault value or function secret was changed by this redeploy. `PUSH_WEBHOOK_SECRET`
and `FCM_SERVICE_ACCOUNT` are still present; the `APNS_*` secrets are still **absent**, which is
one of the reasons phase 2 is a separate piece of work.

## 7. Original phase-2 proposal (historical; implemented differently in §13)

iOS APNs alert pushes currently carry `aps.alert` built by the server, so the generic line is
shown by the OS before the app is launched. To replace it, iOS needs an extension, not a code path
in the app:

1. **Server prerequisite.** `_shared/apns.ts` must add `"mutable-content": 1` to `aps` for
   **message/mention alert pushes only** (never for silent `conversation_read` pushes), and
   `send-push` must be redeployed. This is deliberately **not** in the phase-1 change: it would
   alter the APNs wire format and needs its own round of device testing.
2. **New target** `iosApp/NotificationServiceExtension/` with a `UNNotificationServiceExtension`
   subclass, `Info.plist` (`NSExtensionPointIdentifier =
   com.apple.usernotifications.service`), the same deployment target as the app, and the target
   added to `project.pbxproj` and embedded in the app.
3. **Shared storage.** An App Group for the offline cache snapshot and a **shared Keychain access
   group** for the identity / peer keys. The extension has ~30 s and no UI; it must read the
   ciphertext from a small, purpose-built snapshot (like `WidgetContract` in ADR 0049) rather
   than opening the full Room/SQLite database from a second process. Never copy the private key
   into the App Group container.
4. **Reuse, don't reimplement.** The common `RichPushPreview` port can back a Kotlin/Native
   function exposed to Swift through `PushBridge`; the extension calls it, and calls
   `contentHandler(bestAttemptContent)` with the original content on any failure or timeout.
   `mutable-content` pushes that the extension cannot service must still display something.
5. **Prerequisites before any of this is testable:** the four `APNS_*` secrets, an iOS device token
   in `device_tokens`, the APNs entitlement, and a real Xcode build. None is present on the live
   project today. A real iOS build is still unverified for the widget work too (ADR 0049 §9).

Phase 2 gets its own ADR addendum, its own `docs/qa` checklist and its own commit; merging it into
this Android change would make a partially working iOS surface look finished.

## 8. Alternatives considered

| Option | Why not |
|---|---|
| Decrypt in `send-push` | Needs the device private key on the server; breaks ADR 0048's core property. |
| Sender puts plaintext in the push request | The Edge Function would see and log every message; FCM/APNs would hold it too. |
| Use FCM's `notification` block with the real text | Same leak, and Firebase would post the notification instead of the app (ADR 0023). |
| Post the generic notification, then replace it from a WorkManager job | Two visible posts, a second chance to lose the notification, and a background worker that still needs the same decryption. FCM already gives us a short synchronous window. |
| Always keep the generic wording | Safe but a poor experience; the user explicitly asked for rich notifications. |
| Decrypt on iOS in the app process | The OS has already displayed `aps.alert` by then; only an NSE can change it. |

## 9. Behaviour matrix

| Situation | OS notification |
|---|---|
| Plaintext direct/group message, previews on | server text (unchanged) |
| Sealed message, row in Room, key pinned, previews on | **opened text**, capped at 140 chars |
| Sealed message, row not in Room yet, online | one normal newest-page refresh, then opened text |
| Sealed message, offline / sync timeout | "New message" / kind wording |
| Sealed image with a caption | the caption; no picture |
| Sealed image without a caption, voice note, sticker, poll | "Photo", "Voice message", … (server wording) |
| `preview_enabled = false` or preference unconfirmed/failed | generic wording, no decryption attempted |
| Wrong/replaced peer key, corrupt envelope, other chat's row | generic wording |
| Signed group message / mention with valid epoch signature and previews on | locally opened text; mention retains its prefix/channel |
| Group message with invalid signature or missing epoch key | generic wording |
| Friend request, group invitation, `conversation_read` | unchanged |
| iOS / Desktop | unchanged by this phase (Desktop already local) |

## 10. Verification

Static (no JDK/Gradle/Xcode in this environment):

```bash
scripts/verify-rich-push.sh
git diff --check
```

Real toolchain (see `docs/qa/rich-notifications-release-checklist.md`):

```bash
./gradlew :core:data:allTests :core:domain:allTests :shared:allTests
./gradlew :androidApp:assembleDebug :desktopApp:classes
adb logcat -s PushService PushPreview RichPushPreview PushMessageAccess
```

Then a two-device E2EE send/receive test with the app killed, previews on/off, a muted chat, an
edited message, a replaced peer key and airplane mode; confirm the generic wording appears in every
fallback case and that no plaintext appears in `adb logcat`, in the Room database or in a
notification dump (`adb shell dumpsys notification --noredact`).

## 11. Consequences and open items

- A push-only process may now do one Room read plus (rarely) one pager refresh before posting.
  The added FCM time is bounded by 8 s; the fast path is a local read. It also spends up to 2 s
  on one small preferences RPC, which is what makes the "previews off" choice authoritative even
  when it was made on another device minutes earlier. An E2EE rich preview therefore needs a
  working connection — acceptable, because the message row itself may need one too.
- `NotificationRepository.confirmedPreferences()` has a default implementation, so existing fakes
  and other callers are unchanged; only the offline-first repository overrides it.
- The 140-character cap and the "no text for kinds without one" rule mean the notification can
  still be less informative than the chat bubble. That is intentional: the panel is not a media
  surface.
- `send-push` v14 is the version this ADR was written against. A future server change must keep
  the generic sealed-row behaviour and re-run `scripts/bundle-send-push.sh`.
- A cold-start **plaintext direct** push whose row is not in Room still costs a preference request
  and one pager refresh before it falls back. `send-push` already selects `is_encrypted`; putting
  that boolean in the FCM/APNs data map (metadata, not content) would let the client skip those
  two steps with certainty. It needs its own redeploy and is deliberately a follow-up, not part of
  this phase.
- Open: sealed **media** in the notification panel; iOS NSE (§7); a security sign-off of the shared
  `previewText` surface by the security-architect and security-appsec-engineer before this reaches
  `main`.

## 12. 2026-11-05 rollout note: Android and iOS

The sections above describing plaintext groups and skipping mentions are superseded by the
updated Android steps. A fresh installation asks for notification permission on its first
signed-in screen (Android and iOS); an allowed answer triggers the existing device registration.
It is recorded per installation so a refusal never becomes a login loop; Profile offers the
manual Settings path. This addresses a previously observed Android account with no registered
`device_tokens` row, but actual delivery still requires testing on that phone.

**iOS foreground:** the app's existing in-app banner opens E2EE previews locally while visible.
**iOS background/lock screen (at the time of this rollout note):** APNs alert still contained
server-generic text. WidgetKit's
widget-only shared key cannot decrypt a newly received E2EE ciphertext; supplying a plaintext
APNs payload or copying the Room private identity to an App Group file would violate R-PUSH-1/2.
The 2026-11-05 implementation in §13 adds the NSE and the ciphertext APNs wire; Xcode/APNs
verification remains a prerequisite before claiming a working iOS background notification.

The historic live-function version and missing-APNs-secret figures in §6 were observations from
2026-10-27, not current status. The §13 change alters the APNs payload **in source** but does not
deploy `send-push`; the new wire requires a separate manual deploy.

## 13. 2026-11-05: sealed photos and iOS NSE (supersedes phase-1 limitations)

The user chose the full secure path: an E2EE photo as well as text should reach the OS panel
without giving Supabase, Firebase or APNs any plaintext or media key. The phased design in §§2–7
was a release boundary, **not** an acceptable permanent limit. No CI/CD, migration or plaintext
fallback is added by this change.

**Android.** `RichPushPreview.openRich` returns text plus a `MediaSource.Remote` *only* after the
normal timeline decryption has authenticated the sender, the v2 conversation/client-id binding
and the image's sealed `FileKey`. The image must be at most 5 MiB; the Android enrichment carries
that source **in memory**, not in the FCM data map. `NotificationMedia` reads and decrypts the
private object's ciphertext through the existing media use case, creates a small panel image and
keeps its notification cache under the existing sign-out cleanup. A missing key, wrong sender,
wrong conversation, disabled preference or oversize image stays generic/no image.

**APNs.** `send-push` still creates the generic title/body and unchanged routing data. For an
E2EE message/mention *only when the recipient's server preference permits previews*, it adds
`sealed_message` with the recipient id, client id, ciphertext, nonce, sender key id, optional
group signature and epoch. It never adds a media key, bearer token or plaintext; FCM does not get
the ciphertext envelope. `_shared/apns.ts` adds `mutable-content: 1` for message/mention alerts,
not for silent/read/social pushes. If the complete APNs JSON would exceed **4096 bytes**, the
sealed envelope is omitted and the original generic alert survives. The Node APNs payload tests
are transport tests, not a device test. The new Edge Function **is not deployed by a git push**:
manual `send-push` deployment and APNs environment/topic verification are release steps. No SQL
migration is needed for this change. The 2026-11-05 offline esbuild 0.28.2 bundle built from this
source had raw SHA-256 `caaf83eb3489a55b206104161a15beac7fff448146161ff7feff0640da8afff8`
(deploy-body SHA-256 `e03b63e1414da64aee66fb41d880825d74129c91020c1fb555c47e43ec90654e`);
**these are build hashes, not evidence of a live deploy**.

**iOS keys and trust.** The app publishes a max-256-KiB, account-bound snapshot into the
*separate* `$(AppIdentifierPrefix)com.metoly.metochat.notifications` Keychain access group. Only
the app and Notification Service Extension have that entitlement; WidgetKit and ShareExtension do
not. The snapshot contains the local E2EE identity, peer/group pins, rejection records, already
opened group epoch **encryption** keys + **public** signing keys, and an access token for the
private bucket/preference check. Group signing **private** keys are removed. It is not in the
App Group filesystem or widget snapshot. Keychain accessibility is
`AfterFirstUnlockThisDeviceOnly`: rich previews are unavailable before first unlock after reboot,
and the setting deliberately allows them on a locked screen thereafter. LocalDataOwner erases the
account's database on sign-out/switch; the publisher invalidates the shared Keychain snapshot on
owner/preference/key changes and requires a freshly server-confirmed `preview_enabled` before
republishing. Missing entitlements, oversized snapshots and failed updates never create a less
secure fallback. Users must understand that enabling lock-screen previews exposes the message
to whoever can view their unlocked-notification policy.

**iOS alert opening.** The NSE first fetches `notification_preferences.preview_enabled` for the
snapshot's user with RLS (HTTPS + bearer token, no redirects, 3 s budget). This recheck matters
if another device disabled previews since the app last ran; offline/expired auth/missing row means
*generic*. It then checks the recipient, sender, direct/group role and locally pinned key; direct
rows use the existing P-256 ECDH + HKDF + AES-GCM header/self-copy wire, group rows require a
locally authenticated epoch sender key and valid P-256 DER signature. Explicitly rejected safety
numbers and key substitutions fail closed. Only v2 `SealedContent` whose **authenticated**
conversation and client id match the APNs routing becomes visible. An unseen group epoch whose
key is not already pinned/locally cached remains generic until the app opens it; NSE never
accepts a server-provided replacement key. There is no assertion that a matching safety number
proves the peer's real-world identity; independent QR comparison remains optional for first
contact and required after a detected change.

**iOS photo.** The image source is parsed *inside the authenticated v2 content*, not from an
untrusted `attachment_path`; its sealed file key stays in the Keychain/extension process. The
extension fetches a file capped at 5 MiB of plaintext plus per-chunk authentication tags
from authenticated `chat-media` (no redirects, 8 s timeout), verifies each AES-GCM chunk and
the authenticated plaintext length, then
creates a bounded JPEG `UNNotificationAttachment`. The original plaintext photo is never written
to a file/App Group/cache; only the small JPEG for the OS panel is temporary. If decryption,
server preference check, photo fetch, Keychain read or NSE time budget fails, the original
generic APNs alert is delivered exactly once, with no partial caption. The app's in-foreground
banner and both widgets remain on their existing local E2EE paths. Native-only NSE wording uses
English Swift literals (same native-only exception as WidgetKit in R-LANG-3).

**Release gate.** Manual `xcodebuild` for app/NSE/widget with valid development or distribution
provisioning, capability-matched APNs credentials, and real-device lock-screen tests (including
negative key/preference/photo cases) are still required. The Linux workspace cannot compile
Kotlin/Swift or contact APNs. See `docs/qa/rich-notifications-release-checklist.md`; do not mark
this gate passed based on static checks.
