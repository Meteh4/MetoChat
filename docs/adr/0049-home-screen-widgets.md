# ADR 0049: Home-screen widgets (Android Glance + iOS WidgetKit)

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.


- Status: Accepted (corrected after a professional review — all P0/P1/P2 findings resolved)
- Date: 2026-10-26
- Platforms: Android, iOS (Desktop has no home screen, so no widget)
- Related: ADR 0004 (offline first), ADR 0013 (notifications / deep links), ADR 0035 (theme),
  ADR 0048 (E2EE), R-NAV-3/13, R-OFF-1/6/8, R-LANG-3, R-IMG-1, R-PERF

## 1. Context

The request is a **quick-access** surface on the launcher / home screen:

1. A beautiful widget that shows the **latest incoming message and who sent it**, for both direct
   chats and groups.
2. A widget that lists **chats** — profile photo, name, and on the right **how many messages
   arrived** — and opens the chat directly on a tap.
3. On the message widget, walking **up/down** shows the **previous and next** messages, but the
   widget always shows **one message at a time**. A tap navigates into the chat **to that message**.

A home-screen widget is a *different process* from the app. On Android the launcher hosts the
`RemoteViews`; on iOS the WidgetKit extension runs as its own app extension. Neither can reach
Koin, the Room database, the Supabase session or the shared `ImageLoader`. They can only read data
that the app placed in a shared, app-private location. Any design therefore splits into a **common
producer** and two **native consumers**.

A professional review of the first implementation found that a naive version of this split can fail
in ways that are invisible until a real device: a `combine` that never emits (K1), a sign-out that
deletes the file instead of writing a signed-out state (K2), a message id persisted in a saved route
(K3), a theme that ignores the app preference (Y1), duplicated deep-link literals (Y2), one busy
chat starving all the others (Y3), avatar write/clear races (Y4), a single failed write lost until
the next message (Y5), unbounded/unsafe avatar downloads (Y6), main-thread bitmap decoding (Y7) and
thin test coverage (Y8). Section 8 records how each was resolved.

## 2. Decision: a published snapshot, not a shared database

`WidgetSnapshotPublisher` (`core:data`, eager / application-scoped) observes the offline Room cache
— the app's single source of truth (R-OFF-1) — and builds one self-contained JSON
[`WidgetSnapshot`](../../core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/widget/WidgetSnapshot.kt)
then encrypts the signed-in JSON before persisting it with a handful of small avatar images.

```
Room (conversations + messages) + notification prefs + theme preference
        │ Flow  (WidgetDataSources narrows the two DAO queries)
        ▼
WidgetSnapshotPublisher ──► WidgetSnapshotSink  (per platform, PlatformDataModule)
        │                            │
        │                            ├─ Android: filesDir/metochat_widgets
        │                            ├─ iOS:     App Group/metochat_widgets
        │                            └─ Desktop: no-op (identical Koin graph)
        │
        ├──► WidgetAvatarProvider (bounded, cached images)
        └──► WidgetReloader (per platform: explicit broadcast / Swift bridge / no-op)
                    │
                    ▼
   AES-GCM snapshot.json + avatars/<name>.img (Base64 text files)
        │
        ├──► Android Glance widgets (2)  ── read the file, render RemoteViews
        └──► iOS WidgetKit widgets (2)   ── read the file, render SwiftUI
```

Why a file and not Room/DataStore directly:

- A widget cannot open the account's Room DB (it lives in the app's sandbox and belongs to one
  signed-in account), and we must not duplicate the schema in two native languages.
- A single denormalised JSON keeps the widget dumb: no Koin, no SQL, no network, no auth. It works
  **offline** and shows exactly what the app last knew.
- The snapshot is a *cache*, never a source of truth. Republishing is idempotent and cheap; the
  publisher coalesces bursts with a 250 ms debounce and `distinctUntilChanged`.

### Publisher state machine (K1, K2, Y5)

`combine(authState, owner.userId).flatMapLatest` has exactly three outcomes:

| Session / owner | Action |
| --- | --- |
| `SignedOut` | Write the explicit `WidgetSnapshot.SignedOut`, prune every avatar, clear the in-memory avatar cache. |
| `Loading` or `PasswordRecovery` | Emit nothing while the session is unresolved. |
| `SignedIn` with owner mismatch | Write the empty signed-out marker and prune avatars; never expose the previous account. |
| `SignedIn` whose id equals `LocalDataOwner.userId` | Build and publish the snapshot. |

`NotificationRepository.observePreferences()` internally `flatMapLatest`s the owner id and returns
`emptyFlow()` while it is `null`. A `combine` waiting for that first value would hang forever and
the widget would never appear after a cold start (K1). The publisher therefore wraps it with
`onStart { emit(AppResult.Success(NotificationPreferences.Default)) }`; the real value replaces it
immediately when the repository is ready. This seed **does not authorise** a preview:
`confirmedPreferences()` must also fetch a fresh server answer before any message text is used.

Sign-out writes an explicit `signedIn = false` payload rather than deleting `snapshot.json` (K2).
A **missing** file means "the app has never published"; `signedIn == false` means "signed out".
The native widgets show two different empty states, and WidgetKit gets a real timeline entry to
render instead of a stale one.

A failed write is retried three times with a short backoff, and `WidgetReloader.reload()` is called
only after the files were written successfully. `suspendRunCatching` rethrows
`CancellationException`, so cancellation is never swallowed.

### Shared contract (Y2)

[`WidgetContract`](../../core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/widget/WidgetContract.kt)
is the single home of the directory/file names, App Group id, Android refresh action/receiver,
`metochat://chat/` prefix, `message` query key and all limits (`MAX_CHATS`, `MAX_MESSAGES`,
`PER_CHAT_CAP`, `MESSAGE_OVERFETCH`, `MAX_AVATAR_BYTES`). `core:ui`'s `CHAT_DEEP_LINK_PREFIX` is a
`const` alias of it, `WidgetActions` and `WidgetSnapshotStore` build URLs from those constants, and
`DeepLinkRoutes` parses the same keys. A unit test asserts the builder and the contract agree.

### Data sources (DAO queries, no schema change)

- `ConversationDao.observeWidgetConversations()` — every cached conversation in chat-list order
  (pinned first, then newest), including archived ones. The mapper **excludes archived** rows from
  the widget's chat rows, message feed and unread total.
- `MessageDao.observeRecentIncomingBalanced(viewerId, perChat, limit)` — the newest incoming
  messages, **at most `PER_CHAT_CAP` per conversation** (Y3). Own messages are excluded;
  encrypted rows remain ciphertext in Room and enter the feed as generic kinds until the app
  authenticates their content (direct peer pin or group epoch signature). The rank is a correlated count of newer rows rather than a
  window function, so it also works on older SQLite versions. Deleted, system and unknown rows are
  dropped in the mapper, which enforces the per-chat cap a second time.

Both are read from Room, so they are available offline and consistent with what the app draws.
Adding queries (not columns) needs no migration. The unread total is the sum of the badges actually
drawn, never of the whole database.

### Avatars (Y4, Y6, Y7)

`WidgetAvatarRef.publicOrNull` accepts **only** HTTPS URLs without userinfo, IP literals, loopback
or `.local` hosts; `privateOrNull` rejects traversal segments. `WidgetAvatarProvider` streams the
response through `ByteReadChannel.readAvailable` and abandons it as soon as it exceeds
`MAX_AVATAR_BYTES`, so a hostile image cannot be fully allocated. Its in-memory cache is
mutex-guarded and pruned on every publish.

Both sinks now **prune** unreferenced avatar files and write only missing ones atomically; the iOS
sink no longer deletes and recreates the whole directory on every publish, which caused visible
flicker (Y4). Android's `WidgetSnapshotReader` decodes on `Dispatchers.IO` before Glance composes,
downsamples with `inSampleSize` and keeps a small `LruCache`; iOS's `WidgetSnapshotStore` validates
the file name with a full-match regular expression, downscales with `UIGraphicsImageRenderer` and
caches in `NSCache`. A corrupt image or `OutOfMemoryError` degrades to initials, never a crash.

### Refresh (K4, Y5)

- **Android**: `AndroidWidgetReloader` sends an **explicit-component** `WIDGET_REFRESH` broadcast.
  `WidgetRefreshReceiver` goes async and calls `GlanceAppWidget.updateAll()` on both widgets off the
  main thread. `core:data` cannot depend on `:androidApp`, so the broadcast is the indirection; the
  action and receiver names live in `WidgetContract` (R8-safe).
- **iOS**: `WidgetReloader` is bound in `IosKoinInitializer` from a one-method Swift bridge
  (`WidgetBridge`, injected from `iOSApp.init`) because WidgetKit is invisible to Kotlin/Native.
  The bridge hops `WidgetCenter.shared.reloadAllTimelines()` to the main thread **after every
  publish, including sign-out**. Lifecycle reloads in `iOSApp.swift` and the 15-minute timeline
  policy remain as fallbacks.
- **Desktop**: a no-op reloader keeps the graph identical.
- `updatePeriodMillis` / the timeline policy is only a fallback on both platforms. A push that
  reaches Room (which is what the FCM path does) triggers the Room flows, so the publisher repaints
  the widget without any push-service special case.

### Privacy

- The signed-in snapshot is **AES-GCM encrypted**: Android uses an Android Keystore key and writes
  under app-private `filesDir` (excluded from Auto Backup and device transfer); iOS uses a
  *widget-only*, `ThisDeviceOnly` Keychain key shared with WidgetKit and writes to the App Group.
  No E2EE identity/group key or plaintext JSON is copied into the App Group. The widget-only key
  cannot decrypt message ciphertext. Keychain sharing must be signed for both iOS targets.
- The "show previews" notification switch requires a **fresh server confirmation at publication**;
  unconfirmed/offline means generic kind labels and no opened content. Network changes trigger
  republishing, so reconnection retries server confirmation automatically. When off, the mapper writes
  no message text at all. Each widget instance can hide previews further, never show more.
- Sign-out replaces the file with an empty signed-out JSON marker and revokes the widget key. A
  legacy signed-in plaintext file is rejected on upgrade. Archived chats are never published.
  An already-cached OS timeline cannot be synchronously erased by the app when it is suspended.

### Theme (Y1)

`WidgetSnapshot.darkTheme` carries the device's `ThemePreference` (`null` = follow system, ADR 0035).
`WidgetPalette.of` on Android and `WidgetPalette.resolve` on iOS combine it with the instance's
override and the OS `uiMode` / `colorScheme`; both colours of every Glance `background(day, night)`
call are given the resolved value, so the OS cannot override a forced theme behind our back.

## 3. Widget A — "Chats"

A compact list. Each row shows the **profile photo** (or initials), the **name** (peer display name
/ @handle, or group title) and, on the right, the **unread count** as a badge. It also shows a
one-line last-message preview when previews are on. Tapping a row opens
`metochat://chat/<conversationId>` — the same deep link a notification uses (R-NAV-13), so the app
builds its own synthetic back stack behind the chat. Rows are capped by the widget's size.

## 4. Widget B — "Latest message"

Shows **exactly one message at a time**: the sender's avatar and name, the chat title (for groups),
the time, the body (or a kind label) and the chat's unread badge. Previous/next controls walk the
balanced `messages` list (newest first), one message at a time — the request's "scroll up/down to
see the previous and next messages".

`RemoteViews` / WidgetKit views cannot run a continuous gesture that swaps a single card, so the
"scroll" is realised as discrete up/down controls:

- **Android**: two `actionRunCallback` buttons. The per-instance index lives in a tiny file keyed
  by app-widget id (`WidgetPageIndex`); the callback clamps it and redraws with `updateAll()`.
- **iOS (17+)**: two `Button(intent: WidgetPageIntent(direction:))` controls backed by AppIntents,
  with the index in the App Group's `UserDefaults`. The view clamps once more against the filtered
  list, so a widget with a narrow scope cannot point past its end.

This deliberately keeps the widget a *viewer*: it never marks messages read, never sends, and never
starts a conversation. It only opens the app.

## 5. Navigating to a specific message (K3)

A widget tap must land **on that message**, not merely in the chat. The link gains a query parameter:

```
metochat://chat/<conversationId>?message=<messageId>
```

`chatMessageDeepLink()` (`core:ui`) builds it from `WidgetContract`; the native widgets build the
same shape from the mirrored constants. Both ids are server UUIDs (`[A-Za-z0-9-]`), so no
percent-encoding is needed. A query string does not change host matching in the manifest / plist.

**The message id is NOT a route argument.** `ChatRoute` carries only `conversationId` (R-NAV-3).
Routes are saved in the Navigation 3 back stack: a killed-and-restored app would replay a stale
jump, `Navigator.popUpTo(ChatRoute(id))` would miss the different key and duplicate the chat.
Instead `DeepLinkRoutes` hands the id to the ephemeral, in-memory `PendingMessageJump` port
(`core:domain`, implemented in `core:data`), whose slots are bounded and sequence-numbered so two
taps on the same message are two events. `ChatEntryProviderInstaller` observes it, takes it once
and forwards it to the existing `ChatOpenIntents.requestJumpToMessage`. `RootNavigation` does not
replace the stack when the target chat is already on top, so the live view model keeps the request.
`ChatViewModel` consumes it, sets `pendingJumpMessageId` and the timeline scrolls to and highlights
the message (ADR 0002).

## 6. Native implementations

- **Android** (`androidApp/widget`, `androidx.glance:glance-appwidget` from the version catalog):
  `ChatsWidget`, `MessagesWidget`, their receivers, `WidgetRefreshReceiver`,
  `WidgetConfigActivity`, `WidgetConfigStore`, `WidgetPageIndex`, `WidgetSnapshotReader` and
  `WidgetTheme`. Glance is Android-only, so it is declared on `:androidApp`, never in `commonMain`
  (R-MOD). UI strings live in `res/values/strings.xml` (R-LANG-3). `previewImage` (all APIs) and
  `previewLayout` (`xml-v31`) give the picker a real preview; `widgetFeatures="reconfigurable"`
  plus `configuration_optional` (API 31+) let a widget be added in one tap and reconfigured later.
  `onDeleted` removes that instance's config and page file.
- **iOS** (`iosApp/WidgetExtension`, a WidgetKit app-extension target in `project.pbxproj`):
  `MetoChatWidgetBundle` with two `AppIntentConfiguration` widgets, `AppIntentTimelineProvider`s,
  `MetoChatWidgetIntent` with `AppEnum` scope/theme options and an `AppEntity` query that offers the
  app's own chats, `WidgetPageIntent`, an App Group entitlement and `Info.plist`. Accessory
  (lock-screen) families are supported with compact, non-interactive layouts. The Xcode target uses
  the project's existing `PBXFileSystemSynchronizedRootGroup` pattern, so new Swift files need no
  per-file entries. Deployment target is 18.2, so iOS 17 AppIntents are always available.

## 7. Per-instance options (professional-app initiative)

Statistics and a "selected chat" filter are what users expect from a messenger widget. The options
are **native and per instance**, so two widgets can show different things from the same snapshot:

| Option | Android | iOS |
| --- | --- | --- |
| Scope: all / direct / groups | Yes | Yes (`AppEnum`) |
| Scope: one selected chat | Yes (from the snapshot's chat list) | Yes (`AppEntity` query) |
| Hide previews on this widget | Yes | Yes |
| Unread conversations only | Yes | Yes |
| Colour scheme: follow app / light / dark | Yes | Yes |
| Reconfigurable later | Yes (`widgetFeatures`) | Yes (Edit Widget) |

Filters only ever hide rows; they cannot invent data the app did not publish. Android's configuration
screen is built from platform Views (not Compose) because it runs in the launcher's task with no
app `CompositionLocal`s; all copy is in `strings.xml`. iOS uses `AppIntentConfiguration`, so the
system renders the form and the timeline provider receives the chosen `WidgetOptions`.

## 8. Consequences

**Positive**

- Fast, offline, privacy-preserving quick access on both platforms, with real per-widget settings.
- Widgets are pure views of one small file: no duplicated business logic, no Koin in an extension.
- Reuses the offline cache, the notification deep link, the theme preference and the existing
  "jump to message" flow. No Supabase schema change, no migration, no new permission.
- The publisher state machine, deep links, balancing, preview switch, signed-out payload, theme,
  avatar URL validation and one-shot jump hand-off are unit-tested in common code.

**Costs / accepted limits**

- The widget shows the **last snapshot the app wrote**. A push that arrives while the app process is
  dead but still reaches Room is covered; a push that never reaches Room (killed process, no
  realtime) leaves the widget stale until the next app open or periodic refresh. A dedicated
  background push-to-widget path would need an FCM/APNs payload change.
- Avatars are best-effort (initials otherwise) and are only refreshed when a file is absent or its
  length changes; a same-size photo replacement at an unchanged URL waits for the URL to change.
- Interactive previous/next requires iOS 17+ (deployment target 18.2, so all supported devices
  qualify). Lock-screen accessory families are read-only: WidgetKit does not allow interactive
  buttons there.
- `project.pbxproj` changes and native builds cannot be executed in the CI sandbox used for this
  change (no JDK/Gradle/Xcode). Section 9 lists the exact verification commands and a static
  checker that runs without a toolchain.

## 9. Verification (K4)

`scripts/verify-widgets.sh` performs toolchain-free structural checks: XML/plist parsing, every
`R.string` / `R.color` / `@string` / `@drawable` / `@layout` reference resolves, `WidgetContract`
literals match their mirrored Swift/Android values, no hard-coded `targetMessageId` remains in a
route, no `println` / `!!` in new widget code, and `git diff --check`. It is **not** a substitute for
compiling.

Full verification on a machine with JDK 17+, Android SDK, Xcode and CocoaPods-free KMP setup:

```bash
./gradlew :core:model:allTests :core:data:allTests :core:ui:allTests :shared:allTests
./gradlew :androidApp:assembleDebug
./gradlew :desktopApp:packageDistributionForCurrentOS
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'platform=iOS Simulator,name=iPhone 16' build
```

Then follow [`docs/qa/home-screen-widgets-release-checklist.md`](../qa/home-screen-widgets-release-checklist.md)
on a real device: both widgets on the picker, per-instance configuration, light/dark forcing,
previous/next, tap-to-message, sign-out, account switch, previews off, archived chats, offline and
lock-screen families.

## 11. 2026-11-05 E2EE preview extension

The original 2026-10-26 implementation excluded sealed rows and wrote signed-in JSON in clear.
Those details are superseded by the privacy rules above and `PROJECT_RULES.md` R-WIDGET-4.
`TrustedWidgetPreviewOpener` reuses `SealedPreviewOpener` for chat subtitles and
`DecryptMessageUseCase` for incoming cards; it compares the exact Room row before/after opening.
If an epoch key, peer pin, ciphertext binding or server preference is unavailable, the card
shows “New message” without implying an E2EE error. There is no migration: the DAO query changes
but Room's schema does not. Native widgets cannot open a legacy signed-in plaintext snapshot;
opening the upgraded app publishes a new encrypted one.

A widget is **not** an iOS APNs Notification Service Extension. The latter still needs a separate,
verified trust/key-access design to display a newly arrived message on the lock screen while the
app is suspended. No claim that this widget update fixes that independent notification path.
