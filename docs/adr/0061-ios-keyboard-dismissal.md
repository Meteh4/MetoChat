# ADR 0061: One keyboard dismissal, offered the way each screen can carry it

- **Status:** Accepted for the interaction contract; device validation on iOS and Android pending
- **Date:** 2026-11-06
- **Scope:** How any text field in the app puts the software keyboard away. Supersedes the
  chat-only hide-keyboard button of ADR 0010's composer description; it changes no visual token.

## Context

iOS has no dismissal key and no back button, and Compose Multiplatform exposes no API that closes
the keyboard on that platform: `Modifier.imeNestedScroll()` is `androidMain`-only (commonizing it is
still open, CMP-3694, because iOS never exposed a keyboard-position API), and there is no way to
*read* whether the keyboard is up. On Android the back button closes the IME, and the platform draws
its own editing toolbar above the keyboard; on desktop there is no software keyboard at all.

The app had one deliberate dismissal — the chat composer's own round button, gated behind a
feature-private `showsHideKeyboardButton` — and 43 other field call sites that each re-derived
`LocalSoftwareKeyboardController` and called `hide()` in their own way, about 20 of them without
clearing focus. The consequences were reported as "the keyboard comes back by itself" (a hidden IME
over a focused field returns on the next tap, with the caret still blinking) and as fields that
could not be left at all: a number pad has no return key, and the media viewer's reply field and the
media editor's caption float over a photo with nothing behind them to scroll.

## Decision

1. **One dismissal, in `core:designsystem`'s `keyboard` package.** `dismissKeyboard()` clears focus
   first and hides the IME second; every path uses that pair, in that order. The package also owns
   the platform facts a control needs: `dismissesKeyboardOnDrag` (does this platform dismiss by
   dragging content), `softwareKeyboardCanDismiss` (does a focused field need a control of its own),
   `isKeyboardOpen()` / `noteKeyboardShown()` (the keyboard's state; iOS follows focus because it
   cannot be asked) and the tap helpers below. The package lives in the design system because the
   design system's own fields and containers need it, and `core:ui` already depends on the design
   system — the arrow cannot point back.

2. **The keyboard can be left by the gesture the screen already has.** In order of preference, the
   one that costs the user nothing new:
   - *Content that scrolls*: a downward drag dismisses (`Modifier.dismissKeyboardOnDrag()`, the
     `.onDrag` half of `UIScrollView.keyboardDismissMode`; nothing is consumed, so the list keeps
     scrolling while the keyboard leaves, and only user drags count so a new message never closes
     it).
   - *Content that does not scroll but has a tap*: the tap dismisses while the keyboard is up and
     does what it always did while it is down (`rememberTapToDismissKeyboard(onTap)` — the media
     viewer's photo, the media editor's preview).
   - *Content with no tap of its own*: a tap under the fields dismisses, wherever the container is
     scrolled to (`Modifier.tapToDismissKeyboardOn()` — the auth sheet's and the profile sheets'
     bodies).

3. **A field carries the control only where nothing else can reach.** `MetoMessageField` and
   `MetoTextField` show `MetoHideKeyboardButton` in their end cap while focused — the place a
   caller's own trailing control keeps when the keyboard is down — and the chat keeps its round
   button in the slot above the composer. This is deliberately *one* control, in the place the
   field's actions already live, not one button per screen: the screens that dismiss by tap say so
   with `LocalKeyboardTapToDismiss`, so a screen never offers two ways out at once.

4. **The platform decides, once.** Both gates are platform facts, never per-screen copies: the
   gestures are iOS-only (`dismissesKeyboardOnDrag`), and so is the control
   (`softwareKeyboardCanDismiss`) — Android keeps the back button and its own toolbar as the only
   answers inside the keyboard, and desktop has nothing to close. They are stated separately even
   though they agree today, so a platform can change one without silently changing the other.

5. **Containers do not leave the keyboard behind.** `MetoAlertDialog` and `MetoGlassModalBottomSheet`
   run `DismissKeyboardOnDispose()`: however they close — drag, scrim, back gesture, a button — the
   keyboard goes with them. A sheet never puts focus on a field itself, so this covers every sheet
   that holds one.

## Consequences

- 43 call sites stop owning a dismissal policy; the ones that hid the keyboard now also release
  focus, which removes the reported "it comes back by itself".
- The keyboard's state is a platform fact, not a guess. On iOS it is focus-driven, so a keyboard the
  user closed another way (a hardware keyboard, a floating keyboard) can leave a control visible for
  one tap that finds nothing to close; that is stated in the code rather than hidden.
- `isKeyboardOpen()` is composable: on Android it reads the composition-local IME inset. Gesture
  callbacks use the latest value captured from composition, rather than invoking a composable
  outside composition. On iOS the focus-driven flag is observable Compose state.
- The in-field control shifts the place of a caller's trailing icon while the keyboard is up. It is
  the same touch target in the same place, and the caller's own control returns with the keyboard;
  a screen that would rather not have the swap dismisses by tap instead.
- Retired: `showsHideKeyboardButton` (a feature-private platform flag) and the chat's private button
  composable. New platform work on this belongs in the one package.

## Verification and release limits

- Static checks (`tools/design-system-reuse-check.py`, `scripts/verify-compose-resources.py`) pass;
  they do not establish behaviour.
- On device, iOS: a drag over a long list dismisses and an upward flick does not; a programmatic
  scroll to a new message does not; a short list shows the chat's button; the media viewer and the
  media editor dismiss from a tap on the photo and only then; a number pad field and a form field
  show the in-field control and it clears the caret; a sheet closed by its drag leaves no keyboard
  over the screen underneath.
- On device, Android: no screen gains a new control, and the back button still closes the keyboard.
- Sections of `docs/reviews/2026-11-06-ios-keyboard-dismissal-analysis.md` (removed in the 2026-12-27 cleanup; see git history) record the research and
  the audit this decision answers (F-K1–F-K7).
