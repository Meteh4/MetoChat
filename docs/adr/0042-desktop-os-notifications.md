<!--suppress SpellCheckingInspection -->
# ADR 0042: Desktop OS notifications — the system's notification area as the surface behind the window

- **Status:** Accepted
- **Date:** 2026-10-22

## Context

ADR 0013 gave the app notifications on all three platforms and decided, in its §5, that **Desktop
shows the in-app banner and no OS notification**: a desktop app "is either on screen or not running",
so the banner was believed to cover it.

That belief is wrong in the one case that matters. A desktop application is very often **running and
not in front**: behind a browser, on another virtual desktop, minimised, or simply not the focused
window. `RealtimeInAppNotificationCenter` was written for the phone and refuses to announce anything
while the app is not in the foreground, because on Android and iOS the OS push covers that case. On
Desktop there is no OS push (`UnsupportedPushMessaging`, `isSupported = false`), so the two halves
cancel out: the message arrives, the app decides not to say anything, and the user hears about it
when they happen to come back — possibly hours later. From the user's side the desktop app has no
notifications at all.

The task: give Desktop an OS notification, on the JVM, with the **same deep link** a push carries
(`metochat://chat/<id>`), so the tap lands in the conversation with the app's own back stack behind
it (R-NAV-13). Constraints from PROJECT_RULES: everything in one `shared` module that also builds for
Android and iOS; no third-party notification service (§1); no new hard-coded versions (§2); no
library in `commonMain` that is not KMP.

## Decisions

### 1. The JDK's own notification area — no new dependency at all

`java.awt.SystemTray` and `java.awt.TrayIcon` are in the JDK, work on Windows, macOS and the Linux
desktops that implement the system tray, and need no credentials, no account and no extra artifact in
a Compose Desktop distribution (dmg/msi/deb). `TrayIcon.displayMessage` hands the notification to the
OS: the platform draws it, keeps it in its notification centre, and shows it whether or not the app
is focused. That is precisely the gap ADR 0013 §5 left.

Alternatives were rejected:

- **A native-notification library** (`notify-jvm`, `java-dbus`, `libnotify` bindings). Cross-platform
  coverage would mean one library per OS plus a native binary per distribution, for a feature whose
  whole content is "the system shows a balloon". It also adds a version to pin (§2) and a
  commonMain-vs-JVM split (§3) for no gain.
- **A web-based notification through the OS** (a Supabase Edge Function sending Web Push). Web Push
  targets a browser service worker, and the desktop app is not a browser page; it would reintroduce
  the third-party service §1 rules out and still need a push subscription per installation.
- **Keeping the banner only, and raising the window.** Stealing focus from whatever the user is doing
  is worse than not notifying at all.

The system tray icon is part of the same decision rather than a bonus: `displayMessage` requires the
tray icon to be added, and an application that shows notifications needs a stable presence in the
notification area. It also gives the user the conventional way back to a window they cannot see. The
icon is added with the first notification and stays for the session, rather than at launch: the
window closes the app (there is no "close to tray"), so an icon that is there before any notification
would promise a behaviour the shell does not have.

No image asset is added: the icon is drawn in code (`BufferedImage`, 16 px, the brand accent), so
every distribution keeps working without a new resource pipeline.

### 2. One announcement, two surfaces, and never both

`DesktopNotificationService` (core:domain) is the new port; `AwtDesktopNotificationService`
(core:data/jvmMain) is the JVM implementation; `UnsupportedDesktopNotificationService` is bound on
Android and iOS, where the OS push channel already exists and the port is never asked to do anything.

`AppNotificationLayer` (shared/App.kt) picks the surface from whether the window is focused
(`observeDesktopWindowFocus()`, an `expect`/`actual` that is `true` forever on the mobile actuals):

- **focused** → the in-app banner (unchanged, ADR 0013 §5);
- **not focused** → the native notification.

The two never appear together for one message, which is the rule the whole feature is built on: two
surfaces answering one message is worse than either alone.

The wording is not duplicated. `InAppNotification` still carries data, not a sentence (R-LANG-3); the
UI still words it, and both surfaces read that wording from the same place
(`InAppNotification.toNotificationCopy()`, core:ui) — a group title, a sender, a message preview or
the label of its kind, with the mention wording of ADR 0040. Which message is announced at all stays
where it was: `InAppNotificationDecider` — so no message of the user's own, nothing older than two
minutes, nothing muted, nothing switched off, nothing for the conversation on screen, and a mention
still overrides the mute it overrides for push.

The **message previews** switch is honoured in the same place (ADR 0013 §6): with previews off the
announcement carries no text, so the banner and the OS notification both describe the *kind* of
message — which is what the server does for a push. Without it, moving the announcement onto the
system's notification centre would have put text on a lock screen for a user who explicitly asked
for none.

### 3. Desktop keeps listening in the background

`RealtimeInAppNotificationCenter` gated its work on `isAppInForeground`, which was the mobile
assumption made explicit. It now asks the platform: the gate is skipped when `PushMessaging.platform`
is `Desktop`, because there is no OS push to take over. Nothing else about the center changes, and
the mobile behaviour is byte-for-byte what it was.

This is deliberately not "listen everywhere": on Android and iOS listening in the background costs
battery and duplicates a push that already happened, so the gate stays for them.

One consequence is inherited from the same line: every change of the combination (account,
foreground, subscribers) calls `decider.reset()`, so a message that races with the window being
minimised or restored can be swallowed into the new baseline. On mobile this is the desired
behaviour (the OS pushed it); on Desktop it is a rare race, and it is preferable to the alternative
of announcing again everything the user already saw as a native notification while the window was
away.

### 4. The tap is the same deep link, and the counter never lies

A tap on the notification (or on the tray icon) raises the window and leaves the message's link in
`DesktopNotificationService.pendingDeepLink`; `AppNotificationLayer` collects it and calls
`handleDeepLink`, the one entry point the OS links already use. The link is **exactly**
`metochat://chat/<id>` — built by the same `toChatDeepLink()` the banner's tap uses, parsed by
`DeepLinkRoutes` into `[HomeRoute, ChatRoute(id)]`. Nothing new is introduced into the navigation
stack, and Back from the chat leaves the chat instead of closing the app.

The link is stored **at the moment of the tap**, not when the notification is shown, and it is cleared
as it is consumed. A pending link left behind by a notification the user ignored would otherwise throw
them into a chat the next time they focused the window on their own. The tray reports the tap, not
which notification it belonged to, so the newest notification owns the next tap and a tap spends it —
tapping the tray icon afterwards only brings the window forward.

One platform detail is out of the app's hands: macOS may present the notification and merely activate
the app on a click, without telling AWT which notification was clicked. The window then comes forward
on whatever screen it was on, and the message is where it always is — the top of the chat list, with
its unread count. Nothing is guessed on the user's behalf to paper over it.

### 5. What the system, not the app, now owns

Every AWT call is marshalled to the event dispatch thread: the tray is an AWT peer, and adding an
icon to it from an arbitrary thread can block on X11. The service asks `SystemTray.isSupported()`
first and treats a headless session, a tray that rejects the icon and a desktop without a notification
area as the same, logged, non-event.

The OS decides where the notification appears (a banner on Windows, a notification on macOS, the
shell's notification list on Linux), how long it stays, and whether the user allowed it at all. The
app cannot read that permission: AWT exposes no notification-permission API, and asking the operating
system on the user's behalf is out of scope. The app therefore does not claim anything about it, and
a desktop that blocks notifications shows nothing — the announcement is still in the chat list, with
its unread count, when the user comes back. A desktop without a notification area at all (a headless
session, a bare window manager) throws when the tray icon is added; that is logged once and skipped,
never surfaced as an error, because nothing the user did is wrong.

### 6. The tray is a place in the system, not just a mouth

An application that posts notifications needs a way back into itself, so the tray icon carries the two
entries a user expects there: **Open** (raise the window) and **Quit**. AWT reports a click on the
icon but not which notification it belonged to, so the icon's click still opens the newest
announcement and spends it (see §4); the menu is the deliberate way to ask for something else.

The words are UI strings and therefore live in `composeResources/values/strings.xml` (R-LANG-3). The
menu is drawn by the operating system, outside any composition, so the shell resolves the labels once
(`desktopTrayLabels()`, a suspending read of the resources) and hands them, together with the quit
action that only the window owner can perform, to the platform adapter. `desktopApp` stays a thin
shell: it calls `configureDesktopTray { exitApplication() }` and names no port of `core:domain`.

On macOS a click on the icon opens that menu instead of reaching the click listener, so the menu is
the path there — which is also that platform's convention for a tray icon. Elsewhere the click still
opens the newest announcement.

The icon still appears with the first notification rather than at launch (§5, P2-2): quitting is the
window's close button, and an icon that exists before anything can reach it would promise a
close-to-tray behaviour the shell does not have.

## Consequences

- A message reaches a Desktop user whose window is behind another window. That is the point.
- `core:data` (jvmMain) gains its first AWT dependency. It is already a JVM-only source set and Compose
  Desktop draws with AWT/Swing underneath, so nothing new is pulled into a distribution.
- Android and iOS are unaffected in behaviour: same gate, same push, a no-op port binding.
- The system tray becomes part of the app's presence: an icon the user can click to bring the window
  forward. Removing the feature later means removing the icon as well, and users would notice.
- The tray icon and the notification wording are the two places to look at if a distribution shows no
  notification: the icon must be addable (a notification area must exist) and the wording must not be
  blank (a notification with an empty body is legal but useless).
- ADR 0013 §5 is superseded in its premise, not in its mechanism: the banner is still the focused
  surface, the decider still decides, the data model is unchanged.
- **Message previews are honoured by the client now.** Moving the announcement onto the system's
  notification centre made an old client-side gap visible — `previewEnabled` was never consulted by
  `InAppNotificationDecider`, so text that used to stay in a window on screen would have reached the
  notification centre and the lock screen. The decider now drops the text when the switch is off, on
  every platform and for every surface: the banner and the OS notification describe the kind of
  message instead.

## Manual verification

A desktop build cannot be exercised from this repository's tooling, so the feature is verified by hand
on a machine that has a graphical session:

1. Sign in on Desktop, put another window in front, send a message from another account to a chat
   that is not open → the OS shows a notification with the sender and the message.
2. Click it → the window comes forward and the chat opens, with the chat list behind it; Back leaves
   the chat.
3. Keep the window focused and repeat → the in-app banner appears and **no** OS notification does.
4. Mute the conversation (or switch group messages off) and repeat → nothing appears, with the window
   focused or not. A mention in a muted group still arrives (ADR 0040).
5. Ignore a notification, then focus the window by clicking a chat yourself → no chat is opened for
   the ignored notification.
6. Right-click the tray icon → **Open** raises the window, **Quit** ends the process; both are worded
   by the app's resources, not by the platform.
7. Switch message previews off in the settings, put a window in front, send a text message → the
   notification has the sender and *the kind* of message, never the text; the banner behaves the same
   way when the window is focused.
