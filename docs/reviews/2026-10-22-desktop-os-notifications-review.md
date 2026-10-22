<!--suppress SpellCheckingInspection -->
# Desktop OS notifications — senior review

**Date:** 2026-10-22 · **Branch:** `arena/d3689327-metochat` · **Scope:** ADR 0042 (new),
ADR 0013 §5 (amended), `PROJECT_RULES` §11.8 (new), `core:model` (`DesktopNotification`),
`core:domain` (`DesktopNotificationService`), `core:data`
(`AwtDesktopNotificationService`, `UnsupportedDesktopNotificationService`,
`RealtimeInAppNotificationCenter`, `DataModule`, the three `PlatformDataModule`s), `core:ui`
(`MetoNotificationCopy`, `MetoNotificationBanner`), `:shared` (`App.kt`, `DesktopFocus` ×4).

**Method:** full static read of every touched file, plus ADR 0013, ADR 0040, ADR 0023 and
`PROJECT_RULES.md`; the JVM/AWT behaviour and the Compose composition order were traced by hand,
including the failure paths (no notification area, no tap event, window focused while a notification
is pending). **This sandbox has no JDK, no Gradle distribution and no reachable Maven repository, so
nothing could be compiled or run.** Everything below is a static review; nothing here should be read
as a green build or a green test run.

> **Later pass (2026-10-22).** The findings below were revised and the backlog of
> `2026-10-22-desktop-os-notifications-analysis.md` was worked off: `previewEnabled` is now honoured,
> the tray has an Open/Quit menu, the wording and the deep-link builder live in `core:ui` (a single
> `ConversationId.toChatDeepLink()` replaces the private one referenced below), and four test classes
> cover the decisions. Line numbers in this document are from the first pass; the analysis document
> names the symbols instead.
>
> **Second pass.** A second, analyst-style review of the same branch
> (`2026-10-22-desktop-os-notifications-analysis.md`) revised five further findings — an announcement
> that could be dropped, two races around the click that owns a notification, AWT calls off the event
> dispatch thread, and focus tracked through a single frame. All five are fixed in the branch. That
> document is the readiness record and holds the current line numbers; the references below are from
> this first pass.

**Perspectives applied:** Senior UI designer · Senior UX designer · Senior Compose Multiplatform
developer · Senior Kotlin developer · `engineering-desktop-app-engineer` · `engineering-sre`.

---

## 1. Executive summary

The complaint was accurate and the gap was real, not cosmetic. `RealtimeInAppNotificationCenter`
refused to announce anything unless the app was in the foreground — correct for a phone, where the OS
push takes over — while Desktop had `UnsupportedPushMessaging` (`isSupported = false`). The two
guaranteed silence: a message that arrived while the window was behind a browser reached the user
only when they happened to look.

The fix keeps one announcement and gives it the surface that can reach the user:

| Window state | Surface | Where |
| --- | --- | --- |
| focused | in-app banner (unchanged) | `App.kt:185` |
| not focused | native OS notification (new) | `App.kt:188` → `AwtDesktopNotificationService` |
| Android / iOS | OS push (unchanged) | `AppNotificationLayer` early return, `App.kt:165` |

Three properties were treated as non-negotiable: **one message never produces two surfaces**, the
**deep link is literally the push deep link** (`metochat://chat/<id>`), and **the decision of what to
announce stays in `InAppNotificationDecider`** — the desktop path adds a delivery surface, not a
second set of rules.

No new dependency, no new version to pin, no new asset, no new backend surface: the JDK's
`SystemTray`/`TrayIcon` (ADR 0042 §1).

Two defects were found and fixed during the review (P1-1, P1-2). One is a documented platform
limitation (P2-1: macOS may not report the click). One is a known gap in this delivery (P2-4: no
automated test for the surface choice).

---

## 2. What the implementation does, in one page

1. **The port.** `DesktopNotificationService` (`core:domain`) carries `show(notification)`,
   `pendingDeepLink` and `takePendingDeepLink()`. `DesktopNotification` (`core:model`) carries
   `title`, `body`, `deepLink`, `conversationId` — data, never a sentence (R-LANG-3).
2. **The JVM adapter.** `AwtDesktopNotificationService` adds a code-drawn tray icon on first use and
   posts `TrayIcon.displayMessage` (`:64-77`). A tap stores the link and raises the window (`:51-61`,
   `:81-90`).
3. **The no-op adapter.** `UnsupportedDesktopNotificationService` is bound on Android and iOS, where
   the port must resolve but is never used (`PlatformDataModule.android.kt:70`,
   `PlatformDataModule.ios.kt:48`).
4. **The background gate.** `RealtimeInAppNotificationCenter` now asks the platform instead of
   assuming mobile: `announceInBackground` is true only for `PushPlatform.Desktop` (`:65`, used at
   `:95`).
5. **The surface choice.** `AppNotificationLayer` follows window focus
   (`observeDesktopWindowFocus()`, `App.kt:176`): focused → banner, otherwise → a pending native
   notification (`App.kt:181-203`).
6. **The wording.** Extracted from the banner into `InAppNotification.toNotificationCopy()`
   (`MetoNotificationCopy.kt:45`), so the banner (`MetoNotificationBanner.kt:124`) and the native
   notification (`App.kt:235`) cannot drift apart.
7. **The tap.** `pendingDeepLink` → `handleDeepLink` (`App.kt:206-210`) → `DeepLinkRoutes` →
   `[HomeRoute, ChatRoute(id)]`, the existing R-NAV-13 path with no special case for desktop.

---

## 3. Findings found and fixed during this review

### P1-1 · A tap on the tray icon would reopen a chat the user had already read

First draft stored the link when the *notification was shown* and consumed it on any tray action.
Consequence: the user reads the message, later clicks the tray icon to bring the window forward, and
is thrown back into that chat — navigation the user did not ask for, minutes after the fact.

Fixed: the link is stored **on the tap**, and the tap spends the notification it belongs to
(`AwtDesktopNotificationService:49-59`, `:65`). A second tap only raises the window. ADR 0042 §4.

### P1-2 · The wording of an announcement was resolved where only a composable can resolve it

`stringResource` needs a composition. The collector that receives announcements is a coroutine, so
the first draft would have called it from a non-composable context — a compile error, and, if
"fixed" by hoisting the string into `core:data`, a second place where notification wording lives
(violating R-LANG-3 and R-NOTIF-2).

Fixed: the collector only parks the announcement in state (`App.kt:188`); the composable body words
it and hands it to the effect (`App.kt:195-203`). The wording stays in `core:ui`, in one function
used by both surfaces.

### P1-3 · The banner and the native notification would have had two copies of the same sentence

The banner's title/body logic (group title, mention wording, kind labels, plurals) was private to
`MetoNotificationBanner`. Duplicating it for the native path would guarantee drift — one place fixes
the mention wording, the other keeps the old one.

Fixed: `MetoNotificationCopy.kt` owns it; the banner destructures the result
(`MetoNotificationBanner.kt:124`). A future third surface has exactly one place to read.

---

## 4. Findings left open

### P2-1 · macOS may not tell the app which notification was clicked (accepted)

`TrayIcon.displayMessage` maps onto NSUserNotification/UNUserNotificationCenter on macOS; a click may
activate the app **without** an `ActionEvent`. The window then comes forward and stays on its screen.
Deliberate: the alternative — guessing a conversation from "the newest notification" on any focus
gain — navigates the user without a tap. Documented in ADR 0042 §4 and in the manual matrix below.

### P2-2 · The tray icon appears with the first notification, not at launch (accepted)

The window's close button quits the app (no "close to tray"), so a tray icon present from launch
would promise a behaviour the shell does not have. It is added with the first notification and stays
for the session (`AwtDesktopNotificationService:64-70`). Consequence for support: a user who never
receives a notification never sees an icon, which is expected, not a bug.

### P2-3 · Notification permission is invisible to the app (accepted)

AWT exposes no "may I post notifications" API. The app cannot show a permission prompt, cannot detect
a system-level block, and does not pretend to: the announcement is still a row in the chat list with
its unread count. If this ever needs to be first-class, it becomes a per-platform port of its own (a
Windows toast API and a macOS UNUserNotificationCenter bridge) — an ADR, not a patch.

### P2-4 · The surface choice has no automated test (open)

`AppNotificationLayer` picks the surface from a focus flow; `AwtDesktopNotificationService` talks to
AWT. Neither is covered by a test, and `RealtimeInAppNotificationCenter` still has none (it had none
before this change either — the decision it feeds, `InAppNotificationDecider`, is the tested part).
The honest options are a Compose UI test with a faked `DesktopNotificationService` (needs the
repository-wide harness that does not exist yet) or extracting "which surface for this state" into a
pure function and unit-testing that. The second is cheap and is the recommended next step; it is not
in this delivery because it cannot be compiled here.

### P2-5 · A message racing with minimise/restore can be swallowed (accepted)

Any change of (account, foreground, subscribers) resets the decider's baseline. On Desktop, going to
the background and coming back therefore discards announcements for messages that arrived in the
milliseconds of the transition. The alternative — not resetting on Desktop — would re-announce
everything the user already saw as a native notification. Documented in ADR 0042 §3.

---

## 5. What was already right and must be kept

- **`InAppNotificationDecider` is untouched.** Own messages, system/deleted messages, the two-minute
  freshness window, mutes, the switches, the open conversation and the mention override all stay
  exactly where they were. Desktop inherits mobile's rules by construction, not by copy.
- **The deep link is not a new format.** `toChatDeepLink()` builds `metochat://chat/<id>`; `DeepLinkRoutes`
  turns it into `[HomeRoute, ChatRoute(id)]`; the back stack behind the chat is the app's own
  (R-NAV-13). The desktop path reuses it verbatim (`App.kt:206-210`, `:240`).
- **The banner's behaviour is unchanged**: one at a time, newest replaces older, five seconds, tap
  dismisses and navigates.
- **Android and iOS are untouched behaviourally**: same gate, same push, a no-op binding.
- **`core:data` gained no new dependency.** `SystemTray` is JDK; the desktop distribution already ships
  `java.desktop` for Compose.

---

## 6. Decisions for the owner

| # | Decision | Recommendation |
| --- | --- | --- |
| D1 | JDK `SystemTray`/`TrayIcon` instead of a native-notification library | Keep. Zero dependencies, zero credentials, works on all three packaged OSes; the cost is P2-1 (macOS click) and a visibly retro look on Linux. |
| D2 | No tray icon at launch | Keep, unless "close to tray" is wanted; then both change together. |
| D3 | No notification permission surface | Keep, and do not claim otherwise in the UI. |
| D4 | One announcement, one surface, never both | Keep — this is the rule the feature is judged by (R-NOTIF-1). |
| D5 | Extract the surface choice into a tested pure function (P2-4) | Do it next; it is a ~20-line change with a unit test. |

---

## 7. Verification

### Compile and tests (not runnable in this sandbox)

`./gradlew :desktopApp:compileKotlin :shared:compileKotlinJvm :core:data:jvmTest :shared:allTests` —
**not run**: no JDK, no Gradle distribution and no reachable Maven repository in this environment.
(There is no `detekt` task in this repository: no detekt/spotless/kover configuration exists — see the
analysis document, F-9.) The following were checked
by hand instead:

- imports added/removed match the symbols used in every touched file (no unused import left in
  `MetoNotificationBanner.kt`, which lost its string/plural imports with the extracted wording);
- `MutableStateFlow` overriding `StateFlow` is a legal covariant `val` override;
- the AWT calls used (`SystemTray.getSystemTray`, `TrayIcon.displayMessage`, `TrayIcon.imageAutoSize`,
  `Window.getWindows`) are JDK 11+ API, matching `jvmTarget`/`compileSdk` conventions;
- the `expect`/`actual` pair exists for every target of the matrix (android, jvm, iosArm64,
  iosSimulatorArm64) — the iOS actual serves both iOS targets through the default hierarchy;
- `DesktopNotificationService` resolves in every platform module (jvm: `Awt…`, android/ios:
  `Unsupported…`), so `koinInject` in `AppNotificationLayer` cannot fail at startup;
- no composable call was placed in a coroutine or a non-inline lambda (P1-2);
- the deep link string is byte-identical to the banner's (`App.kt:240` vs `App.kt:219`).

### Manual acceptance matrix

| # | Step | Expected |
| --- | --- | --- |
| 1 | Window focused, message from another account | Banner, **no** OS notification |
| 2 | Window in the background, message | OS notification with sender/group title and the message |
| 3 | Tap the notification | Window forward, chat open, chat list behind it, Back leaves the chat |
| 4 | Ignore the notification, later click a chat yourself | No unexpected navigation |
| 5 | Mute the conversation, message while unfocused | Nothing |
| 6 | Mention in a muted group, message while unfocused | Native notification with the mention wording (ADR 0040) |
| 7 | Turn "group messages" off, group message while unfocused | Nothing |
| 8 | Message to the chat that is open, window focused | Nothing (active conversation) |
| 9 | Sign out / sign in on desktop | No notification for messages of the previous account |
| 10 | Linux session without a notification area | Log line, no crash, banner still works when focused |
| 11 | macOS click on the notification (P2-1) | Window forward; the chat is **not** guaranteed to open — the message is at the top of the chat list |
| 12 | Leave the app unfocused for an hour, come back | No burst of banners for messages already notified |

---

## 8. Expert verdicts

**Senior UI designer.** The native notification shows exactly the two lines the banner shows — title:
the group or the person; body: what was said or what was sent — because both read
`toNotificationCopy()`. It is not styled beyond what the OS allows (AWT offers title, body and an
icon, nothing else), which is the right call: a system notification that imitates the app's glass
look is a notification that looks broken in the user's notification centre. The tray icon is a
16 px code-drawn accent mark, deliberately plain: it must survive at 16/32 px and read as "MetoChat"
next to dozen others, and it avoids adding a binary asset to three distribution formats. The one
thing it cannot do is carry the sender avatar; that is an AWT limitation, not a design choice.

**Senior UX designer.** The feature closes a hole rather than adding a surface: before it, a desktop
user behind another window had **no** channel. The rules that make it trustworthy are all inherited —
nothing is announced for the conversation on screen, nothing for a muted chat, nothing for the user's
own message, nothing older than two minutes — so the notification is never "more" than the app would
have said. "Never both surfaces" is the heart of it: two answers to one message teach users to
distrust both. Ignoring a notification is respected (the link is spent on a tap, P1-1), so the app
never hijacks a window the user brought forward themselves. The two compromises are stated in the UI
contract rather than hidden: macOS may not land in the chat (P2-1), and a blocked notification area
means silence plus an unread count (P2-3).

**Senior Compose Multiplatform developer.** The composition stays one code path: `AppNotificationLayer`
is `commonMain`, the mobile early-return is untouched, and the only platform-specific piece is
`observeDesktopWindowFocus()` — an `expect`/`actual` whose mobile actuals are `flow(true)`, i.e. the
banner keeps its present behaviour on Android and iOS without a conditional. Resolving the copy
inside composition and parking the announcement in state (`App.kt:179-203`) is the only shape that
works: compose resources are composable-only, and a coroutine that collected a `String` would either
need a second wording source or a `withContext` that cannot exist. State writes from the collector
are cheap (`InAppNotification` is immutable, one update per announcement) and the effect key is the
notification itself, so a burst does not stack notifications. One thing to watch: the focus flow is
`remember`ed, so it is cancelled with the layer — a leaked AWT listener would show up as a stale
surface choice, and the `awaitClose` releases it (`DesktopFocus.jvm.kt:33`).

**Senior Kotlin developer.** The port/adapters split follows R-PERM-5's precedent (`Unsupported…` for
platforms without the capability), the JVM adapter is `internal` like every other implementation in
`core:data`, and the DI binding is per platform module, not a `commonMain` "if desktop" — R-DI-8 kept.
`systemTray` failures are caught and logged, never surfaced as an error the user caused, which is the
only defensible behaviour for a capability the operating system may not have. The weak point is the
same one the repository already has: `RealtimeInAppNotificationCenter` grew a constructor parameter
and still has no test; its gate (`announceInBackground || isInForeground`) is two booleans that would
be three lines of a unit test if the class were decomposed to a pure predicate (P2-4, D5).

**`engineering-desktop-app-engineer`.** Distribution holds: no new artifact, `java.desktop` already
present for Compose, `--enable-native-access=ALL-UNNAMED` still covers AWT's native bits on JDK 24+,
and nothing needs a signing identity or a store entitlement. The tray icon being drawn in memory means
no `dmg`/`msi`/`deb` resource change and no dpi-dependent asset to maintain. `TrayIcon` is old API but
it is the only cross-OS notification in the JDK; its known oddities (Linux shells that do not
implement the tray spec, macOS clicks) are handled as documented behaviour instead of as crashes.

**`engineering-sre`.** No server, schema, Edge Function or secret changes: the feature runs entirely
in the client and cannot fail a deployment. At runtime, the added work is one refetch per realtime
tick while the window is unfocused — the same query the chat list already runs, on a device with
power to spare, and it stops with the network or the session. Failures are logged once with a stable
tag (`DesktopNotification`) and never retried in a loop, so a desktop without a notification area does
not produce log spam. There is no metric to alert on and none is needed: a notification that is not
shown is invisible to the backend by design (no push registration involved).

---

## 9. Files touched

**New:** `core/model/…/notification/DesktopNotification.kt` ·
`core/domain/…/notification/DesktopNotificationService.kt` ·
`core/data/src/jvmMain/…/notification/AwtDesktopNotificationService.kt` ·
`core/data/src/commonMain/…/notification/UnsupportedDesktopNotificationService.kt` ·
`core/ui/…/notification/MetoNotificationCopy.kt` ·
`shared/src/commonMain/…/DesktopFocus.kt` + `DesktopFocus.android.kt` / `.ios.kt` / `.jvm.kt` ·
`docs/adr/0042-desktop-os-notifications.md` · `docs/reviews/2026-10-22-desktop-os-notifications-review.md`.

**Modified:** `shared/App.kt` · `core/data/…/notification/RealtimeInAppNotificationCenter.kt` ·
`core/data/…/di/DataModule.kt` · `core/data/src/{android,ios,jvm}Main/…/di/PlatformDataModule.*.kt` ·
`core/ui/…/notification/MetoNotificationBanner.kt` ·
`core/domain/…/notification/PushMessaging.kt` (KDoc) ·
`core/domain/…/notification/repository/InAppNotificationCenter.kt` (KDoc) ·
`docs/adr/0013-notifications.md` (amendment) · `PROJECT_RULES.md` (§11.8, R-NOTIF-1…4).
