<!--suppress SpellCheckingInspection -->
# MetoChat

A Kotlin Multiplatform chat app for **Android, iOS and Desktop (JVM)**, built with Compose Multiplatform,
Navigation 3, Koin and Supabase.

> 📐 **Project rules:** See [PROJECT_RULES.md](./PROJECT_RULES.md) for all architecture, coding, performance, and process standards. These rules are binding. Documentation map: [DOCUMENTATION.md](./DOCUMENTATION.md).

## Screenshots

Sign-in, a group chat, profile, and notification settings, rendered from Compose previews with sample data.

![MetoChat screens in phone frames: sign-in, group chat with a quoted reply, reactions, a deleted message and poll results, profile, and notification settings.](docs/screenshots/metochat-screens.png)

## Features

- **Authentication** (Supabase Auth)
  - Email + password sign-up with a 6-digit email verification code (resend with cooldown)
  - Email + password sign-in (unconfirmed accounts are sent to the verification step)
  - Forgot password: email code + new password
  - Native Google and Apple sign-in (Credential Manager / GoogleSignIn-iOS / AuthenticationServices), browser OAuth as fallback
  - Live password requirements, field-level validation, persistent sessions with auto refresh
- **Home**: Chats, Groups and Profile tabs (Navigation 3), friends (add friend, requests), new chats,
  and per-device **System / Light / Dark** theme preference ([ADR 0035](./docs/adr/0035-theme-preference.md))
- **Chats**: live chat list (last message preview, unread badge, typing, online status, seen ticks)
  - Pinned chats lead the list, per participant; a long press on a chat pins or unpins it
    ([ADR 0032](./docs/adr/0032-conversation-pinning.md))
  - **Archive**: a chat can be put away without losing anything — messages, pin and notifications
    stay — and it stays archived when a new message arrives until it is unarchived on purpose; the
    Archive is a list of its own, one pill away on the Chats tab, wearing its unread count
    ([ADR 0033](./docs/adr/0033-conversation-archive.md))
- **Messaging** ([ADR 0002](./docs/adr/0002-messaging-architecture.md), [ADR 0003](./docs/adr/0003-media-messages.md))
  - Text, photos and albums (up to 10), videos, voice messages (with waveform), documents, locations, polls and stickers
  - Videos are trimmed, muted and reduced before they are sent on Android and iOS; the Desktop sends
    them exactly as picked, within the upload limit, and says so before the send — the size in the
    editor, the warning over the limit, and Send held back rather than a failure after the tap
    ([ADR 0044](./docs/adr/0044-desktop-videos-as-picked.md))
  - Sticker packs made on the device — cut out of photos in a full-screen editor, or imported as PNG, WebP and GIF — privately backed up to the account ([ADR 0022](./docs/adr/0022-stickers.md))
  - Optimistic sending with upload progress, retry and discard; files in a private Supabase Storage bucket
  - Full-screen photo and video viewer with pinch zoom; documents open in the system's default app
  - Location picker and viewer on OpenStreetMap (free: no API key, no billing)
  - Typing indicator, read receipts; in a group, the "Seen by …" line under a message lists who has read it
    and who has not yet ([ADR 0046](./docs/adr/0046-group-member-read-receipts.md))
  - Unsent text is kept per chat, with the reply it quotes, and is there again when the chat is
    opened — even after the app was closed ([ADR 0034](./docs/adr/0034-composer-drafts.md))
- **Pagination & offline first** ([ADR 0004](./docs/adr/0004-offline-first-pagination.md))
  - Chats, messages, friends and friend requests load page by page (keyset cursors) as you scroll
  - Everything loaded before is stored on the device (Room) and shown instantly, also offline
  - Messages written offline are queued and sent when the connection returns, even after a restart
- **Home-screen widgets** ([ADR 0049](./docs/adr/0049-home-screen-widgets.md)) — quick access from
  the launcher on Android (Jetpack Glance) and iOS (WidgetKit):
  - **Chats**: profile photo, name and, on the right, how many messages arrived; a tap opens the chat.
  - **Latest message**: the newest incoming message and who sent it, **one message at a time** with
    previous/next controls to walk through the recent messages of any direct chat or group; a tap
    opens that chat **scrolled to that message** (`metochat://chat/<id>?message=<id>`).
  - Both are an offline view of a signed-in snapshot, honour the app's "show previews" switch and
    theme preference, and switch to a clear signed-in prompt immediately on sign-out.
  - **Per-widget settings** on both platforms: all chats / direct chats / groups / one selected
    chat, show or hide message previews on this instance, unread conversations only, and follow-app
    / light / dark colour scheme. Android shows real previews in the widget picker and supports
    reconfiguration; iOS uses Edit Widget and also offers compact lock-screen accessory layouts.
- **Notifications** ([ADR 0013](./docs/adr/0013-notifications.md))
  - Push on Android (FCM) and iOS (APNs), sent by the `send-push` Edge Function that the database
    triggers feed — the client never sends anything and never sees a secret
  - In-app banner for messages that arrive while the app is on screen
  - **Desktop** announces through the surface that can reach you: the banner while its window is in
    front, a native notification from the system tray while it is not — one announcement, never both
    ([ADR 0042](./docs/adr/0042-desktop-os-notifications.md)). Right-clicking the tray icon offers
    **Open** and **Quit**. A desktop that blocks notifications shows nothing there; the unread count
    in the chat list is still the record
  - Notification settings: direct messages, groups, friend requests, whether the text is shown, and
    a per-chat mute (1 hour, 8 hours, 1 week, or until switched back on)
  - **Message text in notifications follows the "show previews" switch.** Messages are stored on
    the server as plaintext (see [Security status](#security-status) below —
    [ADR 0087](./docs/adr/0087-remove-e2ee-plaintext-messaging.md)), so when previews are on the
    `send-push` Edge Function builds the preview from the stored message and sends it through
    FCM/APNs; on Android the app may also enrich the notification from its own offline cache with
    the same preview text and a photo. With previews off, the server and the device both use
    kind-only wording ("Photo", "Voice message", …) and no picture. Because the text is rendered
    into the OS notification, the OS may retain it — Android's notification history and iOS's
    notification store are outside the app's control
  - A tap opens the conversation itself (`metochat://chat/<id>`), with the app's own back stack
    behind it
  - On Android, notifications are conversations ([ADR 0023](./docs/adr/0023-conversation-notifications.md)):
    the sender's avatar, the last messages as a thread, photos and stickers shown in place of their
    caption, **Reply** and **Mark as read** in the panel, **Accept** / **Decline** on friend
    requests, separate channels for chats, groups and friend requests, and a panel that follows the
    app — a chat opened here or read on another device drops its notification

## Security status

> **MetoChat messages are not end-to-end encrypted.** Message content is stored on the server as
> plaintext and synced to your devices; anyone with access to the MetoChat Supabase project (the
> operator, a compromised database, a leaked service key) can read your messages and attachments.
> Transport is encrypted (TLS), but that protects the connection, not the content from the server.
> MetoChat has also **not been independently audited** as a plaintext messenger: it is tested
> manually by the project owner against a documented scope. Do not rely on it for situations
> where a design flaw could put you at risk.

- **What exists today** is plaintext messaging. An earlier legacy X25519/AES-GCM suite and a
  planned MLS (RFC 9420) via OpenMLS migration were both removed before either was ever shipped
  as the product's behaviour ([ADR 0087](./docs/adr/0087-remove-e2ee-plaintext-messaging.md);
  Supabase migration `20270119120000_plaintext_messaging.sql`; local database v25). End-to-end encryption is not
  planned for now; bringing it back would be a new programme with its own ADR and evidence
  gates, and no claim about it may ship before those gates pass.
- **The service sees content and metadata.** Beyond the metadata it always saw — that an account
  exists, its profile and social graph, which accounts are in a conversation, when messages are
  sent and their approximate size, that an attachment exists, and device/push registrations — it
  now also stores the message text, locations, poll contents and attachment files themselves.
  Push providers see that a notification happened, and the preview text too whenever the
  "show previews" switch is on.
- **Known open issues.** Two Storage incidents are documented: a retention sweep deleted
  catalog rows for live media (contained 2026-11-09, under the removed encryption design — the
  attachment registry is the plaintext-era replacement mechanism), and account deletion removes
  catalog rows without erasing the underlying files. See
  [INC-001](docs/security/incidents.md#inc-001-retention-sweep-deletes-live-media-2026-11-09) and
  [INC-002](docs/security/incidents.md#inc-002-erasure-deletes-catalog-rows-not-physical-bytes). Both records predate the
  plaintext switch; their current live status must be re-verified against the deployed project
  rather than assumed closed.
- **Deleting your account does not erase uploaded files** from server storage today, and no deletion
  can erase copies already on a recipient's device.

The binding claim register is [product-claims-policy.md](./docs/security/product-claims-policy.md);
the trust boundary and incident records live alongside it in `docs/security/`.

## Getting started

1. **Supabase:** follow [supabase/README.md](./supabase/README.md) to create the project and apply
   the auth configuration and migrations (`supabase db push` from the repository root; run it again
   after pulling new migrations, e.g. `20261010120000_pagination.sql`).
2. **Credentials:** copy `local.properties.example` to `local.properties` and set
   `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY`. `local.properties` is git-ignored.
   Never use the `service_role` key.
   For **Android push notifications**, also set the `FIREBASE_*` values there (Firebase console >
   Project settings > Your apps > the Android app, one-to-one with its `google-services.json`);
   without them the app runs normally and reports that notifications are unavailable in this build.
   iOS push additionally needs the `APNS_*` secrets and the entitlements described in
   [Push notifications](./supabase/push.md) — its §5.1 lists where each value comes from; Desktop
   needs nothing and shows notifications inside its window. Android asks for the notification
   permission **in the app** (Profile → Notifications → "Allow notifications", R-PERM-1: no prompt
   while the app opens) and registers the device once it is granted.
3. **Run**
   - Android: `./gradlew :androidApp:assembleDebug` (or the run configuration in Android Studio)
   - Desktop: `./gradlew :desktopApp:run`
   - iOS: open [`iosApp`](./iosApp) in Xcode and run

   **Desktop video** works without installing or bundling anything
   ([ADR 0044](./docs/adr/0044-desktop-videos-as-picked.md)): a desktop video is sent exactly as it
   was picked, so it must fit the 50 MB upload limit at the pick. The media editor says what will be
   sent and how large it is, a video over the limit is refused with its own words before anything is
   uploaded, and Send stays disabled while a staged video is known to be too large. To send a
   smaller video, pick one — or trim it in another app first.

## Module structure

```
androidApp / desktopApp / iosApp   Platform entry points (Koin start, deep links)
shared                             App shell: root graph switch, NavDisplay, Koin root module
core/
  common                           AppResult, coroutine helpers, DI qualifiers
  model                            Pure @Serializable domain models (AuthUser, AuthState, AuthError…)
  domain                           Repository interfaces, use cases, validators
  network                          Supabase client, DTOs, remote data sources
  database                         Room 3 device database: entities, DAOs (offline cache + outbox)
  data                             Offline-first repositories (KeysetPager), error mapping, connectivity
  designsystem                     MetoChatTheme (Material 3), icons, reusable components
  navigation                       Navigator, EntryProviderInstaller
  ui                               Shared composables (avatars, paging footer, offline banner, maps)
feature/
  auth/{api,impl}                  Routes / sign-in, sign-up, verify email, forgot + reset password
  conversations/{api,impl}         Routes / chats screen (placeholder)
build-logic                        Gradle convention plugins (metochat.kmp.*)
supabase                           config.toml, email templates, SQL migrations, Edge Functions
docs/adr                           Architecture decision records
```

## Tests

```bash
./gradlew jvmTest                    # all modules, JVM
./gradlew testAndroidHostTest        # all modules, Android host
./gradlew iosSimulatorArm64Test      # all modules, iOS simulator
```

### If a build fails with `Java heap space`

The three JVMs in the build (Gradle daemon, Kotlin compile daemon, Kotlin/Native compiler) each have
their own ceiling in [`gradle.properties`](./gradle.properties), so raising the wrong one changes
nothing. The failing task in the stack trace names the JVM:

- a `link*FrameworkIos*` task with `org.jetbrains.kotlin.backend.konan…` frames — the
  Kotlin/Native compiler (`kotlin.native.jvmArgs`, or `org.gradle.jvmargs` when it runs in the Gradle
  daemon);
- `compile*Kotlin…` / `ksp*` — `kotlin.daemon.jvmargs`;
- Gradle itself — `org.gradle.jvmargs`.

A `-Xmx` value is a ceiling, not a reservation. On a machine with 8 GB or less, prefer
`--max-workers=2` over a second build running at the same time, and link Debug rather than Release
while developing (release links use LTO over every module). See
[`PROJECT_RULES.md`](./PROJECT_RULES.md) §16.3 for the full table.

## Deep links

The app handles these URLs of the `metochat` scheme:
- `metochat://auth-callback` — OAuth and email callbacks (Android: intent filter on `MainActivity`
  (`singleTask`); iOS: `CFBundleURLTypes` in `Info.plist` + `onOpenURL`; Desktop: a temporary
  localhost callback server, no URL scheme needed)
- `metochat://chat/<conversation_id>` and `metochat://friend-requests` — notification taps, turned
  into a back stack by `DeepLinkRoutes` ([ADR 0013](./docs/adr/0013-notifications.md), R-NAV-13)
- `metochat://chat/<conversation_id>?message=<message_id>` — a home-screen widget tap; opens the
  chat at exactly that message. The message id travels through an ephemeral one-shot hand-off,
  never through the saved navigation route ([ADR 0049](./docs/adr/0049-home-screen-widgets.md)).
  Native release validation follows the
  [home-screen widgets QA checklist](docs/qa.md#release-checklists); run
  `bash scripts/verify-widgets.sh` for toolchain-free structural checks.
- `metochat://user/<handle>` — friend invites shared as links or QR codes. On Android/iOS, a valid
  invite opens a profile confirmation before any request is sent; malformed invites open an
  explanatory state instead of reaching auth. Desktop does not register a custom URL scheme and
  accepts the same value through Add friend's paste field instead
  ([ADR 0047](./docs/adr/0047-qr-user-invites.md), R-NAV-13). Physical release validation follows
  the [QR invite QA checklist](docs/qa.md#release-checklists).
