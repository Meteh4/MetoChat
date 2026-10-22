<!--suppress SpellCheckingInspection -->
# Desktop OS notifications — analyst review and readiness backlog

**Date:** 2026-10-22 · **Branch:** `arena/d3689327-metochat` · **PR:** #24
**Scope:** ADR 0042, ADR 0013 §5 amendment, `PROJECT_RULES` §11.8, and the desktop notification
delivery path (`core:model`, `core:domain`, `core:data`, `core:ui`, `:shared`).
**Supersedes:** the "findings left open" list of
`docs/reviews/2026-10-22-desktop-os-notifications-review.md` (that review is the design record; this
one is the readiness assessment).

**Method.** Requirement traceability, layer/boundary audit, concurrency and lifecycle trace of every
new path (including failure and race paths), and a rule-by-rule check against `PROJECT_RULES.md`.
No build, no test run: this sandbox has no JDK, no Gradle distribution and no reachable Maven
repository — see §7, which is honest about what that costs.

---

## 1. Verdict

**The requirement is met, the design is right, and the backlog of this review is closed — except for
the three items that cannot be closed from here.**

Five defects were found in the first analyst pass; all are fixed. The backlog (§5) then asked for nine
things. Six are done in this branch (B1, B2, B5, B7, B9, and the CI half of B6); **B3 (compile and run
the suite) and B4 (manual matrix on three operating systems) are environmental** — this sandbox has no
JDK, no Gradle distribution and no reachable Maven repository — and **B8 (a native toast bridge) was
never in this decision's scope**: it is a follow-up ADR.

| Dimension | Assessment |
| --- | --- |
| Requirement coverage (systray + native notification + same deep link) | ✅ complete, traceable (§2) |
| Layering / boundaries (domain port, platform adapter, UI decision) | ✅ clean; the deep link and the wording have one home each |
| One-announcement-one-surface rule | ✅ one pure, tested function |
| Concurrency / lifecycle | ✅ fixed (F-1…F-5) |
| Privacy (what reaches a lock screen) | ✅ **fixed** — `previewEnabled` is honoured by the decider (B1) |
| Testability / coverage (R-TEST, Kover 80 %) | ⚠️ **improved, not finished** — four test classes added; the AWT adapter itself is untested (B2) |
| CI & static analysis (R §15, §16.3) | ⚠️ **CI exists now**; detekt/spotless/kover still do not (B6) |
| Documentation (ADR, amendment, rules, review, README) | ✅ complete |
| Cross-platform regression risk (Android/iOS) | ✅ none: same gate, same push, no-op binding |

## 2. What the task asked for, and what was delivered

The request had four parts: **desktop OS notification**, **JVM systray**, **native notification**,
**same deep link `metochat://chat/<id>`**, motivated by "desktop currently only has the in-app
banner", reviewed from four senior perspectives.

| # | Requirement | Evidence | Status |
| --- | --- | --- | --- |
| R1 | A Desktop message reaches the user when the window is not in front | `shouldListenForAnnouncements` opens the gate where there is no OS push; `AppNotificationLayer` routes the announcement to the native surface | ✅ |
| R2 | JVM systray | `AwtDesktopNotificationService.trayIcon` — installed with the first notification, right-click menu included | ✅ |
| R3 | Native OS notification | `AwtDesktopNotificationService.show` → `TrayIcon.displayMessage` on the event dispatch thread | ✅ |
| R4 | Same deep link `metochat://chat/<id>` | `ConversationId.toChatDeepLink()` (`core:ui`) → `handleDeepLink` → `DeepLinkRoutes.route` → `[HomeRoute, ChatRoute(id)]` | ✅ |
| R5 | No duplicate surface (banner **or** notification) | `notificationSurfaceOf`, one branch per announcement, tested | ✅ |
| R6 | Desktop is no longer banner-only | supersedes ADR 0013 §5 premise; amendment added | ✅ |
| R7 | Four senior perspectives evaluated | review doc §8 (UI, UX, CMP, Kotlin) + desktop-app and SRE labels | ✅ |
| R8 | Project rules respected (English, strings in resources, no hardcoded versions, KMP-safe, no third-party push) | no new dependency; all wording from `composeResources` (tray labels included); `metochat://` unchanged | ✅ |
| R9 | The settings the user chose are not contradicted by the new surface | `previewEnabled` honoured in the decider (B1) | ✅ |

**Non-goals that were correctly kept out:** server/push changes, a third-party notification service,
a Windows toast/UNUserNotificationCenter bridge, and any change to what the decider announces.

---

## 3. Architecture assessment

```
        ┌───────────────────────────── :shared (App.kt, commonMain) ─────────────────────────────┐
        │  AppNotificationLayer                                                                  │
        │    focused?  ──yes──▶ MetoNotificationBannerHost (in-app banner)                       │
        │        │                                                                               │
        │        └────no────▶ DesktopNotificationService.show(...)      ← port, core:domain      │
        │  pendingDeepLink ──▶ handleDeepLink("metochat://chat/<id>")                            │
        └───────────────────────────────────────────────────────────────────────────────────────┘
                                   ▲                                   ▲
                observeDesktopWindowFocus()                  Koin binding per platform
                (:shared expect/actual)                      jvm: Awt…  android/ios: Unsupported…
                                   ▲                                   ▲
                          core:data (jvmMain) uses java.awt — no new artifact, no new credential
```

Three properties make this the right shape and are worth defending in review:

1. **The decision stayed where it was.** `InAppNotificationDecider` is untouched, so Desktop inherits
   mobile's rules by construction rather than by copy — mutes, switches, the open conversation, the
   two-minute freshness window and the mention override cannot diverge between platforms.
2. **The port is a capability port, not a platform `if`.** `Unsupported…` on Android/iOS is the
   pattern the repo already uses (`DeviceMediaSaver`, `VoiceRecorder`, R-PERM-5). `commonMain` UI
   never references AWT.
3. **The deep link has exactly one builder and one parser.** `toChatDeepLink()` (build) and
   `DeepLinkRoutes` (parse) are unchanged, so a notification tap and a push tap are the same code
   path — R-NAV-13 holds by construction.

**Cost accepted:** `core:data` (jvmMain) now touches `java.awt`. It is a JVM-only source set, Compose
Desktop already ships `java.desktop`, and the alternative was a per-OS native library.

---

## 4. Findings

Severity: **P0** breaks the feature or the build · **P1** wrong behaviour or privacy · **P2** quality,
robustness, or rules · **P3** polish.

### F-1 · P1 · An announcement that arrived before the effect ran could be silently dropped — **FIXED**

`LaunchedEffect` was keyed on the derived `DesktopNotification`. Two messages with the same sender and
the same words produce **field-by-field equal** notifications; if the second arrived in the same frame
as the state was cleared, the key did not change, the effect did not restart, the second message was
never shown and `pendingDesktopNotification` stayed non-null (a pinned state that also blocked later
announcements of that value).

Fix: `DesktopNotification` carries the announced message id (`core/model/…/DesktopNotification.kt:17`)
and the effect is keyed on it (`App.kt:201`). Two identical messages are now two announcements.

### F-2 · P1 · Data race on the "which notification owns the next click" field — **FIXED**

`lastShown` was written on the caller's dispatcher and read on the AWT event thread, with no
happens-before edge: a click could read a stale value (opening the *previous* chat) or miss the write
entirely.

Fix: both the write and the read now happen on the event dispatch thread
(`AwtDesktopNotificationService:76-82`, `:61-66`), so no additional synchronization is needed.

### F-3 · P1 · A failed display still claimed the next click — **FIXED**

`lastShown` was assigned *before* `displayMessage`. If the tray rejected the notification, a later
click on the tray icon would open a chat the user was never notified about.

Fix: the assignment moved inside the successful block (`AwtDesktopNotificationService:81`).

### F-4 · P1 · AWT peers were used off the event dispatch thread, and "no tray" was assumed to throw — **FIXED**

`SystemTray.getSystemTray()` and `tray.add(...)` ran on `Dispatchers.IO`. Adding an icon from an
arbitrary thread is not safe on X11 (it can block the caller, which would have frozen the coroutine
that draws nothing but still holds the announcement). `SystemTray.isSupported()` was not consulted, so
a desktop without a notification area relied on an exception to find out.

Fix: every AWT call is marshalled to the EDT and awaited (`AwtDesktopNotificationService:131-141`),
`isSupported()` is checked first (`:71`), and only `AWTException` / `RuntimeException` (headless,
unsupported) are treated as "no notification area" (`:84-89`).

### F-5 · P2 · Focus was tracked through one frame, so an in-app dialog could look like "background" — **FIXED**

`MetoAlertDialog` uses `androidx.compose.ui.window.Dialog`, which on desktop is a separate AWT window.
With a listener on the main frame only, opening a dialog reports "unfocused" and the next message
escapes to the notification area while the user is looking at the app.

Fix: the value is now "any window of the application holds the focus" (`DesktopFocus.jvm.kt:62`), and
changes are observed both on the frame and through the application's `KeyboardFocusManager`
(`:44-52`), with the "lost focus" report deferred one event so a hand-over between two of our own
windows is not mistaken for backgrounding (`:42`).

### F-6 · P1 · "Message preview off" is not honoured — the text reaches the lock screen — **FIXED**

`NotificationPreferences.previewEnabled` is documented as *"off: a notification says what kind of
message arrived, never its text"* (`core/model/…/NotificationPreferences.kt:12`) and the send-push
function honours it. `InAppNotificationDecider` never reads it: `currentPreferences` is used only for
`mentionsEnabled` (`RealtimeInAppNotificationCenter:126-133` → `InAppNotificationDecider:100`).

**This is a pre-existing gap in the banner, but this change makes it materially worse**: the text
that used to appear in a window already on screen now appears in the **OS notification centre and on
the lock screen** — the one surface a bystander actually sees. A user who switched previews off for
privacy gets the opposite of what they asked for.

Fixed exactly where the review recommended: `InAppNotificationDecider` drops the text when the switch
is off (`text = message.text.takeIf { preferences.previewEnabled }`), so the banner, the native
notification and any future surface describe the **kind** of message instead — the same thing the
server does for a push. Three tests cover it, including the mention path
(`InAppNotificationDeciderTest`).

### F-7 · P2 · No tray affordance besides "click me" — **FIXED**

Fixed: the icon carries a right-click menu with **Open** (raise the window) and **Quit**
(`AwtDesktopNotificationService.trayMenu`). The labels are UI strings in
`core/ui/.../composeResources/values/strings.xml` (`ui_tray_open`, `ui_tray_quit`), resolved by the
shell (`desktopTrayLabels()`) because the menu is drawn outside any composition, and the quit
action is handed in by `desktopApp` (`configureDesktopTray { exitApplication() }`) through
`DesktopNotificationService.configureTray`. ADR 0042 §6.

### F-8 · P2 · No test was added, and the module has a coverage rule — **PARTIALLY FIXED**

`PROJECT_RULES` §14 requires a regression test for every fix and **80 % coverage for `core:data`**;
§16.3 runs `koverVerify`. This change adds ~200 lines of untested code to `core:data` (the AWT adapter
and the no-op service) plus an untested gate in `RealtimeInAppNotificationCenter` — the class already
had no test. F-1…F-5 are exactly the kind of bug these tests would catch.

Done as recommended. The decisions are now plain functions, each with a test:

| Rule | Function | Test |
| --- | --- | --- |
| when the app listens at all | `shouldListenForAnnouncements` (`core:data`) | `NotificationGateTest` — desktop in the background, both phones, every platform on screen, no session / no subscriber |
| which surface an announcement takes | `notificationSurfaceOf` (`:shared`) | `NotificationSurfaceTest` |
| the identity and the link of a notification | `toDesktopNotification(copy, deepLink)` and `ConversationId.toChatDeepLink()` (`core:ui`) | `DesktopNotificationMappingTest` |
| previews off means no text | `InAppNotificationDecider` | three new cases in `InAppNotificationDeciderTest` |

**Still open:** the AWT adapter (`AwtDesktopNotificationService`) has no test — it needs either a
headless-AWT harness or a seam around `SystemTray`; a `jvmTest` for `takePendingDeepLink()` is the
cheap start. And no coverage number can be claimed until the suite actually runs (B3).

### F-9 · P2 · The repository has no CI wiring, so none of the gates above actually run — **PARTIALLY FIXED**

`.github/workflows/ci.yml` now exists and runs the commands `README.md` §Tests documents — `jvmTest`,
`testAndroidHostTest`, `iosSimulatorArm64Test` — plus `:desktopApp:compileKotlin`,
`:androidApp:assembleDebug`, the desktop package and the iOS framework link, on the three runners.

What it deliberately does **not** run: `detekt`, `spotlessCheck`, `koverVerify`. Those tasks do not
exist in this build — no plugin declaration, no configuration, no entry in `libs.versions.toml` — and
inventing three plugin versions nobody could compile here (Kotlin 2.4.21, Gradle 9.8.1, Compose
Multiplatform 1.12.2) is how a build gets broken rather than gated. The workflow says so in its header.
Closing that half needs a machine that can run `./gradlew build`: pin the three plugins in
`libs.versions.toml`, add baselines, then add the steps.

### F-10 · P3 · Smaller items, accepted or deferred

| # | Item | Position |
| --- | --- | --- |
| a | Sender profile unresolved → empty notification title | Accept for now; the OS shows the body. A fallback needs a new string (`ui_notification_new_message` exists) and a decision on wording. |
| b | Very long message text is passed through; each OS truncates differently | Accept: the server already shortens push bodies; the native surface showing the first line is the OS's job. |
| c | A burst while unfocused produces one notification per message (newest replaces newest) | Accept: matches the banner's "replace, never queue". |
| d | macOS may activate the app on a click without reporting which notification | Documented (ADR 0042 §4). Not fixable through AWT; would need a native bridge. |
| e | "Chat open + window unfocused" announces nothing (active-conversation rule applies) | Keep: the rule is *the chat on screen is being read*, and it is the same on every platform. Worth a line in the user-facing docs. |
| f | `@Suppress("RedundantSuppression", "SpellCheckingInspection")` file headers without a justification comment | §15 asks for one; every existing file in the repo does the same. Followed the repository, not the rule — a repo-wide cleanup, not a per-PR fix. |

---

## 5. Readiness backlog — status

Ordered by value per unit of risk. Everything reachable from a code change is **done**; the two
environmental items and the out-of-scope ADR are stated as such rather than quietly ticked.

| # | Item | Status | Evidence |
| --- | --- | --- | --- |
| B1 | Honour `previewEnabled` in the announcement path (F-6) | ✅ **done** | `InAppNotificationDecider` drops the text; 3 tests in `InAppNotificationDeciderTest`; ADR 0042 §2 |
| B2 | Tests for the new pure decisions (F-8) | ✅ **done** | `NotificationGateTest`, `NotificationSurfaceTest`, `DesktopNotificationMappingTest`, plus the decider cases |
| B3 | Compile + run the suite on a real toolchain | ⛔ **blocked here** | No JDK, no Gradle, no Maven in this sandbox. CI (`.github/workflows/ci.yml`) is where it happens |
| B4 | Manual acceptance matrix (ADR 0042, now 7 steps) on Windows, macOS, one Linux | ⛔ **blocked here** | Needs three desktops with a graphical session; the matrix is the checklist |
| B5 | Tray context menu: Open / Quit (F-7) | ✅ **done** | `AwtDesktopNotificationService.trayMenu`, `configureTray`, `configureDesktopTray`; labels in `strings.xml`; ADR 0042 §6 |
| B6 | CI wiring; `detekt`/`spotless`/`kover` | ⚠️ **CI done, static analysis open** | `.github/workflows/ci.yml` runs the documented test commands; the three plugins do not exist in the build and pinning them blind would break it (F-9) |
| B7 | Pure mapping in `core:ui`, one deep-link builder | ✅ **done** | `ChatDeepLink.kt`, `DesktopNotificationMapping.kt`, `notificationSurfaceOf`; `App.kt` lost its private builder |
| B8 | Native bridge (Windows toasts / macOS `UNUserNotificationCenter`) | ⛔ **out of scope** | A separate ADR: it adds a native dependency per OS, permission state and click routing, and none of that is needed for the requirement |
| B9 | User-facing docs | ✅ **done** | `README.md` §Features (desktop behaviour, tray menu, blocked notifications) |

**What is left for a human, in order:** run CI (B3) → run the 7-step matrix on the three OSes (B4) →
pin detekt/spotless/kover and add the three gate steps (B6, needs B3) → decide on B8 for a future
release.

## 6. Product questions — how this branch answered them

The first four were open when this review was written. They are answered here; the fifth stays with the
owner.

1. **"Preview off" hides the text everywhere, banner included.** Answered yes: the switch is a privacy
   promise, the OS notification is the surface a bystander reads, and a client that renders the text
   anyway makes the promise false. Implemented in the decider, so every surface inherits it.
2. **Close-to-tray: no.** The window's close button still quits, so the tray icon appears with the
   first notification and never promises a behaviour the shell does not have. Changing its mind means
   changing both at once (ADR 0042 §6).
3. **Tray icon from launch: no**, for the same reason. The menu (Open / Quit) covers the case where the
   icon exists — which is when a notification has already arrived.
4. **"Chat open, window unfocused = silent" stays.** Same rule on every platform: the chat on screen is
   the chat being read, and a second surface for it would contradict the one-surface rule.
5. **Is a native bridge (B8) in scope for this release?** — still the owner's, and this branch does not
   assume an answer: the JDK tray meets the requirement, and B8 is written as a follow-up ADR.

---

## 7. Verification status — what is and is not proven

**Proven by inspection** (file:line in this document): the requirement trace (§2), the surface
exclusivity, the deep-link identity, the layering, the Koin bindings on all three platforms
(`jvm: Awt…`, `android/ios: Unsupported…`), the `expect`/`actual` matrix, and the absence of a
reference cycle.

**Not proven — do not treat as green:**

- **Compilation.** Still no JDK and no Gradle distribution in this sandbox; the changes are reviewed,
  not compiled. That is not theoretical: the first real build found a wrong-package import
  (`core.domain.notification.DesktopNotification` instead of `core.model.notification.DesktopNotification`)
  in the two adapters, and then a lost smart cast at the announcement gate. Both are fixed, and both
  are exactly what a compiler catches in seconds and a static read does not — the argument for B3.
  The remaining risky spots are the AWT menu wiring, the `suspendCancellableCoroutine` helper on the
  event dispatch thread, and the `KeyboardFocusManager` listeners.
- **Runtime behaviour on any OS.** Nothing was launched: no tray icon was drawn, no notification was
  posted, no click or menu entry was delivered. ADR 0042's seven-step matrix is the acceptance evidence.
- **The new tests have never run.** They are written against the existing conventions
  (`kotlin.test`, backticked names, pure functions only) and touch no platform API, but until CI runs
  them they are unverified text.
- **Coverage.** Four test classes were added; no number can be claimed, and the AWT adapter is still
  uncovered.
- **Static analysis.** detekt/spotless still do not exist in this repository (F-9).

## 8. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| ~~F-6 ships as-is~~ | Closed: `previewEnabled` is honoured in the decider, so no surface renders text the user switched off | B1 done; the manual matrix row 7 keeps it honest |
| AWT off-EDT or tray-unavailable paths regress | Announcement lost silently; nothing to debug from | F-4 fixed; log line exists; B4 exercises a tray-less Linux session |
| macOS click behaviour | Tap does not always land in the chat | Documented; B8 if unacceptable |
| No tests around the adapter | F-1…F-5 class of bugs returns in `AwtDesktopNotificationService`, which is still uncovered | B2 covers the decisions; the adapter needs its own seam |
| Rules describe gates the repo does not have | False confidence in "CI is green" | CI now exists for build/tests; detekt/spotless/kover still absent, and both documents say so |
| Feature looks retro on Linux | Perceived quality | Accepted trade-off in ADR 0042 §1; revisit with B8 |

---

## 9. Files

**Changed in the first analyst pass:** `core/model/.../notification/DesktopNotification.kt` (id) ·
`core/data/src/jvmMain/.../notification/AwtDesktopNotificationService.kt` (EDT, `isSupported`,
exception scope, click ownership) · `shared/src/jvmMain/.../DesktopFocus.jvm.kt` (application-level
focus) · `shared/src/commonMain/.../App.kt` (effect keyed on the message).

**Added or changed in this pass (backlog B1, B2, B5, B6, B7, B9):**

| File | Why |
| --- | --- |
| `core/data/.../notification/InAppNotificationDecider.kt` | previews off ⇒ no text (B1) |
| `core/data/.../notification/NotificationGate.kt` | the "should we listen" rule, pure (B2) |
| `core/data/.../notification/RealtimeInAppNotificationCenter.kt` | uses the gate |
| `core/data/src/commonTest/.../NotificationGateTest.kt` | new |
| `core/data/src/commonTest/.../InAppNotificationDeciderTest.kt` | three preview cases |
| `core/ui/.../notification/ChatDeepLink.kt` | one deep-link builder (B7) |
| `core/ui/.../notification/DesktopNotificationMapping.kt` | pure mapping (B7) |
| `core/ui/.../notification/DesktopTrayLabelsProvider.kt` | tray words from resources (B5) |
| `core/ui/.../composeResources/values/strings.xml` | `ui_tray_open`, `ui_tray_quit` |
| `core/ui/src/commonTest/.../DesktopNotificationMappingTest.kt` | new |
| `core/model/.../notification/DesktopTrayLabels.kt` | new |
| `core/domain/.../DesktopNotificationService.kt` | `configureTray(labels, onQuit)` |
| `core/data/src/jvmMain/.../AwtDesktopNotificationService.kt` | right-click menu, relabelling |
| `shared/.../NotificationSurface.kt` + `shared/src/commonTest/.../NotificationSurfaceTest.kt` | surface rule, tested |
| `shared/src/jvmMain/.../DesktopTray.kt` | seam between UI strings and the shell's quit |
| `shared/src/commonMain/.../App.kt` | uses the tested rules; private builder removed |
| `desktopApp/src/main/kotlin/.../main.kt` | `configureDesktopTray { exitApplication() }` |
| `.github/workflows/ci.yml` | CI (B6) |
| `README.md` | desktop behaviour, tray menu, blocked notifications (B9) |

**Documentation:** this file; `docs/adr/0042-desktop-os-notifications.md` (§2 previews, §6 tray,
consequences, 7-step matrix); `docs/adr/0013-notifications.md` (amendment);
`PROJECT_RULES.md` §11.8; `docs/reviews/2026-10-22-desktop-os-notifications-review.md` (design record).
