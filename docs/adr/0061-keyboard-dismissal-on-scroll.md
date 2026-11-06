<!--suppress SpellCheckingInspection -->
# ADR 0061: Scrolling the conversation puts the software keyboard away

- **Status:** Accepted for every screen that takes text — the chat, the list screens behind a
  search field, and (through one app-wide rule) every other screen and sheet; device validation on
  iOS pending
- **Date:** 2026-11-06
- **Scope:** Presentation — how the software keyboard is dismissed. Extends the iOS hide-keyboard
  affordance that R-FB-7 asks for; no data, network or navigation change.

## Context

The message field keeps focus while the user reads: the draft stays, the keyboard stays. On
Android that is not a problem, because back closes the keyboard, and on the desktop there is no
software keyboard to close. On iOS there is neither: Compose draws its own text field into a
single `UIView`, so UIKit's `UIScrollView.keyboardDismissMode` — the interactive dismissal every
native chat app gets for free — has nothing to attach to. The app therefore grew its own
hide-keyboard button above the composer on iOS (`composerFloatingAction` in
`feature/chat/impl`, R-FB-7), and it works — for the user who finds it.

Users do not look for it. The habit they bring from every other messenger is the drag: pull the
conversation down and the keyboard leaves. Dragging the message list while the keyboard is up is
also the first thing that happens when a reader turns from answering to reading — the keyboard is
covering half of what they want to see, and their thumb is already on the conversation. The chat
answered that gesture with nothing, so the keyboard had to be dismissed by tapping a button that
sits where the jump-to-latest button usually is, and the report is the expected one: the keyboard
is something the user fights on iOS.

## Decisions

### 1. A scroll is a decision, and the list acts on it

Once the finger has moved the message list by `MetoKeyboardDismissTravel` (12dp) — either
direction, since a reader who scrolls has stopped typing whatever way their thumb went — the
screen clears the field's focus and hides the keyboard. The gesture is read as a nested scroll
(`rememberMetoKeyboardDismissOnScroll`, `core:designsystem/keyboard`), which means the list has
already decided to scroll: a tap, a long press on a bubble, a swipe on a poll or a sticker sheet
never reaches it. The draft is untouched (ADR 0034), so nothing is lost by reading.

### 2. Only the user's drag counts

The connection is fed `NestedScrollSource.UserInput` only, and only the distance the list actually
moved. Two things must never take the keyboard away:

- **Scrolling the app performs** — following a new message, jumping to a search result, opening the
  chat at an unread message. They arrive as `NestedScrollSource.SideEffect`, and a keyboard that
  vanished mid-sentence because a message arrived would be a bug, not a feature.
- **A fling's momentum.** The drag that threw the list has already been counted; counting the
  momentum too would dismiss a keyboard the user re-opened while the list was still coasting.

The count starts over whenever the keyboard goes away, so a count left over from an earlier
keyboard can never dismiss the next one early.

### 3. iOS only, expressed as "the keyboard stays until the app takes it away"

Every screen enables the modifier with the same platform fact, `hasSystemKeyboardDismissal`
(`core:ui/keyboard`, `expect`/`actual`: Android and the desktop `true`, iOS `false`). Android's back
gesture and the desktop's physical keyboard are their own dismissal; taking focus away from a
desktop field would also stop Enter from sending, which is not a keyboard the user is fighting. The
platform fact lives in one shared place now — before this ADR the chat carried its own copy for its
hide-keyboard button, and a second screen needing it is the point at which R-COMP-2 promotes it —
while the decision itself is still the screen's: it passes its own knowledge of the keyboard
(`isKeyboardUp`), not a `platform.isIos` check, so the design-system piece stays platform-agnostic
and a future screen can pass a different answer.

### 4. The search surfaces answer the same gesture

A list under a text field has the same shape everywhere, so the modifier goes wherever that shape
appears, not only into the chat: the chat's own search results, the Chats tab and the Groups tab,
where the search bar floats over the list and the keyboard covers it while the user reads what they
found. Each screen reports `isKeyboardUp` from the focus of the field it owns
(`Modifier.onFocusChanged` on the bar that holds it) — the screen is the only place that knows.
Screens whose search field is an **item of the scrolling list itself** (New chat, Add friend) are
answered by the app-wide tap rule instead (§6): the field does scroll away with the content there,
so threading its focus out of a list item would buy a papercut, while a tap on the space around it
is the same answer for free.

### 5. The button stays

The scroll dismisses faster for the user who knows it; the button stays for the user who does not,
and for the screen reader, which cannot make a drag. The two are not in competition: with the
keyboard up, the button keeps the slot above the composer (`composerFloatingAction`), and it is
gone the moment a scroll — or the tap — puts the keyboard away. Whether the button is still needed
once the gesture is in release builds is a question for the next review, not for this ADR.

### 6. Where there is nothing to scroll, a tap that no element wanted

The chat's gesture does not reach the places the same report came from: a form, a sheet or a picker
has no list to drag. The sign-in, sign-up and password forms, the group and profile sheets, the
poll composer, a text overlay in the media editor, the pickers — on iOS the keyboard sat on all of
them until the field was focused away or the screen was left. The report is not about one screen,
and a fix that has to be wired into twenty of them is a fix the twenty-first will miss.

So it is one rule, on the app shell. `GraphContainer` (the navigation shell both graphs are drawn
inside) provides `LocalMetoKeyboardDismissal` — the platform-gated dismissal, `null` where the
platform has one of its own — and marks its root with `Modifier.metoKeyboardDismissOnTapOutside`,
in the auth graph and the main graph, which puts every destination and every scene the nav host
draws as a sheet under it, present and future. The same local crosses a window boundary, so
`MetoGlassModalBottomSheet` (a `ModalBottomSheet`, drawn outside the shell's tree) applies the same
modifier to its body: the poll composer, the profile and group sheets and the share chooser get the
answer too. `core:designsystem` cannot read the platform fact itself — `core:ui` depends on it, not
the other way round — which is why the shell provides the callback instead of the module asking.
The modifier answers only a **complete tap that nothing below
consumed**: it follows the gesture on the `Main` pass, which reaches the root *after* every element,
so a text field's own press (which consumes the down), a button, a bubble, the pager or a sheet's
drag handle all keep their tap. Both halves of the gesture are checked, because a clickable consumes the up and
a field consumes the down; a gesture that was taken or cancelled below is not a tap and dismisses
nothing.

The modifier never sits on a node that **draws**. In the main graph the shell's root is also the
capture that overlays blur — `Modifier.metoBackdropSource` wraps the whole graph so a menu or a
sheet can sample what lies under it ([ADR 0010](0010-liquid-glass.md)) — and a capture node is a
drawing node. The dismissal therefore goes on a box *under* the capture, so the chain the capture
records carries no pointer handler, and a capture is never asked to do two jobs. The auth graph's
root captures nothing of its own (`MetoStarBackdrop` is a sibling of the content), so there the
modifier stays on the root.

Dialogs need no part of it: `MetoAlertDialog` draws in its own window, and tapping its scrim closes
it, which takes the keyboard with it. The gate is `!hasSystemKeyboardDismissal`, the same one the
scroll rule uses (§3), so Android's back gesture and the desktop keep the behaviour they have;
where nothing is focused the dismissal is a no-op, which is why it can stay on every tap.

## Alternatives considered

- **The tap rule wired into each screen instead of the shell.** It is the same modifier in twenty
  places and a line in the checklist for every form, sheet and picker that comes next — and the one
  that forgets is the screen nobody tested. The shell already owns what every destination shares (a
  graph's backdrop, the shared-element scope), so it owns this too.
- **A UIKit tap recognizer on the hosting view.** Swift cannot see whether Compose consumed the tap,
  so it would take the keyboard away while the user taps their own field — the one gesture that must
  never dismiss it — and it cannot be checked here (no macOS/Xcode in this environment).
- **A UIKit pan recognizer on the hosting view** (dismiss the keyboard for the whole app from one
  place). The keyboard would have to be tracked through `keyboardWillShowNotification`, and a
  recognizer that recognizes simultaneously with Compose's own has to be told exactly when not to
  fire — over the drag handle of a sheet, over a horizontal pager, over the sticker editor's
  canvas. That is a global gesture with per-screen exceptions, written in the one place that cannot
  see the screens, and it cannot be checked here (no macOS/Xcode in this environment).
- **Following the finger** (UIKit's interactive `keyboardDismissMode` feel). Compose animates its
  insets as a value, not as a gesture; driving them from the drag would mean a keyboard offset this
  app does not own, twice on Android, and layout work on a much lower layer than one chat. The
  settle-after-the-drag feel is not worth that.
- **Hiding the keyboard on any scroll on every platform.** Android users have a dismissal they
  already know, and the desktop would lose Enter mid-sentence. If the reports ever come from
  Android too, the modifier is already there and the flag is one line.
- **Making the composer's send button do the hiding as well.** It sends; a button that sometimes
  sends and sometimes closes the keyboard is a button nobody trusts.

## Verification and release limits

- Unit tests (`KeyboardDismissTravelTest`) cover the travel threshold across a gesture's frames,
  the one-shot answer, direction, a scroll the list could not follow, a travel of nothing, and the
  reset after the keyboard goes away.
- `KeyboardOutsideTapTest` covers the app-wide decision: a tap nobody wanted, a field consuming the
  down, a clickable consuming the up, a gesture something below took, and the platform gate.
- On an iPhone, on every screen that takes text — the chat, its search results, the Chats and Groups
  tabs, the sign-in and sign-up forms, the group and profile sheets, the poll composer, the pickers
  — type into a field and tap the empty part of the screen: the keyboard leaves. Tap inside the
  field again: it stays and the caret lands where the finger did. Tap a row or a button: it acts,
  and the keyboard is not thrown away by the tap itself.
- On an iPhone: open a chat with a keyboard, drag the conversation both ways and watch the keyboard
  leave after ~12dp; scroll immediately after tapping send (the auto-scroll must keep the keyboard);
  type, scroll, tap the field again and confirm the draft and the cursor are where they were; with
  VoiceOver, confirm the hide-keyboard button is still reachable and announced. Repeat the scroll in
  the chat's search results, in the Chats tab with the search open, and in the Groups tab: the
  keyboard leaves and the list keeps scrolling under the finger, and typing again works on the first
  tap.
- On Android and the desktop: confirm nothing changed — scrolling with the keyboard (or a focused
  field) open leaves the focus, tapping the empty part of a screen does not clear a field, Enter
  still sends on the desktop, and back still closes the keyboard.
- Not verified in this environment: no JDK and no Xcode here, so the change was reviewed rather
  than compiled, and the gesture needs the device pass above before release.
