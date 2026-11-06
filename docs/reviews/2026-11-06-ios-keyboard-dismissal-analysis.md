<!--suppress SpellCheckingInspection -->
# Analysis — Dismissing the software keyboard on iOS (industry practice + MetoChat audit)

- **Analyzed:** branch `arena/9628c2f5-metochat`, HEAD `2c59e73`
- **Date:** 2026-11-06
- **Scope:** every text-entry surface in the app (43 call sites in 32 files) and the platform
  capability that already exists for the chat composer.
- **Status of the two halves:** sections 1–5 are the research + audit. Section 7 is the piece that
  shipped with it: the shared **drag-to-dismiss** path (`Modifier.dismissKeyboardOnDrag()`),
  wired into the scrolling surfaces. The rest of section 5 (the shared hide-keyboard control for
  non-scrolling forms) is still a decision, not code.
- **Honest limit:** this environment has no JDK, no Xcode, no simulator and no device, so nothing
  below was run. Every finding is marked **K** (visible in the source) or **R** (a risk that only a
  device run can confirm). No claim is made that a production build shows the same behaviour.

---

## 1. What the user reports, in engineering terms

"Users have trouble opening and closing the keyboard on iOS" is not one bug. It is at least six
distinct conditions, and they need different fixes:

| # | Condition | Why it happens on iOS |
| :-- | :--- | :--- |
| C1 | **No way out.** The keyboard is up and nothing on screen dismisses it. | iOS offers **no system dismissal**: no back button (Android's back closes the IME first), no keyboard-down key. Only the app can put it away. |
| C2 | **The field keeps focus.** The keyboard is hidden but the caret and the focused border stay, so the next tap anywhere re-opens it in the same place. | Hiding the IME is not the same thing as resigning first responder. `keyboard?.hide()` without `clearFocus()` is a half-dismissal. |
| C3 | **Reopen / flicker.** Keyboard collapses and comes straight back (after send, after navigation, after a dialog closes). | A stale `FocusRequester`, a re-focus in a send path, or focus surviving a screen transition. Known on both Compose iOS and every other framework. |
| C4 | **A sheet eats the gesture you would use.** Inside a bottom sheet the drag closes the sheet before it ever dismisses the keyboard. | The sheet's drag-to-dismiss is the outermost gesture; the keyboard is not part of it. |
| C5 | **A field with no return key.** Number pads have no Return/Done key at all, so Return-to-dismiss does not exist on those fields. | `UIKeyboardType` number pads; the HIG expects an accessory view for them. |
| C6 | **Keyboard covers the button you need.** After typing, the primary action or the field itself sits under the keyboard. | Layout/inset handling, not dismissal. Different fix (layout guide / `imePadding`). |

A hide-keyboard button addresses **C1** and, when it also clears focus, **C2**. It does nothing for
C3–C6, which is why the industry does not ship it as the only mechanism.

---

## 2. How professional apps actually solve this

The pattern is always the same shape: **one primary, platform-native gesture first, an explicit
control as the guaranteed fallback, and focus (not just the IME) as the state everyone agrees on.**

### 2.1 The platform-native primary path: dismissal by scrolling / dragging

This is what Messages, Mail, WhatsApp and Telegram do in a conversation: the keyboard follows the
finger down when the content is dragged, and dragging back up cancels the dismissal.

- UIKit: `UIScrollView.keyboardDismissMode = .interactive` (follows the drag) or `.onDrag`
  (dismisses as soon as a drag begins). Added in iOS 7
  ([Apple docs](https://developer.apple.com/documentation/uikit/uiscrollview/keyboarddismissmode-swift.property),
  [community write-up](https://stackoverflow.com/questions/5143873/dismissing-the-keyboard-in-a-uiscrollview)).
- SwiftUI: `.scrollDismissesKeyboard(.interactively | .immediately | .never)` on the scroll
  container ([Apple docs](https://developer.apple.com/documentation/swiftui/view/scrolldismisseskeyboard(_:))).
  Apple's own doc states the default: a `TextEditor` is interactive, other scrollable content
  always dismisses on scroll when linked against iOS 16+.
- Tapping the content (not dragging) also resigns, via `endEditing(true)` with
  `cancelsTouchesInView = false` so the tap still reaches the row that was tapped. iMessage does
  this; it is the single-line version of the same rule.

**Why this is the primary path and not a button:** it needs no pixels, it is what the user already
does with their thumb when they want to see more conversation, and it keeps working when the
keyboard is a custom or hardware one.

### 2.2 The explicit control, as the guaranteed fallback

Wherever content has to be read while the keyboard is (or was) up, professional apps add a
dedicated, focused-state control — usually the `keyboard.chevron.compact.down` symbol, 44–48 pt,
next to send or floating above the composer, shown **only while the field is focused**, and
disappearing with the keyboard so it never becomes dead chrome. This is exactly the shape MetoChat
already has in `ChatScreen`, and it is what the requested change generalises.

Two properties matter more than the icon:

1. **It clears focus, not only the IME.** `focusManager.clearFocus()` + `keyboard?.hide()`. Half a
   dismissal is what makes a keyboard feel "sticky".
2. **It is driven by focus/IME state**, not by a platform constant, so it is absent on desktop and
   on iPad with a hardware keyboard attached (otherwise you show a button that does nothing).

An example of a team converged on the same pair (chevron button + `.scrollDismissesKeyboard(.interactively)`)
is [k-sym/nexus#514](https://github.com/k-sym/nexus/pull/514) — the summary reads almost word for
word like our report: "the iOS keyboard has no hide key, so once you had typed a reply there was no
way to get the keyboard out of the way to read the transcript".

### 2.3 Tapping outside the field

`endEditing(true)` on the container, or a background tap gesture with
`cancelsTouchesInView = false`, so a tap on a row does both things (dismiss + act). In Compose the
equivalent is an invisible click on the screen's background that calls `clearFocus()`; it must not
swallow taps, and it must be **below** in the tree from anything interactive.

Caveat that bites everyone: a background dismiss handler plus a real tap target in the same place
gives you "keyboard hides, then the dialog/sheet closes because the tap was also seen there". It
has to be layered, not overlaid.

### 2.4 The keyboard's own action key

`ImeAction.Done` / `.Search` / `.Go` / `.Send` with a handler that both does the action and ends
editing. MetoChat does this in most places already (`onKeyboardAction = ...`).

Two rules the industry learned the hard way:

- **Send must not dismiss the keyboard in a conversation.** A burst of short messages should not
  require re-tapping the field; when a send path *does* drop focus, the collapse/reopen flicker is
  what users report ([example bug report](https://github.com/iebb/mithka/pull/212)).
- **Numbers pads have no action key at all.** The HIG's answer is a custom control above the
  keyboard (`inputAccessoryView` / a `Done` toolbar), which is also the only way to leave a number
  pad without tapping elsewhere
  ([HIG: Virtual keyboards](https://developer.apple.com/design/human-interface-guidelines/virtual-keyboards)).

### 2.5 Layout, so "close it" is not a workaround for "it covers things"

Apple's guidance is the *keyboard layout guide*: the content, fields and the primary button stay
visible while the keyboard is up, so users do not have to dismiss it to reach them
([HIG: Virtual keyboards — iOS, iPadOS](https://developer.apple.com/design/human-interface-guidelines/virtual-keyboards)).
In Compose this is `imePadding()` / `WindowInsets.ime` on the scrolling container, plus the field
scrolling into view. If a button is only reachable after closing the keyboard, the layout is the
bug — the hide button just hides it.

### 2.6 What about "just add the button everywhere"?

Three counter-signals from the field:

- **Apple never made it a system affordance.** The HIG has no "hide keyboard" control; it has
  scroll dismissal, tap-to-end-editing, action keys and accessory views. A custom button is an
  app-level decision, not a platform convention — fine to ship, but it should not be the *only*
  mechanism on a screen.
- **Redundant controls read as noise.** A chevron-down next to a field that already dismisses on
  scroll, on outside tap and on Return adds a third path to the same place. Inside a small dialog it
  competes with the confirm/cancel buttons for the same corner.
- **It multiplies.** 43 fields × 4 containers (screen, dialog, glass sheet, nav-hosted sheet) × 3
  platforms is 500+ decisions if each call site hand-rolls it. Every real app that has this pattern
  implements it **once**, in the shared component/platform layer, and lets screens opt in.

So: the instinct is right, the *scope* should be "one shared mechanism, shown where it is the only
way out", not "a button on every text field".

### 2.7 Compose Multiplatform specifics we have to design around

- `LocalSoftwareKeyboardController.hide()` is the only cross-platform lever. It has historically
  been weak on iOS (JetBrains' own answer in 2022 was that keyboard control was not implemented
  there; see the [kotlinlang thread](https://slack-chats.kotlinlang.org/t/5175376/did-anyone-managed-to-control-keyboard-on-ios-i-guess-that-i)),
  and it is **asynchronous**: pairing it with `clearFocus()` and letting the focus change be the
  actual dismissal is the resilient order, not `hide()` alone.
- `Modifier.imeNestedScroll()` — the Compose analogue of `scrollDismissesKeyboard(.interactively)`
  — is still **Android-only**: the commonized feature request
  ([CMP #3694](https://github.com/JetBrains/compose-multiplatform/issues/3694)) was closed for
  YouTrack follow-up with the note that iOS had no API for moving the keyboard, and today
  `WindowInsetsConnection` exists only in `androidMain` of compose-foundation. **There is no
  free scroll-to-dismiss on iOS in Compose Multiplatform.** That is precisely why the explicit
  button is a legitimate architecture on this stack rather than a workaround.
- Because of that gap, a manual "drag down to dismiss" on iOS means a hand-written nested-scroll
  listener that calls `clearFocus()` on user drag — acceptable, but it is gesture code the project
  rules would require to live in one shared modifier, not in each screen.

---

## 3. What MetoChat already has (and why it does not scale as-is)

| Piece | Where | State |
| :--- | :--- | :--- |
| `showsHideKeyboardButton` (expect/actual: iOS `true`, Android/desktop `false`) | `feature/chat/impl/.../platform/Platform.kt` | **Feature-private.** Only chat can read it; the documented meaning is exactly right ("iOS offers no system way to put the software keyboard away"). |
| `ComposerFloatingAction` policy + unit test | `feature/chat/impl/.../composer/ComposerFloatingAction.kt` | Good precedent: *one slot, two possible actions, never both*. |
| `HideKeyboardButton` (round glass `MetoGlassFab`, `MetoIcons.KeyboardHide`) | `ChatScreen.kt:1212` | Correct behaviour: `focusManager.clearFocus()` **and** `keyboard?.hide()`. Private composable. |
| `MetoIcons.KeyboardHide`, `chat_action_hide_keyboard` | designsystem + chat resources | Reusable art and copy already exist (the string lives in the chat module though). |
| Chat composer focus tracking (`isComposerFocused` via `onFocusChanged`) | `ChatScreen.kt:408, 633, 799` | The focus-driven visibility the industry pattern needs, done per screen. |

Per R-COMP-2/R-COMP-55 ("promote at the second use, and only then"), adding the same control to a
second feature **must** move it into `core:designsystem` (plus a platform capability that is not
chat-private). Copying `showsHideKeyboardButton` into `feature:profile:impl` would be the defect
this project explicitly forbids.

---

## 4. Audit of the 43 text-entry call sites

### 4.1 Containers

| Container | Screens with fields | Dismissal path today |
| :--- | :--- | :--- |
| Full screen (auth graph, chat, search, forward, starred, location) | Sign in, Sign up, Reset, Forgot, Verify, Chat search, Starred, Forward, Location picker, Chat composer, Media viewer reply, Media editor caption/text | Action key mostly; two rely on `keyboard?.hide()` from a button/close; **no outside tap, no scroll dismissal anywhere** |
| Glass modal sheet (profile / groups / contacts) | Key backup, Key restore, Bio, Delete account, Details, Group name, Group items, New group, Add friend, New chat, Share chooser | Action key, or the sheet's own dismiss; **the sheet's drag closes the sheet, not the keyboard (C4)** |
| MetoAlertDialog | Sticker pack name (`StickerPackDialogs`), poll option/`CreatePollParts`, safety number, contact info | `Done` handler; the dialog's outside-tap dismisses the dialog itself, and `DialogProperties(dismissOnClickOutside = false)` in `MetoAlertDialog` means even that is off — only the buttons leave |
| Nav-hosted sheet (`MetoBottomSheetSceneStrategy`, sign-in graph lives in `MetoGlassSheet`) | Whole auth flow | `focusManager.clearFocus()` on submit only; no explicit hide in some paths |

### 4.2 Findings

**F-K1 — Only one screen can dismiss the keyboard deliberately (K, high).**
`showsHideKeyboardButton` + `HideKeyboardButton` exist exclusively in `feature:chat:impl`; every
other field relies on its `ImeAction` handler. Any screen the user reaches by *tapping through*
(chat search → tap a result, starred search, forward, add friend, new chat, group search, location
search) can leave the keyboard up with no control that puts it down: the `Search` action hides it
only if the user presses the key, and there is no tap-outside or scroll dismissal. This is C1, and
it is the reported symptom.

**F-K2 — Number pads can strand the user (K, high on iOS).**
`OtpCodeField` (`KeyboardType.Number`) and the delete-account OTP
(`KeyboardType.NumberPassword`) use number pads; on iOS those keyboards have **no return key**, so
`imeAction = ImeAction.Done` renders nothing to press. If the screen has no other dismissal path
(verify email: a full-screen auth destination in a glass sheet), the only escape is tapping a
non-field area — which CMP does not blur on by default. This is C5 and the worst concrete case in
the tree.

**F-K3 — Focus is cleared in some paths and not others (K, medium).**
`keyboard?.hide()` appears without `clearFocus()` in ~20 places (search bars, sheets, poll, sticker
save, group sheets); `clearFocus()` appears without `hide()` in the auth submit paths
(`SignInScreen:84`, `SignUpScreen:79`, `ResetPasswordScreen:79`, `ForgotPasswordScreen:56`,
`VerifyEmailScreen:55`). Both halves exist together only in the chat hide button, the media-editor
LaunchedEffect and `KeyBackupSheet`. Half-dismissals are exactly what produces C2 ("it comes back by
itself").

**F-K4 — Sheet and dialog dismissal do not imply keyboard dismissal (R, medium).**
`MetoGlassModalBottomSheet` and `MetoAlertDialog` clear neither focus nor the IME when they close;
where the dismissing action does not run a `keyboard?.hide()` first (a drag-to-dismiss, a tap on the
scrim in dialogs that allow it, a back gesture), C4 applies. Only the `onDismissRequest` lambdas that
happen to call `hide()` internally are safe today.

**F-K5 — The visibility policy is a platform constant, not a state (K, medium).**
`showsHideKeyboardButton = true` on iOS regardless of whether a keyboard is actually on screen, and
`false` on Android/desktop regardless of the field. On iPad with a hardware keyboard, or when the
keyboard is a floating/split keyboard, "iOS ⇒ show the button" is wrong. The lesson from the
industry pattern (§2.2) is to drive the control from focus + IME visibility, keeping the platform
expect/actual only as a secondary "is a software keyboard even a concept here" gate.

**F-K6 — No shared, focus-aware "keyboard dismissal" primitive anywhere (K, high).**
There is no `LocalKeyboardDismissal`, no `Modifier.dismissKeyboardOnScroll()`, no shared
`rememberKeyboardDismisser()`. Each call site re-derives `LocalSoftwareKeyboardController` +
`LocalFocusManager` and calls them in its own order. That is why behaviour differs field to field,
and it is the structural reason a per-field button would rot: the *policy* is duplicated 43 times
even if the *button* is shared.

**F-K7 — Chat composer is the one place that got it right, and it should be the template (K).**
Focus is tracked with `onFocusChanged`, the action slot is decided by a pure function
(`composerFloatingAction`) with a unit test, and hiding clears focus *and* the IME. Nothing in that
design needs to change; it needs to be lifted out of the chat module.

**F-K8 — Desktop has no dismissal story at all (R, low).**
No Escape-to-clear-focus, no click-outside handling. `sendsOnEnterKey = true` on desktop means Enter
sends, so the field keeps focus — correct for chat, but in dialog/sheet forms on desktop the pointer
is the only way out. Worth a decision, not a blocker for the iOS report.

---

## 5. Recommendation (for the decision after this analysis)

**Adopt the industry shape, not a button on every field:**

1. **One shared primitive in `core:designsystem`** — promote `showsHideKeyboardButton` (replacing
   the chat-private copy, R-COMP-1/R-COMP-2) and add a `rememberKeyboardDismissal()` that exposes
   `isKeyboardUp` (focus + IME driven) and `dismiss()` (`clearFocus()` then `hide()`). Every call
   site uses this one order; the policy stops being duplicated.
2. **One shared control** — a `MetoHideKeyboardButton` (round glass, `MetoIcons.KeyboardHide`, 48dp,
   `hide_keyboard` string promoted to the design-system resources) whose visibility is
   `isKeyboardUp && platform.hasSoftwareKeyboard`. The chat composer keeps its slot-swap policy and
   gains nothing but the shared implementation.
3. **Placement per container, three placements, one rule** — "wherever the keyboard can cover or
   hide what the user needs next":
   - *Screen with scrolling content*: keep the chat's floating slot above the composer/content
     (chat, search, forward, starred, location, media viewer, media editor caption).
   - *Field inside a form/sheet/dialog*: a trailing-in-field control **only where the field is
     multi-line or a number pad** (no return key, no scroll dismissal); otherwise a footer action
     next to the primary button. Not both.
   - *Everywhere*: keep the `ImeAction` handler (it is the primary path) and fix its half-dismissals
     to go through the shared `dismiss()`.
4. **Add the two missing native-feeling paths, once, centrally:**
   - tap-outside-to-dismiss on the screen/sheet background (layered so it does not swallow taps);
   - a `Modifier.dismissKeyboardOnDrag()` nested-scroll listener on iOS — the shared replacement for
     the missing `imeNestedScroll()` on that platform (F: CMP #3694). One implementation, opt-in per
     scroll container, never hand-written per screen.
5. **Sheet/dialog close ⇒ dismiss** built into `MetoGlassModalBottomSheet` and `MetoAlertDialog`
   (clear focus + hide on dismissal, before the exit animation), so C4 disappears at the source.
6. **Number pads** get the accessory-style treatment by default (the shared button is the
   accessory): OTP fields are exactly the case Apple's HIG expects a Done accessory for.

**What this costs:** one designsystem component, one platform capability promotion, one shared
modifier, two container changes, and a mechanical pass over 43 call sites that mostly replaces
`keyboard?.hide()` with `dismiss()`. **What it avoids:** 43 bespoke buttons, 43 chances to forget
`clearFocus()`, and a design-system fork.

**Rules that must be updated with the change (not after):** PROJECT_RULES R-FB-7 (it currently
promises the button only for the chat), §11.2's hide-keyboard paragraph, COMPONENT_RULES R-COMP-55's
component list, and an ADR (this is an app-wide interaction contract, the kind ADR 0053's review
recorded for chips).

---

## 6. Open questions before implementing

1. **Scope of the button.** Every field (as requested), or only fields where no other dismissal
   exists (number pads, multi-line, full-screen search) while everything else gets the shared
   tap-outside/scroll/backstop behaviour? The second is what the industry ships; the first is more
   predictable to a user who was told "there is always a button".
2. **Android parity.** Android's back button already closes the IME, and its tap-outside/scroll
   conventions differ. Should the shared control stay iOS-only (today's `showsHideKeyboardButton`
   semantics) or appear on Android where a field is inside a modal that swallows the back gesture?
3. **Placement inside dialogs.** `MetoAlertDialog` already stacks confirm/alternative/dismiss at the
   bottom; a fourth control there is a real design cost. Trailing-in-field is my recommendation, but
   it is a visual decision that needs the owner's sign-off.
4. ~~**Desired drag-to-dismiss investment.**~~ **Answered:** ship it — see section 7.

---

## 7. Implemented in this change: drag-to-dismiss, then the field's own way out

The owner's call: Android already has the back button and needs nothing; on iOS, if the swipe can be
had for a modifier, take it. It can — but not from Compose Multiplatform's own API, so the modifier
is ours, written once.

### 7.1 Why it is our code and not `imeNestedScroll()`

`Modifier.imeNestedScroll()` (the closest analogue of SwiftUI's `scrollDismissesKeyboard`) is still
**`androidMain`-only** in compose-foundation: `WindowInsetsConnection.android.kt` is the only
implementation, and CMP-3694 (commonize it) is open precisely because iOS had no keyboard-position
API to drive. There is therefore no one-line cross-platform switch to turn on. What the platform
*does* give us is the nested-scroll chain, which is enough for the `.onDrag` half of the iOS
behaviour (dismiss when the drag starts), not for `.interactive` (the keyboard following the finger
frame by frame, which needs an iOS keyboard-position API Compose does not expose).

### 7.2 What was added

| Piece | Where |
| :--- | :--- |
| `dismissesKeyboardOnDrag` (expect/actual: iOS `true`, Android/desktop `false`) — the gestures' gate | `core/designsystem/.../keyboard/KeyboardDismissal.kt` + 3 actuals |
| `softwareKeyboardCanDismiss` (iOS `true`, Android/desktop `false`) — the control's gate, kept separate from the gesture's so Android can keep its editing toolbar as the only in-keyboard answer (F-K5) | same file + 3 actuals |
| `Modifier.dismissKeyboardOnDrag(enabled: Boolean = true)` — a nested-scroll listener that clears focus and hides the IME on a downward user drag, consuming nothing | same file |
| `shouldDismissKeyboardOnDrag(deltaY, isUserInput, thresholdPx)` — the pure policy, with a unit test (downward + user input + past 12dp; never a fling or a programmatic scroll) | same file + `core/ui/src/commonTest/.../KeyboardDismissalTest.kt` |
| `isKeyboardOpen()` / `noteKeyboardShown()` (expect/actual: iOS a focus-driven flag, Android the IME inset, desktop `false`) — what a hide-keyboard control and the taps below are shown by | same file + 3 actuals |
| `rememberKeyboardDismisser()` and the one `dismissKeyboard()` — focus cleared, then the IME hidden, for the button, the drag, the taps and the containers; `DismissKeyboardOnDispose()` is the container's form of it | same file + 3 actuals |
| `rememberTapToDismissKeyboard(onTap)` — a tap dismisses while the keyboard is up, otherwise the content's own tap runs (§7.3) | same file |
| `Modifier.tapToDismissKeyboardOn()` — the same for content with no tap of its own (§7.4) | same file |
| `LocalKeyboardTapToDismiss` — a screen says it dismisses by tap, so its fields do not also carry a control (§7.4) | same file |
| `softwareKeyboardCanDismiss` (iOS only) — the control's gate, separate from the gestures' (`dismissesKeyboardOnDrag`), so Android keeps its back button and its editing toolbar (F-K5) | same file + 3 actuals |
| `escapesFieldOnEscapeKey` (desktop only) — Escape leaves a focused field (F-K8) | same file + 3 actuals |
| **The decision itself** | [ADR 0061](../adr/0061-ios-keyboard-dismissal.md) |
| `MetoHideKeyboardButton` — the chat's button, promoted to `core:designsystem` with its string (`showsHideKeyboardButton` retired in favour of `dismissesKeyboardOnDrag`) | `core/designsystem/.../component/MetoHideKeyboardButton.kt` |
| Focus reporting and the field's own exit control in `MetoMessageField` and `MetoTextField` (§7.4) | `core/designsystem` |
| **Moved:** the whole `keyboard` package, from `core:ui` to `core:designsystem` — `core:ui` depends on the design system, so a design-system control could not have reached it (§7.4) | `core/designsystem/.../keyboard/` |
| Applied to the scrolling surface of 10 screens | `MessageList` (chat), `ChatSearchResults`, `ForwardScreen`, `ConversationsScreen`, `GroupsDialogComponents` (create group), `CreateChatContent`, `AddFriendScreen`, `BlockedUsersSheetParts` |

Design points worth keeping:

- **Nothing is consumed**, so the list scrolls exactly as before while the keyboard leaves: no
  stolen gesture, no dead zone at the top of a list.
- **Focus clears with the keyboard.** `hide()` alone leaves the caret and the focused border, and
  the IME returns on the next tap — the "sticky keyboard" report.
- **Only user drags count** (`NestedScrollSource.UserInput`), so a new message pulling the chat to
  its end, or a jump to a search result, never closes the keyboard.
- **The direction is layout-independent.** Compose reports a downward drag as positive `y` in the
  gesture's coordinate space, so the chat's `reverseLayout = true` list and a plain search list
  behave the same — the day this is verified on a device, that is the first thing to check, because
  a reversed reading would dismiss on an upward flick instead.
- **A chat keeps its own control.** The composer's hide-keyboard button stays where it was: a chat
  with fewer messages than a screen has nothing to drag, and that is the case the button exists for.

### 7.3 What a drag cannot reach: the screens with nothing to scroll

The media viewer's reply field and the media editor's caption sit over a photo, and the photo is not
scrollable — the pager moves sideways, not down. A drag there has nothing to hand the nested-scroll
chain, so the keyboard would have stayed up with no way out, which is exactly the case the owner's
original button idea was for. It is answered with the gesture the content already has:

- `rememberTapToDismissKeyboard(onTap)` (`core/ui`) wraps the tap the content already handles. A tap
  while the keyboard is up dismisses it; a tap while it is down does what it always did. On the
  viewer that is the photo's tap (which otherwise shows and hides the chrome), in the editor the
  page's tap (which did nothing before). No new surface, no button over the picture.
- The dismissal is the one pair: focus cleared, then the IME hidden — so the caret does not stay lit
  on the field the user just left.
- It is gated on `dismissesKeyboardOnDrag`, i.e. iOS. Android's back button and desktop's pointer
  already do this and a photo that stops toggling the chrome would be a change, not a fix.
- iOS cannot be asked whether the keyboard is up, so `MetoMessageField` now reports its own focus
  (`noteKeyboardShown()`), and `OtpCodeField` does the same for the number pad, which has no return
  key to press. Without that report the flag would never turn on and the tap would never dismiss.

A tap *outside* the field is therefore covered on the screens where the field floats over content.

### 7.4 Sheets, dialogs, and the fields that had no way out at all

Three more gaps closed, each at its source rather than per screen:

- **The containers dismiss the keyboard (F-K4).** `MetoAlertDialog` and `MetoGlassModalBottomSheet`
  call `DismissKeyboardOnDispose()`: whatever closes them — the drag, the scrim, a back gesture, a
  button — the keyboard goes with the card. Sheets and dialogs never put focus on a field
  themselves, so this is the whole fix for every sheet that holds one.
- **A field carries the way out where nothing else can give it.** `MetoMessageField` and
  `MetoTextField` show `MetoHideKeyboardButton` in their end cap while they hold focus — the place
  a caller's own `trailingIcon` (clear button, availability badge) keeps when the keyboard is down.
  That is what makes a number pad (no return key, F-K2) and a form field (no scrolling of its own)
  escapable without a control per screen, and it is the answer to "a button on every field": it is
  *one* control, one per focused field, in the place the field's actions already are.
- **A tap where the content has no tap of its own.** `Modifier.tapToDismissKeyboardOn()` on the
  auth sheet's body and the profile sheets' bodies (details, bio, delete account) dismisses with a
  tap under the fields, regardless of scroll position. A field that floats over content which
  already has a tap keeps using that tap instead: `LocalKeyboardTapToDismiss` says so, and the
  field then shows no control of its own (the media viewer and the media editor set it), so a
  screen never offers two ways out at once.

**A structural consequence:** a design-system component cannot depend on `core:ui` (the arrow goes
the other way), so the `keyboard` package moved from `core:ui` to `core:designsystem`. It is still
one package, one dismissal, one policy; the features' imports changed and nothing else did.

### 7.5 What this does not fix (unchanged findings)

The drag only helps screens that have something scrollable. F-K2 (number-pad OTP fields in the auth
sheet and the delete-account sheet), F-K3 (half-dismissals scattered across ~20 call sites), F-K4
(sheet/dialog dismissal not dismissing the keyboard) and F-K6 (no shared `dismiss()` at all) stand
as they were, and the visual question of a hide-keyboard control inside a field (section 6.3) is now
answered for the screens that need one: the button is the field's trailing control, and the screens
that dismiss by tap do not show it. What is left is smaller: The 26 `keyboard?.hide()` calls that never
cleared focus now go through `rememberKeyboardDismisser()` (F-K3), Escape leaves a focused field on
desktop (F-K8), and the shapes are written down in [ADR 0061](../adr/0061-ios-keyboard-dismissal.md).
What is left is per-screen work, not per-field policy: the sheets that host a field without one of
the shared bodies above, and the open visual question of section 6.3 for any field a future screen
adds.
