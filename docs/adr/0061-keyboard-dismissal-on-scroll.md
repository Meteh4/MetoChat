<!--suppress SpellCheckingInspection -->
# ADR 0061: Scrolling the conversation puts the software keyboard away

- **Status:** Accepted for the chat and the list screens with a search field; device validation
  on iOS pending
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
left for the next pass: the field scrolls away with the content there, and threading the focus out
of a list item buys a papercut, not a fix.

### 5. The button stays

The scroll dismisses faster for the user who knows it; the button stays for the user who does not,
and for the screen reader, which cannot make a drag. The two are not in competition: with the
keyboard up, the button keeps the slot above the composer (`composerFloatingAction`), and it is
gone the moment a scroll — or the tap — puts the keyboard away. Whether the button is still needed
once the gesture is in release builds is a question for the next review, not for this ADR.

## Alternatives considered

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
- On an iPhone: open a chat with a keyboard, drag the conversation both ways and watch the keyboard
  leave after ~12dp; scroll immediately after tapping send (the auto-scroll must keep the keyboard);
  type, scroll, tap the field again and confirm the draft and the cursor are where they were; with
  VoiceOver, confirm the hide-keyboard button is still reachable and announced. Repeat the scroll in
  the chat's search results, in the Chats tab with the search open, and in the Groups tab: the
  keyboard leaves and the list keeps scrolling under the finger, and typing again works on the first
  tap.
- On Android and the desktop: confirm nothing changed — scrolling with the keyboard (or a focused
  field) open leaves the focus, Enter still sends on the desktop, and back still closes the
  keyboard.
- Not verified in this environment: no JDK and no Xcode here, so the change was reviewed rather
  than compiled, and the gesture needs the device pass above before release.
