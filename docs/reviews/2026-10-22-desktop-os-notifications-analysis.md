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

**The requirement is met and the design is right; the implementation is not yet "flawless".**

Five defects were found in this pass. Four were real correctness/privacy bugs in the code I shipped,
and all four are **fixed in this branch** (§4, F-1…F-5). What remains is not polish: one of the
open items is a **privacy gap that predates this feature but is materially worsened by it**, and
three are process gaps (tests, CI wiring, tray affordances) that the repository's own rules require.

| Dimension | Assessment |
| --- | --- |
| Requirement coverage (systray + native notification + same deep link) | ✅ complete, traceable (§3) |
| Layering / boundaries (domain port, platform adapter, UI decision) | ✅ clean, follows R-PERM-5 and R-DI-8 |
| One-announcement-one-surface rule | ✅ enforced in one place, on all three platforms |
| Concurrency / lifecycle | ⚠️ was broken in 3 places → fixed (F-1, F-2, F-3) |
| Privacy (what leaks onto a lock screen) | ❌ **open** — F-6, needs a product decision |
| Testability / coverage (R-TEST, Kover 80 %) | ❌ **open** — F-8, no test added |
| CI & static analysis (R §15, §16.3) | ⚠️ **not wired in the repo at all** — F-9 |
| Documentation (ADR, amendment, rules, review) | ✅ complete |
| Cross-platform regression risk (Android/iOS) | ✅ none: same gate, same push, no-op binding |

---

## 2. What the task asked for, and what was delivered

The request had four parts: **desktop OS notification**, **JVM systray**, **native notification**,
**same deep link `metochat://chat/<id>`**, motivated by "desktop currently only has the in-app
banner", reviewed from four senior perspectives.

| # | Requirement | Evidence | Status |
| --- | --- | --- | --- |
| R1 | A Desktop message reaches the user when the window is not in front | `RealtimeInAppNotificationCenter:95` opens the gate where there is no OS push; `App.kt:185-189` routes to the native surface | ✅ |
| R2 | JVM systray | `AwtDesktopNotificationService:58-68` (tray icon installed on first notification) | ✅ |
| R3 | Native OS notification | `AwtDesktopNotificationService:76-81` (`TrayIcon.displayMessage` on the EDT) | ✅ |
| R4 | Same deep link `metochat://chat/<id>` | `App.kt:240-246` → `handleDeepLink` (`App.kt:209`) → `DeepLinkRoutes.route` → `[HomeRoute, ChatRoute(id)]` | ✅ |
| R5 | No duplicate surface (banner **or** notification) | `App.kt:185-189`, one branch per announcement | ✅ |
| R6 | Desktop is no longer banner-only | supersedes ADR 0013 §5 premise; amendment added | ✅ |
| R7 | Four senior perspectives evaluated | review doc §8 (UI, UX, CMP, Kotlin) + desktop-app and SRE labels | ✅ |
| R8 | Project rules respected (English, strings in resources, no hardcoded versions, KMP-safe, no third-party push) | no new dependency; wording from `composeResources`; `metochat://` unchanged | ✅ |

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

### F-6 · P1 · **OPEN** · "Message preview off" is not honoured — the text reaches the lock screen

`NotificationPreferences.previewEnabled` is documented as *"off: a notification says what kind of
message arrived, never its text"* (`core/model/…/NotificationPreferences.kt:12`) and the send-push
function honours it. `InAppNotificationDecider` never reads it: `currentPreferences` is used only for
`mentionsEnabled` (`RealtimeInAppNotificationCenter:126-133` → `InAppNotificationDecider:100`).

**This is a pre-existing gap in the banner, but this change makes it materially worse**: the text
that used to appear in a window already on screen now appears in the **OS notification centre and on
the lock screen** — the one surface a bystander actually sees. A user who switched previews off for
privacy gets the opposite of what they asked for.

**Recommendation (needs a product decision, not a silent patch):** apply `previewEnabled` in the
announcement path itself — preferably in `InAppNotificationDecider` (so banner **and** notification
and the mobile banner all agree), falling back to the kind label the UI already has
(`ui_notification_photo`, `ui_notification_new_message`, …). That is ~10 lines plus a test, and it
brings the client in line with what the server already does. Until then the feature is *correct* but
not *trustworthy* on a shared or lock-screen-visible machine.

### F-7 · P2 · **OPEN** · No tray affordance besides "click me"

The icon has one action (bring the window forward, or open the last notification). There is no
right-click menu — no "Open MetoChat", no "Quit". On Windows and Linux a tray icon without a menu
reads as unfinished, and on a WM that does not show notifications it leaves the icon as a decorative
dot. Needs a `PopupMenu` and an exit hook from `desktopApp` (the window's close button is currently
the only way to quit).

### F-8 · P2 · **OPEN** · No test was added, and the module has a coverage rule

`PROJECT_RULES` §14 requires a regression test for every fix and **80 % coverage for `core:data`**;
§16.3 runs `koverVerify`. This change adds ~200 lines of untested code to `core:data` (the AWT adapter
and the no-op service) plus an untested gate in `RealtimeInAppNotificationCenter` — the class already
had no test. F-1…F-5 are exactly the kind of bug these tests would catch.

**Recommended shape** (cheap, no harness needed): extract the two pure decisions —
`NotificationSurface.forWindow(focused: Boolean)` and `RealtimeInAppNotificationCenter`'s
`shouldListen(platformIsDesktop, isInForeground, hasSubscribers)` — and unit-test them in
`core/data/commonTest` with the existing `runTest` style. Optionally a `jvmTest` for
`UnsupportedDesktopNotificationService` and for `AwtDesktopNotificationService.takePendingDeepLink()`
(no tray needed).

### F-9 · P2 · **OPEN** · The repository has no CI wiring, so none of the gates above actually run

`PROJECT_RULES` §16.3 describes `spotlessCheck`, `detekt`, `allTests`, `koverVerify` and the packaging
tasks. In this checkout there is **no `.github/` directory, no detekt/spotless/kover configuration and
no matching entry in `libs.versions.toml`** — so those tasks do not exist. Two consequences: the
gates in F-8 are aspirational, and any review (including my earlier one) that cites
`./gradlew detekt` is citing a command this repository cannot run. Wiring them is a separate change
and should not be smuggled into this PR, but the discrepancy belongs on the record.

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

## 5. Readiness backlog — what it takes to call this flawless

Ordered by value per unit of risk. **Bold** = blocks the "flawless" claim.

| # | Item | Owner | Acceptance criteria | Effort |
| --- | --- | --- | --- | --- |
| **B1** | **Honour `previewEnabled` in the announcement path (F-6)** | product + data | With previews off, neither the banner nor the OS notification contains message text, on all three platforms; the kind label is shown instead; a `commonTest` covers both states of the switch | S |
| **B2** | **Tests for the two new pure decisions (F-8)** | data | `shouldListen` and the surface choice covered in `core/data/commonTest`; `:core:data:jvmTest` green; no test needs a display | S |
| **B3** | **Compile + run the suite on a real toolchain** | CI | `:desktopApp:compileKotlin`, `:shared:compileKotlinJvm`, `:core:data:jvmTest`, `:shared:allTests` all green; iOS framework links | S |
| **B4** | **Manual acceptance matrix (ADR 0042, 12 steps) executed on Windows, macOS, one Linux** | QA | Every row passes, or is recorded as a documented platform behaviour; screenshots attached to the PR | M |
| B5 | Tray context menu: "Open MetoChat" / "Quit" (F-7) | desktop | Right-click opens a menu; both entries work; `desktopApp` exposes the quit hook | M |
| B6 | Wire `detekt`/`spotless`/`kover` and a CI workflow (F-9) | infra | The four §16.3 steps run on PRs and block merges; `koverVerify` passes with the 80 % rule | M |
| B7 | Extract the surface choice + `toDesktopNotification` mapping into `core:ui` so the whole wording/identity path is testable without a shell | architecture | No behaviour change; a UI test can assert banner-vs-notification wording from data alone | M |
| B8 | Consider a native bridge for Windows toasts / macOS `UNUserNotificationCenter` (permissions + click routing) | product + desktop | An ADR; `previewEnabled`/permission state observable; click always routes to the conversation | L |
| B9 | User-facing docs: what a desktop user can expect when notifications are blocked or on a lock screen | docs | One paragraph in the README/help, linked from the settings screen | S |

**Suggested order:** B3 → B2 → B1 → B4, then B5/B6 in parallel, then B8 if macOS click fidelity
matters to the release.

---

## 6. Product questions that must be answered (not code)

1. **Does "preview off" mean the text must also be hidden from the banner** (not just from pushes)?
   B1 assumes yes, for consistency and because the OS notification makes it visible to bystanders.
2. **Is "chat open, window unfocused = silent" acceptable?** It is consistent with mobile, but a
   desktop user with the chat open behind a browser may expect a notification.
3. **Close-to-tray?** Today the window's close button quits the app; the tray icon exists only after
   the first notification. Both change together or not at all.
4. **Should the tray icon exist from launch?** It makes the app feel installed and gives a stable
   "Open" target, but it changes the quit model (question 3).
5. **Is a native bridge (B8) in scope for this release**, or is the JDK tray good enough for now?

---

## 7. Verification status — what is and is not proven

**Proven by inspection** (file:line in this document): the requirement trace (§2), the surface
exclusivity, the deep-link identity, the layering, the Koin bindings on all three platforms
(`jvm: Awt…`, `android/ios: Unsupported…`), the `expect`/`actual` matrix, and the absence of a
reference cycle.

**Not proven — do not treat as green:**

- **Compilation.** No JDK and no Gradle distribution in this sandbox; the changes are reviewed, not
  compiled. The riskiest spots are the AWT generics/`suspendCancellableCoroutine` helper and the
  `KeyboardFocusManager` listener wiring.
- **Runtime behaviour on any OS.** Nothing was launched: no tray icon was drawn, no notification was
  posted, no click was delivered. ADR 0042's manual matrix is the only acceptance evidence planned.
- **Coverage.** No test exists for the new code (F-8), so neither coverage nor a regression net is
  demonstrated.
- **Static analysis.** detekt/spotless do not exist in this repository (F-9), so a green local run is
  not available even with a full JDK.

## 8. Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| F-6 ships as-is | User-visible privacy contract broken on the most visible surface | B1 before release; in the meantime the ADR must state the gap explicitly |
| AWT off-EDT or tray-unavailable paths regress | Announcement lost silently; nothing to debug from | F-4 fixed; log line exists; B4 exercises a tray-less Linux session |
| macOS click behaviour | Tap does not always land in the chat | Documented; B8 if unacceptable |
| No tests | F-1…F-5 class of bugs returns | B2 |
| Rules describe gates the repo does not have | False confidence in "CI is green" | B6, and corrected wording in this review |
| Feature looks retro on Linux | Perceived quality | Accepted trade-off in ADR 0042 §1; revisit with B8 |

---

## 9. Files

**Changed in this pass:** `core/model/…/notification/DesktopNotification.kt` (id) ·
`core/data/src/jvmMain/…/notification/AwtDesktopNotificationService.kt` (EDT, `isSupported`,
exception scope, click ownership) · `shared/src/jvmMain/…/DesktopFocus.jvm.kt` (application-level
focus) · `shared/src/commonMain/…/App.kt` (effect keyed on the message).

**Documentation:** this file; `docs/adr/0042-desktop-os-notifications.md`;
`docs/adr/0013-notifications.md` (amendment); `PROJECT_RULES.md` §11.8;
`docs/reviews/2026-10-22-desktop-os-notifications-review.md` (design record, corrected in §7 below).

**Correction to the design review:** its §7 cites `./gradlew detekt` — this repository has no
detekt/spotless/kover tasks (F-9). The command that exists is the compile/test set named in B3.
