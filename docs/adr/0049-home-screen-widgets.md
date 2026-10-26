# ADR 0049: Home-screen widgets (Android Glance + iOS WidgetKit)

- Status: Proposed
- Date: 2026-10-26
- Platforms: Android, iOS (Desktop has no home screen, so no widget)
- Related: ADR 0004 (offline first), ADR 0013 (notifications / deep links), ADR 0035 (theme),
  ADR 0048 (E2EE), R-NAV-13, R-OFF-1/6, R-LANG-3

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

## 2. Decision: a published snapshot, not a shared database

`WidgetSnapshotPublisher` (`core:data`, eager / application-scoped) observes the offline Room cache
— the app's single source of truth (R-OFF-1) — and writes one self-contained JSON
[`WidgetSnapshot`](../../core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/widget/WidgetSnapshot.kt)
plus a handful of small avatar images to a shared directory.

```
Room (conversations + messages)
        │ Flow
        ▼
WidgetSnapshotPublisher ──► WidgetSnapshotSink (expect per platform, bound in PlatformDataModule)
        │                            │
        │                            ├─ Android: filesDir/metochat_widgets + a targeted broadcast
        │                            ├─ iOS:     App Group container/metochat_widgets
        │                            └─ Desktop: no-op (keeps the Koin graph identical)
        ▼
   snapshot.json (JSON) + avatars/<name>.img (Base64 text files)
        │
        ├──► Android Glance widgets (2)   ── read the file, render RemoteViews
        └──► iOS WidgetKit widgets (2)    ── read the file, render SwiftUI
```

Why a file and not Room/DataStore directly:

- A widget cannot open the account's Room DB (it lives in the app's sandbox and belongs to one
  signed-in account), and we must not duplicate the schema in two native languages.
- A single denormalised JSON keeps the widget dumb: no Koin, no SQL, no network, no auth. It works
  **offline** and shows exactly what the app last knew.
- The snapshot is a *cache*, never a source of truth. Republishing is idempotent and cheap; the
  publisher coalesces bursts with a 250 ms debounce and `distinctUntilChanged`.

### Shared contract

[`WidgetContract`](../../core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/widget/WidgetContract.kt)
holds the directory name, file names, App Group id, Android refresh action and the `?message=`
query key, so the Kotlin producer, the Glance widgets and (mirrored as documented literals) the
WidgetKit extension cannot drift.

### Data sources (new DAO queries, no schema change)

- `ConversationDao.observeWidgetConversations()` — every cached conversation in chat-list order
  (pinned first, then newest), including archived ones. Used for the chat rows and as the index that
  resolves a message's conversation, title, sender and avatar. The table is bounded (R-OFF-8), so a
  full observation is cheap and needs no cursor.
- `MessageDao.observeRecentIncoming(viewerId, limit)` — the newest incoming **plaintext** messages
  across all conversations. Own messages and sealed (`is_encrypted`) rows are excluded: a widget
  shows what *arrived* and can never open E2EE ciphertext (ADR 0048). Deleted, system and unknown
  rows are dropped in the mapper.

Both are read from Room, so they are available offline and consistent with what the app draws.
Adding queries (not columns) needs no migration.

### Avatars

`WidgetSnapshotMapper` collects a set of `WidgetAvatarRef`s: a public profile-photo URL (direct
chats, group members) or a private `chat-media` object path (group photos).
`WidgetAvatarLoader` downloads them once (plain Ktor client for public URLs — so the anon key is
never attached to an arbitrary host — and `MediaRepository.loadImageBytes` for private ones),
caches the bytes in memory and prunes unreferenced entries. The sink writes each as a **Base64 text
file**: this avoids binary-file interop on Kotlin/Native and both native widgets decode it into a
bitmap. When no photo is available, the widget draws the sender's initials. Failure is never fatal.

### Refresh

- **Android**: after writing, the sink sends a `setPackage`-targeted `WIDGET_REFRESH` broadcast.
  `WidgetRefreshReceiver` in `:androidApp` calls `GlanceAppWidget.updateAll()` on both widgets.
  `core:data` cannot depend on `:androidApp`, so the broadcast is the indirection; the action string
  is in `WidgetContract`.
- **iOS**: WidgetKit is a Swift-only framework, unavailable to Kotlin/Native. The app asks
  `WidgetCenter.shared.reloadAllTimelines()` from `iOSApp.swift` when the scene becomes active or
  goes to the background (exactly when the user looks at the home screen). The widget timeline also
  refreshes on its own 15-minute policy.
- On both, `updatePeriodMillis` / the timeline policy is only a fallback.

### Privacy

- The snapshot is app-private. On Android it lives in `filesDir`, which `backup_rules.xml` and
  `data_extraction_rules.xml` already exclude from Auto Backup and device-to-device transfer
  (ADR 0048 §2.5). On iOS it lives in the App Group sandbox.
- The "show previews" notification switch is honoured: when `previewEnabled` is `false`, the
  mapper writes **no plaintext at all** (only `WidgetContentKind` labels), so a switched-off
  preview can never leak to the home screen (R-NOTIF-5 spirit).
- No tokens, keys, ciphertext or secrets are ever written.
- The publisher gates on **`SessionRepository.authState` together with `LocalDataOwner.userId`**:
  it only publishes while the session is `SignedIn` and the Room database belongs to that exact
  account, and clears on `SignedOut`. During session restore (`Loading`) and password recovery it
  emits nothing, so the last good snapshot is **not** wiped on every cold start (R-OFF-6 keeps the
  database during those states too). `sink.clear()` deletes every widget file and the avatar cache
  and refreshes the widgets to their sign-in empty state.

## 3. Widget A — "Chats"

A compact list. Each row shows the **profile photo** (or initials), the **name** (peer display name
/ @handle, or group title) and, on the right, the **unread count** as a badge. It also shows a
one-line last-message preview when previews are on. Tapping a row opens
`metochat://chat/<conversationId>` — the same deep link a notification uses (R-NAV-13), so the app
builds its own synthetic back stack behind the chat. Rows are capped by the widget's size.

## 4. Widget B — "Latest message"

Shows **exactly one message at a time**: the sender's avatar and name, the chat title (for groups),
the time, the body (or a kind label) and the chat's unread badge. Previous/next controls walk the
snapshot's `messages` list (newest first), one message at a time — the request's "scroll up/down to
see the previous and next messages".

`RemoteViews` / WidgetKit views cannot run a continuous gesture that swaps a single card, so the
"scroll" is realised as discrete up/down controls:

- **Android**: two `actionRunCallback` buttons. The per-instance index lives in a tiny file
  (`WidgetPageIndex`, next to the snapshot) so no DataStore/Glance-state dependency is needed; the
  callback clamps it and redraws with `updateAll()`.
- **iOS (17+)**: two `Button(intent: WidgetPageIntent(direction:))` controls backed by AppIntents,
  with the index in the App Group's `UserDefaults`. `WidgetCenter.reloadTimelines(ofKind:)` redraws.

This deliberately keeps the widget a *viewer*: it never marks messages read, never sends, and never
starts a conversation. It only opens the app.

## 5. Navigating to a specific message

A widget tap must land **on that message**, not merely in the chat. The link gains a query parameter:

```
metochat://chat/<conversationId>?message=<messageId>
```

`chatMessageDeepLink()` (`core:ui`) builds it; `chatMessageDeepLink` is also used by the tests.
Both ids are server UUIDs (`[A-Za-z0-9-]`), so no percent-encoding is needed. The Android manifest
and iOS `Info.plist` already register the `metochat://chat` host, and a query string does not change
host matching.

`DeepLinkRoutes` parses the `message` parameter and builds
`ChatRoute(conversationId, targetMessageId)`. `ChatRoute` gained a nullable `targetMessageId`
(default `null`, so every existing call site and test keeps working — R-NAV-3: an id only).
`ChatEntryProviderInstaller` hands it to the existing `ChatOpenIntents.requestJumpToMessage`, the
same mechanism starred messages and chat search already use: the chat's `ChatViewModel` consumes it,
sets `pendingJumpMessageId` and the timeline scrolls to and highlights the message (ADR 0002).

## 6. Native implementations

- **Android** (`androidApp/widget`, `androidx.glance:glance-appwidget` 1.2.0): `ChatsWidget` and
  `MessagesWidget` (`GlanceAppWidget`), their `GlanceAppWidgetReceiver`s declared in the manifest
  with `xml/*_widget_info.xml`, and `WidgetRefreshReceiver`. Glance is Android-only, so it is
  declared on `:androidApp`, never in `commonMain` (R-MOD / "Library selection rule"). UI strings
  live in `res/values/strings.xml` (R-LANG-3); colours adapt to day/night.
- **iOS** (`iosApp/WidgetExtension`, a new WidgetKit app-extension target in `project.pbxproj`):
  `MetoChatWidgetBundle` with the two `Widget`s, SwiftUI views, `TimelineProvider`s reading the
  snapshot, `WidgetPageIntent`, an App Group entitlement and an `Info.plist`. The Xcode target uses
  the project's existing `PBXFileSystemSynchronizedRootGroup` pattern, so adding Swift files needs
  no per-file entries.

## 7. Consequences

**Positive**

- Fast, offline, privacy-preserving quick access on both platforms.
- Widgets are pure views of one small file: no duplicated business logic, no Koin in an extension.
- Reuses the offline cache, the notification deep link and the existing "jump to message" flow.
- No Supabase schema change, no migration, no new permission.

**Costs / follow-ups**

- The widget shows the **last snapshot the app wrote**. A push that arrives while the app process is
  dead does not update the DB (realtime does that when the app is back), so the widget can be stale
  until the next open or periodic refresh. Wiring `MetoFirebaseMessagingService` / a background
  refresh to republish directly is a possible follow-up.
- Avatars are downloaded by the app on a best-effort basis; a failed download shows initials.
- Glance's Compose runtime and the CMP Compose runtime share the AndroidX runtime on Android; this
  is a known integration point to check when either library is bumped.
- Interactive previous/next requires iOS 17+ (the deployment target is 18.2, so all supported
  devices qualify).
