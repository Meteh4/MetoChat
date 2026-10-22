<!--suppress SpellCheckingInspection -->
# MetoChat

A Kotlin Multiplatform chat app for **Android, iOS and Desktop (JVM)**, built with Compose Multiplatform,
Navigation 3, Koin and Supabase.

> 📐 **Project rules:** See [PROJECT_RULES.md](./PROJECT_RULES.md) for all architecture, coding, performance, and process standards. These rules are binding.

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
  - Videos are trimmed, muted and reduced before they are sent on every platform; the Desktop uses the
    machine's own `ffmpeg` for it, ships nothing, and — on a machine without one — says so before the
    send and sends the video as picked, with a warning when it is over the upload limit
    ([ADR 0043](./docs/adr/0043-desktop-video-transcoding.md))
  - Sticker packs made on the device — cut out of photos in a full-screen editor, or imported as PNG, WebP and GIF — privately backed up to the account ([ADR 0022](./docs/adr/0022-stickers.md))
  - Optimistic sending with upload progress, retry and discard; files in a private Supabase Storage bucket
  - Full-screen photo and video viewer with pinch zoom; documents open in the system's default app
  - Location picker and viewer on OpenStreetMap (free: no API key, no billing)
  - Typing indicator, read receipts
  - Unsent text is kept per chat, with the reply it quotes, and is there again when the chat is
    opened — even after the app was closed ([ADR 0034](./docs/adr/0034-composer-drafts.md))
- **Pagination & offline first** ([ADR 0004](./docs/adr/0004-offline-first-pagination.md))
  - Chats, messages, friends and friend requests load page by page (keyset cursors) as you scroll
  - Everything loaded before is stored on the device (Room) and shown instantly, also offline
  - Messages written offline are queued and sent when the connection returns, even after a restart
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
  - A tap opens the conversation itself (`metochat://chat/<id>`), with the app's own back stack
    behind it
  - On Android, notifications are conversations ([ADR 0023](./docs/adr/0023-conversation-notifications.md)):
    the sender's avatar, the last messages as a thread, photos and stickers shown in place of their
    caption, **Reply** and **Mark as read** in the panel, **Accept** / **Decline** on friend
    requests, separate channels for chats, groups and friend requests, and a panel that follows the
    app — a chat opened here or read on another device drops its notification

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
   [supabase/README.md](./supabase/README.md) §5 — §5.1 lists where each value comes from; Desktop
   needs nothing and shows notifications inside its window. Android asks for the notification
   permission **in the app** (Profile → Notifications → "Allow notifications", R-PERM-1: no prompt
   while the app opens) and registers the device once it is granted.
3. **Run**
   - Android: `./gradlew :androidApp:assembleDebug` (or the run configuration in Android Studio)
   - Desktop: `./gradlew :desktopApp:run`
   - iOS: open [`iosApp`](./iosApp) in Xcode and run

   **Desktop video tools** use the machine's own `ffmpeg` and `ffprobe` (nothing is bundled,
   [ADR 0043](./docs/adr/0043-desktop-video-transcoding.md)): with them a video is trimmed, muted
   and reduced before it is sent, without them it goes out as picked — which the editor says, with
   the size and a warning over the 50 MB limit.

   | | |
   | --- | --- |
   | Install | macOS `brew install ffmpeg` · Debian/Ubuntu `sudo apt install ffmpeg` · Fedora `sudo dnf install ffmpeg` (the `ffmpeg-free` package has **no** H.264 encoder — install `ffmpeg` from RPM Fusion) · Windows `winget install Gyan.FFmpeg` |
   | Required | **4.0 or newer**, built with **`libx264`** (the H.264 encoder). A build without it can read a video but cannot reduce one, and the app says "this device cannot reduce videos" instead of failing a send |
   | Point at a build | `METOCHAT_FFMPEG=/path/to/ffmpeg` and `METOCHAT_FFPROBE=/path/to/ffprobe`; set them to `off` to see the as-picked experience on a machine that has both |
   | How long | a 3-minute 1080p clip takes tens of seconds; ten minutes of 4K takes minutes. Above 5 minutes or 500 MB the encoder switches to the fastest preset, because the bit rate is capped anyway |
   | HDR | copied as recorded, never re-encoded: the tools have no tone map, and a washed-out picture is worse than a large one |
   | Disk | the encode needs room for its output; a full disk is reported as such, not as a broken file |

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

## Deep links

The app handles three URLs of the `metochat` scheme:
- `metochat://auth-callback` — OAuth and email callbacks (Android: intent filter on `MainActivity`
  (`singleTask`); iOS: `CFBundleURLTypes` in `Info.plist` + `onOpenURL`; Desktop: a temporary
  localhost callback server, no URL scheme needed)
- `metochat://chat/<conversation_id>` and `metochat://friend-requests` — notification taps, turned
  into a back stack by `DeepLinkRoutes` ([ADR 0013](./docs/adr/0013-notifications.md), R-NAV-13)
