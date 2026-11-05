# Release checklist — locally decrypted rich push notifications (ADR 0050)

Date: 2026-11-05 · Platforms: Android and iOS (Notification Service Extension).

This checklist is for a real toolchain and devices. The static script and Node APNs tests **do
not** compile Kotlin/Swift or exercise physical APNs. No CI/CD was added. The iPhone/APNs items
are manual gates and remain unchecked until somebody with Apple signing and a device runs them.

## 0. Server state (must be true before the device tests)

- [ ] `send-push` is ACTIVE, `verify_jwt = false`, and its deployed source includes the **new**
      `sealed_message`/`mutable-content` wire (v14 was a previous release, not this one). A git
      push does **not** deploy an Edge Function: run `scripts/bundle-send-push.sh`, manually
      deploy `send-push` (for example `supabase functions deploy send-push`) and verify the active
      function/version afterward. No new SQL migration or `supabase db push` is needed here.
- [ ] `GET https://<project>.supabase.co/functions/v1/send-push` answers
      `{"error":"Method not allowed"}` — the deployed module boots.
- [ ] `scripts/bundle-send-push.sh` run from the release commit prints a recorded bundle SHA-256;
      confirm the live version contains that exact source. ADR 0050 §6 hashes describe the *old*
      v14 deploy and are not evidence that the new APNs envelope is live.
- [ ] Vault has `notification_push_url` / `notification_push_secret`; function secrets include
      `PUSH_WEBHOOK_SECRET`, `FCM_SERVICE_ACCOUNT` and the four existing `APNS_*` values for iOS.
      Set `APNS_ENVIRONMENT` to match the app entitlement and `APNS_BUNDLE_ID` to
      `com.metoly.metochat` (not a team-prefixed bundle ID).
- [ ] The four notification/read triggers are enabled; `net._http_response` shows 200 for a test
      message.

## 1. Build and unit tests

- [ ] `./gradlew :core:data:allTests :core:domain:allTests :shared:allTests` — green.
- [ ] `./gradlew :androidApp:assembleDebug :desktopApp:classes` — green.
- [ ] `scripts/verify-rich-push.sh` — 0 failures.
- [ ] `node --experimental-strip-types --test scripts/tests/ios-apns-wire.test.mjs` — green.
- [ ] `git diff --check` — clean.
- [ ] `adb logcat -s PushService PushPreview RichPushPreview PushMessageAccess` is attached during
      every device test below; **no message text, conversation id or message id appears in it**.

## 2. Happy path (two devices, E2EE direct chat)

- [ ] Both devices signed in, the receiving app **force-stopped** (a real push-only process).
- [ ] Send a short text. The notification shows the exact text, not "New message".
- [ ] Send a text longer than 140 characters. The notification is one line, ends with an ellipsis,
      and is at most 140 characters.
- [ ] Send text containing newlines/tabs. The notification is a single collapsed line.
- [ ] Send an E2EE image **with a caption**. The caption and the actual image appear in the
      expanded notification; the FCM data contains **no file key**.
- [ ] Send an E2EE image **without a caption**. "Photo" and the actual image appear in the
      expanded notification. More than 5 MiB / missing key / wrong chat => no image.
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

## 6. iOS background/lock-screen gate (manual; NOT yet verified)

- [ ] On a Mac, configure the existing Apple team/provisioning locally for the app,
      `NotificationServiceExtension`, ShareExtension and WidgetExtension; confirm the *same*
      `$(AppIdentifierPrefix)com.metoly.metochat.notifications` Keychain group is signed into
      the app and NSE, but **not** WidgetKit/ShareExtension. Keep the App Group
      `group.com.metoly.metochat.Metochat` and bundle ID `com.metoly.metochat` unchanged. No
      development-device UDID or physical iPhone is requested from this workspace.
- [ ] `xcodebuild` manually builds app + embedded NSE + widget using real provisioning, in both
      APNs sandbox (Debug) and production (Release/TestFlight) configurations as appropriate.
      Verify the app's `aps-environment` and signed Keychain groups with `codesign -d --entitlements`
      on the built products; an entitlement XML file alone is not proof of provisioning.
- [ ] Live message and mention alerts have `aps.mutable-content == 1`; silent/read/social alerts do
      not. Oversize ciphertext (>4 KiB **total** APNs JSON) falls back to the original generic
      alert. The APNs topic is the app bundle ID, not the extension bundle ID.
- [ ] On a real provisioned iPhone, sign in and open a direct E2EE chat once to pin the sender key.
      Background/lock the app, send text, then a captioned and captionless sealed photo: locally
      opened one-line text and **actual photo attachment** appear in the panel. No plaintext/media
      key occurs in APNs, Storage metadata or widget App Group files.
- [ ] After a first-unlock reboot, enabled previews work when locked; **before** first unlock,
      Keychain access fails and the original generic alert remains. Check OS show-preview policy.
- [ ] Disable previews on a second signed-in device while the receiving app is suspended: the
      extension's fresh server read must keep the generic alert; expired token/offline/3-second
      timeout must also keep it. Re-enable and test the next push.
- [ ] Sign out or switch accounts: the snapshot Keychain item disappears; ciphertext for the old
      account never opens in the new account's panel. Check wrong peer pin, explicit rejected
      safety number, tampered nonce, wrong conversation/client ID, invalid group signature and
      unseen group epoch: all stay generic. Do not auto-accept changed keys.
- [ ] Disconnect private Storage or interrupt a photo download / NSE time window: show the **one**
      original generic alert, with no partial caption and no stale attachment. Test oversized
      and missing-size images the same way.
- [ ] Verify foreground banners, group mentions, silent read removal, widget previews, QR/security
      numbers and normal chat decryption still work. Widgets cannot read the NSE Keychain group.

## 7. Login permission regression (Android and iOS)

- [ ] Fresh install: no permission dialog on the login screen; after successful sign-in the OS
      dialog appears exactly once. Allow it: the existing APNs/FCM registration creates a token
      for this installation and push delivery works. Deny it: no automatic prompt on next login.
- [ ] A manual request in Profile counts toward that one-time attempt; OS Settings can still be
      opened after a denial. Confirm `device_tokens` separately for Android and iOS.
