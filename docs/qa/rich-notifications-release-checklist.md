# Release checklist — locally decrypted rich push notifications (ADR 0050, phase 1)

Date: 2026-10-27 · Platforms: Android (phase 1). iOS NSE is phase 2 and is **not** covered here.

This checklist is for a real toolchain and two physical devices. `scripts/verify-rich-push.sh`
only performs static checks; it does not compile Kotlin, build Android or send a push.

## 0. Server state (must be true before the device tests)

- [ ] `send-push` is ACTIVE, `verify_jwt = false`, and its version is **14 or newer**.
- [ ] `GET https://<project>.supabase.co/functions/v1/send-push` answers
      `{"error":"Method not allowed"}` — the deployed module boots.
- [ ] `scripts/bundle-send-push.sh` run from this commit prints the same bundle SHA-256 recorded in
      ADR 0050 §6 (or a newer one, documented in the ADR).
- [ ] Vault has `notification_push_url` / `notification_push_secret`; function secrets include
      `PUSH_WEBHOOK_SECRET` and `FCM_SERVICE_ACCOUNT`. No `APNS_*` secrets are required for phase 1.
- [ ] The four notification/read triggers are enabled; `net._http_response` shows 200 for a test
      message.

## 1. Build and unit tests

- [ ] `./gradlew :core:data:allTests :core:domain:allTests :shared:allTests` — green.
- [ ] `./gradlew :androidApp:assembleDebug :desktopApp:classes` — green.
- [ ] `scripts/verify-rich-push.sh` — 0 failures.
- [ ] `git diff --check` — clean.
- [ ] `adb logcat -s PushService PushPreview RichPushPreview PushMessageAccess` is attached during
      every device test below; **no message text, conversation id or message id appears in it**.

## 2. Happy path (two devices, E2EE direct chat)

- [ ] Both devices signed in, the receiving app **force-stopped** (a real push-only process).
- [ ] Send a short text. The notification shows the exact text, not "New message".
- [ ] Send a text longer than 140 characters. The notification is one line, ends with an ellipsis,
      and is at most 140 characters.
- [ ] Send text containing newlines/tabs. The notification is a single collapsed line.
- [ ] Send an image **with a caption**. The caption appears; no picture is attached.
- [ ] Send an image **without a caption**. "Photo" appears; no picture is attached.
- [ ] Send a voice note / sticker / poll. The server's kind wording appears.
- [ ] Tap the notification. The correct chat opens; the message is there and readable.
- [ ] Reply from the panel. The reply joins the thread, is sent, and the read receipt is reported.
- [ ] "Mark as read" dismisses the notification and the badge updates.
- [ ] A second message to the same chat joins the thread; no duplicate line for the first message.

## 3. Fallbacks (each must show the generic/kind wording, never an error)

- [ ] Notification settings → **previews off** on the receiving device, then send a text:
      "New message" appears. Turn previews back on: the next push shows its text.
- [ ] Turn **previews off on another signed-in device** for the receiving account, force-stop the
      receiving app, then send an E2EE text: the generic wording appears. The freshly started
      process must not use its unconfirmed "everything on" default (R-PUSH-3).
- [ ] Airplane mode on the receiver, send a text, restore the network after the push: the older
      generic notification is not silently rewritten with wrong text.
- [ ] Mute the chat (1 hour): no message notification arrives; a group mention in a muted chat
      still arrives with its own wording (ADR 0040).
- [ ] Ring the sender's key on another installation (peer key changed, not yet accepted): the
      generic wording appears and `logcat` reports only the typed `MessageError`.
- [ ] Sign out on the receiver and send: nothing crashes, nothing of the old account is displayed.
- [ ] Kill Koin's process path: launch the app from a fresh install, force-stop, send immediately —
      the owner wait either succeeds or falls back within 8 s; the notification is never lost.

## 4. Privacy / persistence

- [ ] `adb shell dumpsys notification --noredact` shows the text only while the notification is
      present; after dismissal it is gone from the panel.
- [ ] Inspect the Room database (`messages.content`) before and after a rich notification: the
      stored content is still `Encrypted(ciphertext, nonce, senderKeyId)`. No plaintext column was
      written.
- [ ] No plaintext in `SharedPreferences`, widget `snapshot.json` **on disk** (AES-GCM envelope),
      `NotificationImages` cache or `adb logcat`. Opened notification text must not enter the
      widget via the push path; only the app's separate, confirmed widget publisher can write it.
- [ ] Sign-out clears the panel, shortcuts and cached pictures (`PushHousekeeping`) as before.

## 5. Unchanged surfaces (regression)

- [ ] A plaintext legacy direct chat still shows its real text from the server.
- [ ] A signed group E2EE message and a mention with a valid epoch sender signature show the
      locally opened text; a forged signature, wrong client id or missing epoch key keeps generic
      wording. The mention's thread line **and** summary both show the opened text and retain its
      own channel. A friend request and a group invitation remain unchanged.
- [ ] A silent `conversation_read` push removes the chat's notification on this device.
- [ ] Desktop in-app banner / tray notification still shows the locally opened preview
      (ADR 0042 / ADR 0048 §2.10).
- [ ] Both widgets show authenticated E2EE previews only in device-encrypted snapshots when
      the fresh server preview preference allows them (ADR 0049); otherwise generic wording.

## 6. iOS background/lock-screen gate — do **not** tick for this release

- [ ] `mutable-content: 1` added to APNs message/mention alert payloads and redeployed.
- [ ] `APNS_KEY_P8`, `APNS_KEY_ID`, `APNS_TEAM_ID`, `APNS_BUNDLE_ID` secrets set.
- [ ] `iosApp/NotificationServiceExtension` target builds in Xcode, embedded and signed.
- [ ] Extension trust/key access verified on a real device; the E2EE private identity never
      appears in an App Group file. The widget-only Keychain key cannot open new ciphertext.
- [ ] A failed/timed-out NSE call still displays the original generic content.
- [ ] Real iOS build (`xcodebuild`) and the widget Xcode build (ADR 0049 §9) both succeed.

## 7. Login permission regression (Android and iOS)

- [ ] Fresh install: no permission dialog on the login screen; after successful sign-in the OS
      dialog appears exactly once. Allow it: the existing APNs/FCM registration creates a token
      for this installation and push delivery works. Deny it: no automatic prompt on next login.
- [ ] A manual request in Profile counts toward that one-time attempt; OS Settings can still be
      opened after a denial. Confirm `device_tokens` separately for Android and iOS.
