<!--suppress SpellCheckingInspection -->
# ADR 0013: Notifications (push and in-app)

- **Status:** Accepted
- **Date:** 2026-10-12

## Context

MetoChat had no notifications at all: a message of somebody else was only visible while the app was
open, on the screen the user happened to be on. The chat list refetched itself through Realtime
signals (`conversations_changed` on the private `inbox:<user_id>` topic, ADR 0002/0007), which is
exactly the moment the app knows a message arrived — but nothing reached the user while the app was
in the background.

The app targets **Android, iOS and Desktop (JVM)** from one `shared` module, and its whole backend is
Supabase (PROJECT_RULES §1/§8): tables, `security definer` RPCs, Realtime, and Edge Functions. There
is no server of our own, no third-party notification service (OneSignal and friends are out: another
account, another bill, another place where user data lives), and no `service_role` key in the client
(§8.1).

Platform push is not symmetric:

- **Android** delivers through **Firebase Cloud Messaging**. Since firebase-messaging 25.1 an
  installation is targeted by its **Firebase Installation ID** (FID) — the registration-token API is
  deprecated and the two must never be mixed. A data-only message wakes the app through the FCM
  service, which decides what to show.
- **iOS** delivers through **APNs** with the team's `.p8` key. The alert is shown by the system, so
  the payload carries the wording; whether it appears in the foreground is up to the app's
  `UNUserNotificationCenterDelegate`.
- **Desktop** has no push channel at all: a desktop app is either on screen or not running. Windows
  and Linux have no equivalent of APNs/FCM that a Compose Desktop app could use without shipping
  another dependency and another set of credentials.

Two user-facing requirements shaped the design:

1. Nobody wants to be notified of the chat they are reading — including the foreground case, where an
   OS notification would be redundant (and on iOS would even appear over the chat).
2. Users must be able to turn notifications down: global switches (direct messages, groups, friend
   requests, whether the text of a message is shown) and a per-conversation mute.

## Decisions

### 1. The database decides *when*, one Edge Function decides *what* — and the client sends nothing

`send_message`, `send_friend_request`, `create_group_conversation` and the membership RPCs all run
inside Postgres, so triggers on `messages`, `friendships` and `conversation_participants` know
exactly when something happened. They call `public.dispatch_notification_push(jsonb)`, which posts
the **identifiers only** through `pg_net` to the `send-push` Edge Function, authenticated with a
shared secret header (`x-metochat-push-secret`):

```
{ "type": "message",            "conversation_id": …, "message_id": …, "sender_id": … }
{ "type": "friend_request",     "friendship_id": …, "requester_id": …, "addressee_id": … }
{ "type": "group_member_added", "conversation_id": …, "member_id": …, "actor_id": … }
```

The function resolves everything else with the `service_role` key: participants, their mute and
preference rows, their devices, the wording, the badge count, the deep link — and sends through FCM
(Android) and APNs (iOS). The endpoint and the secret live in **Vault** (`notification_push_url`,
`notification_push_secret`), never in the schema; without both the trigger returns immediately, so a
project that does not use push behaves exactly as before.

Consequences of that split: the client never talks to `functions-kt` for notifications (the function
is server-to-server, `verify_jwt = false` plus the shared secret — `supabase/config.toml`). The
secret never reaches a device, and a trigger can never be trusted to render a sentence.

### 2. Delivering a notification must never break the database write that caused it

The trigger functions swallow every error (`begin … exception when others then raise warning`), and
the function answers **200 for every well-formed event** (`{ "delivered": n }` or `{ "ignored": reason }`)
so `pg_net` does not retry a notification that no longer makes sense. Delivery per device is
independent: one rejected device does not stop the others. `401` (wrong secret), `400` (unparsable
JSON) and `500` (own environment secrets missing) are the only failures the caller can do anything
about. Sending a message must not fail because a push provider was down.

The function is idempotent in the sense that matters: it re-reads the row it is about (`message`,
`friendship`, membership) and drops the notification when the world moved on (`deleted_at` set,
request no longer `pending`, sender already unmounted, chat gone). It also drops stale events (a
message or request older than 10 minutes, or a device nobody refreshed for 180 days).

### 3. Android is targeted by the Firebase Installation ID, without the Google Services plugin

The app calls `FirebaseMessaging.getInstance().register()`; FCM answers through
`FirebaseMessagingService.onRegistered(installationId)`, which the app shell stores
(`AndroidPushTargets`, in memory and on disk) and registers with the server. That requires the
manifest flag `firebase_messaging_installation_id_enabled = true`; under it, `getToken()`,
`deleteToken()` and `onNewToken()` are deprecated and throw, so they are not used anywhere. The same
FID mode needs the FCM HTTP v1 `fid` field of the `message` object (never `token`).

The SDK is configured by hand from four BuildKonfig values (`FIREBASE_ANDROID_APP_ID`,
`FIREBASE_PROJECT_ID`, `FIREBASE_API_KEY`, `FIREBASE_SENDER_ID`, read from `local.properties`), so
the build needs **neither `google-services.json` nor the Google Services Gradle plugin**. An
incomplete configuration simply means `isSupported = false` and the settings screen says so, instead
of a silent no-op or a build that fails for people without a Firebase project.

The default app is created by the app itself — `AndroidFirebaseApp`, called from
`MetoChatApplication.onCreate` — and not by the SDK's startup provider, which is removed from the
merged manifest. The `google_app_id` resource it reads only exists with the plugin, so on its own it
could do nothing but log *"Default FirebaseApp failed to initialize because no default options were
found"* and leave the process without a default app. Which process matters: a push starts the app
without a screen and hands the message straight to the messaging service, which resolves the default
app on its own, so initializing Firebase when the app first registers was too late there.

Android messages are **data only** (`android.priority = high`, ttl 600 s, collapse key
`conversation:<id>`), so the app — not the SDK — builds the notification. `MetoFirebaseMessagingService`
posts it (`AppNotifications`, one channel `messages`, one notification per conversation, tap opens
`metochat://chat/<id>`) unless the app is on screen, in which case the in-app banner is already
telling the user.

**Amendment (2026-10-15): the notification became a conversation.** [ADR 0023](0023-conversation-notifications.md)
keeps everything above — data only, the app draws, the foreground stays silent — and makes the
drawing a `MessagingStyle` thread with Reply and Mark-as-read actions, the picture of a message, and
three channels (`messages`, `groups`, `friend_requests`). It also adds conversation shortcuts and a
panel that follows the app (a chat opened or read anywhere drops its notification through a silent
`conversation_read` push). The payload grew the parts it needs; `title` and `body` stay for older builds.

### 4. iOS uses APNs directly, and the foreground stays silent

No Firebase SDK on iOS: the device token comes from `UIApplication.registerForRemoteNotifications()`
and the wording is in the APNs alert (`apns-topic` = bundle id, `apns-priority` 10, expiry +600 s,
`aps.sound = default`, badge from the unread count, `thread-id` = the conversation). A hidden Swift
bridge (`iosApp/iosApp/Push/PushBridge.swift`, `PushAppDelegate`) reports the permission and the
token to Kotlin through `IosPushBridge`, because Kotlin cannot subclass `UIApplicationDelegate`.

`PushBridge` is the notification-center delegate and returns **no presentation options** in
`willPresent`: a push that arrives while the app is on screen is not shown, the in-app banner takes
over. Tapping a notification forwards the payload's `deep_link` to `handleDeepLink`, i.e. the same
path an outside link takes.

The bridge only uses types declared in `shared` (`IosNotificationPermission`, not `PushPermission`
from `core:model`): a Kotlin/Native framework exports the declarations of its own module, not those
of an `implementation` dependency.

Push needs the `aps-environment` entitlement, so `MetoChat.entitlements` is signed in selectively
through `METO_APPLE_CAPABILITIES` in `Config.xcconfig` (default: follow `METO_NATIVE_APPLE_SIGN_IN`).
A free/personal Apple team cannot sign push, and the build stays possible: no entitlement means no
token, which the app reports as "no push on this device".

### 5. The in-app banner covers the foreground — and all of Desktop

`RealtimeInAppNotificationCenter` follows the **same private inbox signal** the chat list does and
refetches the top of the chat list whenever it rings; `InAppNotificationDecider` turns that snapshot
into at most one announcement per conversation. This reuses the existing realtime machinery (ADR
0002/0007) instead of adding a second channel, so an announcement can never disagree with the list
the user sees behind the banner. A fresh baseline is taken whenever the app comes to the foreground
or the account changes, so messages that arrived while the app was away are not announced twice.

The rules match the server's: no message of the user, never a `system` or deleted message, nothing
older than two minutes, nothing muted, nothing switched off, nothing for the conversation on screen
(`SetActiveConversationUseCase`, reported by the open chat screen).

The announcement carries **data, not a sentence** (`InAppNotification`: sender, group title, kind,
text, attachment count) and the UI words it (R-LANG-3) — the same way the chat list words a
`LastMessagePreview`. The foreground uses this banner; Desktop also uses a native notification
while its window is unfocused (ADR 0042).

**Amendment (2026-10-14): the banner is drawn on Desktop only, for now.** Android and iOS suspend it.
Both already answer a message through a surface of their own, and two surfaces answering one message
at once was judged worse than either alone, so `AppNotificationLayer` (`shared/App.kt`) draws the
banner only when `PushMessaging.platform` is `PushPlatform.Desktop`. It is a suspension, not a
removal: the notification center, the decider, the state and the deep link are untouched, and nothing
is collected while the banner is off — switching it back on is that one condition.

The cost is accepted knowingly and is worth restating, because it is the opposite of what this
decision originally promised: a foreground message is now **silent in the app** on a phone. Android
posts no OS notification while the app is on screen (decision 3) and iOS returns no presentation
options in `willPresent` (decision 4), so with the banner off a message that arrives while the user
looks at another conversation announces itself only through the chat list's unread count and badge.
If that silence turns out to be the wrong trade, the alternatives are to let the OS show foreground
notifications (one condition in `MetoFirebaseMessagingService`, presentation options in
`PushBridge.willPresent`) or to bring the banner back — not to add a third surface.

**Amendment (2026-10-22): Desktop has an OS channel now.** "A desktop app is either on screen or not
running" does not hold: it is frequently running and behind another window, and with no OS push the
banner in an unfocused window is a message nobody sees. Desktop therefore gains a native notification
through the system tray (`SystemTray`/`TrayIcon`), shown while the window is not focused and never at
the same time as the banner. The banner, the decider, the wording and the deep link are unchanged —
see **ADR 0042**.

**Amendment (2026-11-05): restore the foreground banner on phones.** The 2026-10-14 change left
Android and iOS silent while the app was visible: Android's `MetoFirebaseMessagingService` returns
without posting a system notification in the foreground, and iOS `PushBridge.willPresent` returns
no presentation options, but `AppNotificationLayer` no longer collected the banner. Now Android and
iOS collect and display the existing locally worded in-app banner while on screen. The notification
center still stops listening in the background on phones, where FCM/APNs owns the OS alert; Desktop
still chooses between its banner and its native notification. The decider still suppresses messages
of the current chat, muted conversations and disabled switches. No message text is sent to the push
provider by this change. This does **not** register a missing Android push target or replace an iOS
lock-screen "New message" alert: background delivery still requires device registration, and rich
iOS OS alerts still require the separate Notification Service Extension in ADR 0050 phase 2.

### 6. Mute is an instant, preferences are rows, and both belong to the server

`conversation_participants.muted_until` (NULL = not muted, a far-future value = "until I switch it
back on") rather than a boolean: "mute for 8 hours" needs no cleanup job, and both the chat list and
the sender read one column. `NotificationPreferences` (messages / groups / friend requests /
preview) lives in `notification_preferences`, materialized with defaults on first read.

Both are the **server's** state: it is the server that decides whether a push leaves, and the client
must not believe it knows better. So a change is written first (`set_conversation_muted`,
`set_notification_preferences`) and only then mirrored locally; offline, the app says so instead of
pretending it was saved. The mute is stored per participant but optimistically applied to the Room
copy of the chat list, so the chat shows the change at once, and the stored value is restored when
the server refuses.

Devices are the third piece: `device_tokens` holds one row per installation (unique on
`platform, token`, so re-registering moves ownership), written by `register_device_token` /
`unregister_device_token`. The row is removed on **sign-out** and whenever the permission is revoked
or the platform retires the target, so a second account on the same device never receives the first
one's messages. The sender also drops tokens the provider rejects (FCM 404/`UNREGISTERED`, APNs 410
/ `BadDeviceToken` / `Unregistered`) and rows nobody refreshed for 180 days.

The client side of that is `PushRegistrationRepository.sync()`: signed in, push supported, permission
granted → register the target, and keep it in line whenever the target, the permission, the session,
the connection or the foreground state changes.

### 7. The permission is asked where it is visible

`AppPermission.Notifications` (already in `core:ui`) is asked from the notification settings screen,
where the user can see what it is for; the first push is never the reason for a prompt. Answering it
runs `syncPushRegistration()`, which registers this installation on a grant and removes it on a
denial. Android 13+ uses `POST_NOTIFICATIONS`; iOS uses `UNUserNotificationCenter` (the permission is
asked by the UI, the *token* by `IosPushBridge.registerForRemoteNotifications`).

### 8. Deep links, not "open the app"

A notification tap must open the conversation, not just the app. The payload carries
`deep_link` (`metochat://chat/<conversation_id>`, `metochat://friend-requests`), which
`DeepLinkRoutes` turns into a synthetic back stack (`[HomeRoute, ChatRoute(id)]`); the shell applies
it as soon as the main graph exists (R-NAV-13), so Back leaves the chat instead of closing the app.
The in-app banner calls the same function with the same URL. Android adds two `<intent-filter>`s for
those hosts, iOS needs no extra configuration (`CFBundleURLTypes` already covers the scheme).

## Alternatives considered

- **OneSignal / Firebase-as-a-service.** Rejected: a third party in the data path of every message,
  another account, another bill, and it replaces a decision the server already makes (`send-push`
  knows the participants, mutes and preferences).
- **Realtime alone, no OS push.** Rejected: a backgrounded mobile app receives nothing (and iOS
  suspends it), which is the whole point of a notification.
- **Firebase on iOS too** (one provider, one payload shape). Rejected: it would add a second SDK, the
  `GoogleService-Info.plist`, and a device-token flow where APNs already provides one directly;
  Android keeps FCM because it is the only channel Google Play services delivers.
- **Sending from the client** after `send_message` returns. Rejected: the sender would need the
  recipients' devices and preferences (impossible under RLS), could skip the notification by closing
  the app, and a group message would fan out N times.
- **A `pg_cron` job draining a `notifications` queue.** Rejected for now: `pg_net` already delivers
  asynchronously and the function does the work; a queue only becomes interesting if retries with
  backoff are needed.
- **Topic subscriptions on Android** (`conversation:<id>`). Rejected: topic membership needs a
  registration token (not a FID), the mute and preference state is per user, and `collapse_key`
  already gives one notification per conversation.

## Consequences

- **Setup is per platform, and optional per provider**: `local.properties` (Firebase values) enables
  Android, the `APNS_*` secrets plus the entitlement enable iOS, and a project may use only one of
  them. `supabase/README.md` documents the steps; `send-push` skips a provider whose secrets are
  absent.
- **Push is a best-effort channel by design.** A drop (provider outage, missing configuration, Vault secret
  missing, device without a token) is invisible to the user: the message is in the chat list, which
  is the source of truth. Delivery diagnostics live in the function log and in `net._http_response`.
- **The notification wording lives in one place** (`supabase/functions/_shared/content.ts`), while
  the in-app banner is worded from the same data in `core:ui`. Changing a sentence means changing the
  module that draws it, not the payload.
- **The badge is an approximation**: `get_unread_message_count` sums the unread messages of up to
  100 per conversation and caps the total at 99; Android shows it as a number badge where the
  launcher supports it, iOS on the app icon.
- **Mute is per participant, and the sender respects it**: the app hides the information from the
  notification, but the muted user still sees the message when they open the chat.
- **Desktop is not a second-class citizen, but it has no OS notification.** The banner is the feature
  there, and `PushMessaging` reports `isSupported = false` instead of pretending.
- **`PROJECT_RULES` §8 lists `functions-kt` for push.** Nothing in the client calls the push function
  (it is server-to-server), so the rule is untouched; the client keeps `functions-kt` installed for
  server-side logic it calls directly.
