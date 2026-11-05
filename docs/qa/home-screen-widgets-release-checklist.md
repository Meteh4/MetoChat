<!--suppress SpellCheckingInspection -->
# Home-screen widgets — release validation checklist (ADR 0049)

Use this checklist on the exact release commit, on **physical devices**. Unit tests protect the
publisher state machine, deep links, balancing and the payload; they cannot prove launcher previews,
WidgetKit timelines, App Group entitlements, process death, sign-out or the "jump to message" path.

Record the commit SHA, device model, OS version, toolchain versions and command output with the
release evidence. `scripts/verify-widgets.sh` is a toolchain-free structural check, **not** a build.

## Build gates

- [ ] `./gradlew :core:model:allTests :core:data:allTests :core:ui:allTests :shared:allTests`
- [ ] `./gradlew :androidApp:assembleDebug :desktopApp:classes`
- [ ] `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64`
- [ ] `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,name=iPhone 16' build`
- [ ] Archive the signed iOS app **including the `WidgetExtension.appex`** and confirm the App Group
      entitlement (`group.com.metoly.metochat.Metochat`) is present on both the app and the extension.
- [ ] `bash scripts/verify-widgets.sh` passes.
- [ ] `git diff --check` is clean.

## Required hardware matrix

| Device | Minimum coverage | Result / evidence |
| --- | --- | --- |
| Android, current OS | picker previews, configuration, reconfigure, resize, refresh | |
| Android, app min SDK | `previewImage` fallback, config Activity, layout on small cells | |
| Android, OEM launcher (e.g. Pixel / Samsung) | widget deletion cleanup, lock-screen policy | |
| Physical iPhone, current iOS | App Group, Edit Widget form, interactive buttons | |
| Physical iPhone with lock-screen widgets | accessory families, dark/lock-screen appearance | |
| Desktop JVM | app still starts with the no-op widget sink/reloader | |

## First install and picker

- [ ] A **fresh install before first launch** shows the "Open MetoChat once to set up your widgets"
      empty state, with a working tap that opens the app — never a blank rectangle or a crash.
- [ ] Android 12+ picker shows the real `previewLayout` with chat names/messages; older launchers
      show the vector `previewImage`. iOS gallery shows the SwiftUI placeholder snapshot.
- [ ] Adding a widget from the picker opens the configuration screen; Back/`RESULT_CANCELED` removes
      the widget instead of leaving a half-configured instance.
- [ ] Adding a second widget of the same kind keeps its own scope, previews, unread filter, theme and
      page index. Deleting one does not affect the other.

## Data correctness

- [ ] The **Chats** widget shows each chat's profile photo (or initials), name and, on the right, the
      correct unread count. Tapping a row opens exactly that conversation.
- [ ] The **Latest message** widget shows the sender's photo (or initials), sender name, group title
      for groups, the message text or its kind label, and the unread badge.
- [ ] Only **incoming** messages appear. Own messages, deleted messages, system events and sealed
      E2EE rows never appear.
- [ ] A busy group cannot starve the feed: send ten messages to one group and one to another chat,
      then confirm the other chat still appears within the first `PER_CHAT_CAP * chats` pages.
- [ ] Archived conversations are absent from chat rows, the message feed and the unread total.
- [ ] After opening a chat in the app, the widget's unread badge clears on the next refresh (without
      the widget itself marking anything read).

## Previous / next and tap-to-message

- [ ] The widget always shows **one** message at a time. Up/down (Android) or chevrons (iOS) move
      exactly one item, clamp at both ends and show "n of m" with the filtered count.
- [ ] With a widget scoped to one chat, paging never leaves that chat's timeline.
- [ ] Tapping the message card opens the chat scrolled to and highlighting that exact message.
- [ ] Tapping a widget message **while that chat is already open** jumps within the live chat instead
      of pushing a duplicate chat entry; Back returns to the previous screen once.
- [ ] Kill the app from the widget deep link target, then restore it from saved state: no stale jump
      is replayed (K3).
- [ ] Tap the same widget message twice in a row: both jumps happen.
- [ ] A deep link with `?message=` on a chat that no longer exists opens the app without a crash and
      does not leave a pending request behind.

## Configuration options

- [ ] **Show**: all / direct only / groups only / one selected chat. The chat list in the picker is
      populated from the app's own snapshot; a selected chat that is deleted later falls back to all.
- [ ] **Show message previews**: turning it off on one widget hides text on that widget only, while
      another widget with previews on still shows text. The app-level notification preview switch
      always wins: when it is off, no widget shows plaintext.
- [ ] **Unread conversations only**: read-only rows disappear and the header total matches the rows
      drawn.
- [ ] **Colour scheme**: follow app / light / dark. Forcing light while the OS is dark (and vice
      versa) keeps the widget's background, text and badge in the forced scheme; "follow app" matches
      the app's theme preference, not just the OS.
- [ ] Deleting a widget and adding a new one starts with defaults (no leaked choices/page index).

## Privacy, session and lifecycle

- [ ] Sign out: every widget switches to "Open MetoChat to see your chats" **immediately**, avatars
      are gone from the shared directory, and no stale chats remain on the home screen (K2).
- [ ] Sign in as a **different account**: no previous account's name, photo or message appears at
      any point; the signed-out state is shown until the new snapshot is published.
- [ ] Cold start / session restore does not wipe the last good snapshot (K1): the widget is never
      briefly empty while the session is loading.
- [ ] Inspect `snapshot.json` on-device (`adb shell run-as` or the Xcode Devices App Group
      container): while signed in it begins with `mcw1:` and contains **no JSON or message text**.
      When signed out it is the empty JSON marker and the widget-only key is deleted.
- [ ] Direct and group E2EE incoming text appears on the Chats and Latest messages widgets after
      the app has the ciphertext, a trusted key and a freshly confirmed preview preference.
      With previews off, missing trust/epoch key, no connection or a failed Keychain/Keystore
      read, the widget shows only generic wording and never guesses at plaintext.
- [ ] Upgrading from a legacy plaintext signed-in snapshot never displays its content before
      the app publishes a new encrypted snapshot. Sign out and switch accounts to verify no
      old preview survives. Verify iOS app + WidgetKit signed Keychain groups on a real device.
- [ ] A malformed/truncated `snapshot.json` or a corrupt avatar file shows an empty state or
      initials; neither crashes the widget process.
- [ ] A crafted `avatarFileName` such as `../../databases/metochat.db` is rejected by both native
      readers.
- [ ] No widget data appears in an Android backup / device-to-device transfer, and no plaintext is
      logged (Kermit only, no `println`).

## Refresh and reliability

- [ ] A new message received while the app is in the foreground updates both widgets within a second
      (Room flow → publisher → explicit broadcast / WidgetKit reload).
- [ ] A push received while the app is backgrounded updates the widget after the app returns, or on
      the 15-minute timeline fallback if the process never wrote to Room.
- [ ] Turning the device to dark/light while a widget is visible keeps colours correct.
- [ ] Force-stop the app, then place/refresh a widget: it renders the last snapshot offline and never
      touches the network.
- [ ] Simulate one failed disk write (full storage / read-only container in a debug build): the
      publisher retries and does not take down the application scope.
- [ ] Rapid message bursts (50 messages in a second) produce one final, correct snapshot, not 50
      redraws.

## iOS specific

- [ ] Edit Widget offers scope, previews, unread-only and colour scheme; the "one selected chat"
      list comes from the App Group snapshot, not hard-coded data.
- [ ] `WidgetCenter.reloadAllTimelines()` is requested after sign-out as well as after normal
      publishes; no stale timeline persists.
- [ ] Accessory rectangular/inline lock-screen widgets render the newest message/sender and honour
      the preview switch. They contain no interactive buttons.
- [ ] `metochat://` with no host (the "open app" link) simply foregrounds the app.

## Accessibility and polish

- [ ] Every arrow/button has a content description; text has sufficient contrast in both schemes.
- [ ] Names/messages truncate with an ellipsis; a very long group title or emoji-only name never
      breaks the layout.
- [ ] Small (2×2), medium and large sizes all render without clipping; resizing on Android does not
      lose the current page.
- [ ] No animation, flashing or flicker when avatars are re-published unchanged (Y4).
