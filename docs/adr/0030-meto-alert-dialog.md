<!--suppress SpellCheckingInspection -->
# ADR 0030: `MetoAlertDialog` — the app's dialog

- **Status:** Accepted
- **Date:** 2026-10-16

## Context

Every confirmation in the app — deleting a message or a chat, leaving a group, discarding edits,
logging out, naming a sticker pack, choosing how long to mute — was Material's `AlertDialog`: an
opaque tonal card with text buttons in a row, the one piece of chrome left that did not speak the
app's language. Everything around it is liquid glass (the sheets, menus, toasts, tiles and
buttons of `core:designsystem`), subjects are introduced by a lit disc, actions are full-width
pill buttons, and a running action shows its spinner in its button and freezes what is around it.
The user asked for the dialogs to match the app's theme and structure.

## Decisions

### 1. One component, `MetoAlertDialog`, in the design system (R-COMP-52)

A `Dialog` window (so it is modal and above every layer, as the sheets are) holding a glass card:
`MetoGlassSurface` with the chrome tint, fully blurred, over the **overlay** backdrop — the capture
of the whole graph that modal sheets and menus in their own windows read (R-COMP-42/43) — frosted
where liquid glass cannot be drawn and opaque without a backdrop. The card is at most 360 dp wide
(a question, not a form) and grows out of the center on the motion scheme's spatial spring.

Inside, in one column, sits the subject's `MetoIconDisc` (R-COMP-49) — lit in the error color for
something taken away, in the subject's own color otherwise — with the question as the title, what it
means as the body, and whatever the dialog asks for (`content`: a field, tiles of choices). Below that sit the
answers as full-width buttons **stacked in one order everywhere**: the confirmation filled (error when
destructive, else the subject's tint), alternatives tonal, and the way out as a quiet text button
last. That way the safe exit is always the same button in the same place, and a destructive answer is
never beside it.

### 2. Actions are data

`MetoDialogAction(text, onClick, enabled, loading, isDestructive)`: a call site says what the
answers are and the component draws them. An action that `loading`s shows the shared button
spinner and freezes the dialog — no button answers, neither a tap outside nor the back gesture
dismisses — until it ends (R-FB-6); the call sites that kept their own `isRunning` branches lost
them.

### 3. The dialog hosts the toasts of what it covers

As `MetoGlassModalBottomSheet` does (R-COMP-43): the dialog is another window over the layer that
opened it, so it hosts that layer's `LocalMetoToastState` over the window's bottom edge — over the
scrim, not the card, which is small and whose buttons must stay clear — one `LocalMetoToastLayer`
deeper, so a failure reported while the dialog waits ("deleting failed") is seen.

### 4. Every dialog moved, none redesigned in place

The fifteen dialogs of the chat, the media and sticker editors, the poll, the groups, the
conversations, the profile and the storage screens now call `MetoAlertDialog`. Their words did
not change; their icons did where a subject had none (leaving a group, removing a member). The
sticker preview — a dialog with a picture and no title — gained the title "Sticker". Logging out
keeps the primary color its button on the page has; everything that deletes, discards, removes
or blocks is in the error color. Material's `AlertDialog` is no longer used by any feature.

## Alternatives considered

- **Styling Material's `AlertDialog` through its colors and shapes** — rejected: the row of text
  buttons, the lack of a disc and of a loading state, and the opaque container are the structure,
  not the colors; it would still not be the app's.
- **A glass sheet instead of a dialog for confirmations** — rejected: a question that takes one
  tap to answer belongs in the center of the screen, where the eye already is; sheets are for
  pages of content.
- **Previewing the dialog through its window** — not possible: a dialog's window never renders in
  a preview, so the card is an internal composable (`MetoAlertDialogCard`) the previews show
  still (R-COMP-40).

## Consequences

- `core:designsystem` gains `MetoAlertDialog`, `MetoDialogAction`, `MetoAlertDialogCard`
  (internal, for previews), `MetoAlertDialogButtons` and previews; `COMPONENT_RULES.md`
  R-COMP-52; PROJECT_RULES §11.2 names the component and forbids Material's dialog in features.
- `GroupSettingsDialogs`' confirmation takes an icon; `StickerPreviewDialog` has a title string.
