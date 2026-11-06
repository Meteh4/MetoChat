<!--suppress SpellCheckingInspection -->
# ADR 0061: Every text field carries the way out of the software keyboard

- **Status:** Accepted; replaces the scroll and outside-tap dismissals this ADR first chose.
  Device validation on iOS pending
- **Date:** 2026-11-06
- **Scope:** Presentation — how the software keyboard is dismissed. No data, network or navigation
  change.

## Context

The message field keeps focus while the user reads: the draft stays, the keyboard stays. On Android
that is not a problem, because back closes the keyboard, and on the desktop there is no software
keyboard to close. On iOS there is neither: Compose draws its own text field into a single `UIView`,
so UIKit's `UIScrollView.keyboardDismissMode` — the interactive dismissal every native chat app gets
for free — has nothing to attach to. On iOS the keyboard stayed up on the chat, on the sign-in and
sign-up forms, on the group and profile sheets, on the poll composer and on the pickers, until the
field was focused away or the screen was left.

This ADR first answered that with gestures: a scroll of the list put the keyboard away, and, because
a form has nothing to scroll, a tap that no element wanted put it away anywhere in the app. Both
were invisible, and both had to guess what the user meant:

- The **scroll rule** took a drag the user had given to the list, on four screens, to decide
  something about a field that was not the thing being dragged.
- The **outside-tap rule** sat on the shell's root (and on every sheet's body) and answered a
  gesture nobody had given it. It also put a pointer handler on the one node that draws the whole
  graph — which the shell also uses as the capture overlays blur ([ADR 0010](0010-liquid-glass.md))
  — so a drawing node carried input behaviour as well.

Neither is needed. What the user wants is a control: the field they are typing in is where the
keyboard belongs, and it is where they look for the way out.

## Decisions

### 1. The field carries the button

`MetoKeyboardDismissButton` (`core:designsystem`) is a 40dp icon button inside the field, in the
field's end cap: `MetoMessageField` puts it in the pill's button row, and `MetoTextField` puts it in
the `trailingIcon` slot, ahead of whatever icon the caller passes (a password reveal, a clear).

It shows **while the field holds focus** and nowhere else — a field at rest has nothing to dismiss,
and an icon that is always there is one more thing to read. `MetoTextField` reads that from the same
`MutableInteractionSource` its focus glow uses; `MetoMessageField` from the one it hands the text
input. Tapping it clears the field's focus and hides the keyboard.

Because the rule lives in the two field components, every screen that takes text has it — the chat,
its search results, the auth forms, the profile, group and poll sheets, the sticker dialogs, the
forward screen, the safety-number dialog — and a screen written next year has it without doing
anything.

### 2. The platform fact stays above the design system

`core:designsystem` cannot ask the platform whether a dismissal exists: the fact lives in
`core:ui/keyboard` (`hasSystemKeyboardDismissal`: Android and the desktop `true`, iOS `false`), and
`core:ui` depends on the design system, not the other way round. So the navigation shell provides
one value, `LocalMetoKeyboardDismissal` (`core:designsystem/keyboard`): the action that clears focus
and hides the keyboard, or `null` where the system has a dismissal of its own.

`null` is the whole gate. On Android the field shows nothing (back closes the keyboard), and on the
desktop it shows nothing (clearing focus would cost Enter-to-send). The shell is the right owner
because it draws every destination and every scene the nav host presents, and the value crosses a
window boundary, so the bottom sheets get it too.

### 3. Nothing takes a gesture any more

The scroll rule and the outside-tap rule are removed, with their tests and their locals: no nested
scroll hook, no `Modifier` on the shell's root or on a sheet's body. What the app answers is what
the user touched. This is the general rule the repository already follows for buttons and rows, now
applied to the keyboard: the way out is **visible**, where the typing happens.

The chat's floating slot above the list goes back to one action, the jump to the latest message,
which was the only thing it ever showed on the platforms that have a keyboard dismissal of their own.

**What the rule cost.** The outside-tap rule was applied to the shell's root — the same node that
captures the whole graph as the backdrop overlays blur ([ADR 0010](0010-liquid-glass.md) decision
8). On iOS the kebab menu and every bottom sheet lost their glass with it, and got it back when the
rule was removed. The internal reason was never proven; the device result was, twice: the surfaces
were flat with the rule and are glass without it. A capture node draws, and nothing that exists only
to read the finger belongs on it.

### 4. The search bars keep their own way out

`ChatSearchBar` — the glass search field of the chat, the Chats tab and the Groups tab — is a
bespoke field with its own end cap, which already carries a **close** control that ends the search
and takes the keyboard with it. It is a text field whose dismissal is part of its own design, so it
is not rebuilt on `MetoKeyboardDismissButton`; a second icon in a 48dp bar would crowd the clear and
the count it already shows.

## Alternatives considered

- **The scroll gesture** (this ADR's first decision). It worked without a control, and it took a
  gesture the list had been given. Reading while the keyboard is up is common enough that the two
  cannot be told apart — and every drag that was meant to *look* somewhere also threw away the
  keyboard the user had opened on purpose.
- **The app-wide outside tap** (this ADR's second decision). One rule covered twenty screens, which
  is why it was chosen; it also answered taps nobody had given it, and on iOS it had to sit on a
  node whose job is to draw.
- **A UIKit tap recognizer on the hosting view.** Swift cannot see whether Compose consumed the tap,
  so it would take the keyboard away while the user taps their own field — the one gesture that must
  never dismiss it.
- **Following the finger** (UIKit's interactive `keyboardDismissMode` feel). Compose animates its
  insets as a value, not as a gesture; driving them from a drag would mean a keyboard offset this
  app does not own, and layout work far below the screen that wants it.
- **Making the send button hide the keyboard as well.** It sends; a button that sometimes sends and
  sometimes closes the keyboard is a button nobody trusts.
- **A keyboard toolbar ("Done") in the fields that do not have one.** Material has no such
  affordance, and the pill and the outlined field both have an end cap that is already the home of
  their controls.

## Verification and release limits

- `KeyboardDismissButtonTest` covers the one decision the component makes: the button is shown only
  while the field is focused **and** only where the platform has no dismissal of its own.
- On an iPhone: type in the chat's message field — the keyboard-down icon is in the pill, next to
  send; tap it and the keyboard leaves, the draft and the cursor stay. Tap the field again: the icon
  is back. Do the same in the chat's search bar (its close control), the sign-in and sign-up forms,
  the profile bio sheet, the group name sheet, the poll composer, the forward screen's search and the
  location picker: every field that takes text has a way out, and no field at rest shows one.
- On an iPhone: tap an empty part of a screen, drag the message list, and swipe a bubble — none of
  them may take the keyboard away any more; only the button does.
- On Android and the desktop: no icon appears in any field, back still closes the keyboard on
  Android, Enter still sends on the desktop, and the chat's floating button is the scroll-to-bottom
  one again.
- With VoiceOver, confirm the button is announced (a 40dp icon inside a 48dp target) and that it is
  reachable before the send button.
- Not verified in this environment: no JDK and no Xcode here, so the change was reviewed rather than
  compiled; the device pass above is required before release.
