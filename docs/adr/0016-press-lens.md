# ADR 0016: The tab bar's lens as press feedback for selection controls

- **Status:** Accepted
- **Date:** 2026-10-14

## Context

The design system has two glass idioms: the toggle's light under glass (ADR 0015) and the tab
bar's draggable lens (ADR 0011), a disc of clear liquid glass that swells under the finger. The
circular selection controls (`MetoCheckbox`, `MetoRadioButton`, R-COMP-22) had neither; they
answer a press by shrinking, with a soft wash inside the ring, and pop on release.

An attempt to light them under glass like the toggle was reverted (ADR 0015, consequences): at 24dp
the glass has nothing to show, and the controls lost their solid fill. The glass language should
still reach them, and the tab bar already has the gesture that fits a press: a lens that comes up,
swells while the finger holds it and shrinks back when it lifts.

## Decisions

1. **The lens is press feedback, not a state.** While a finger holds a checkbox or a radio button, a
   disc of the tab bar's clear glass (`glassLens`: `GlassStyle.clear`, edge refraction, no specular,
   no edge shadow) comes up over the control, swells to 1.5× its 24dp and stays; on release it
   shrinks back and clears, while the control plays the press it already had (shrink under the
   finger, pop on release). The swell is `glassPressScale` on the motion scheme's fast spatial
   spring and the fade its default effects spring — the tab bar's own. The control's checked state
   stays a solid light (R-COMP-22) and is untouched.
2. **One composable.** `MetoPressLens` (internal, `BoxScope`) holds the whole behaviour; the controls
   place it after their disc and pass their own interaction source (R-COMP-17), so the lens, the
   shrink and the wash describe the same touch. It is composed only while its fade is above zero
   (`derivedStateOf`), so an idle control composes no glass and demands no captured layer; a
   display-only or disabled control never shows it.
3. **It refracts the control alone.** Haze draws only what a `hazeSource` captured, and an effect may
   not consume a source it is drawn inside — a control cannot refract the page it sits on. Each
   control owns a backdrop (R-COMP-42) that holds its disc and nothing else: the disc is drawn with
   its press scale inside the source, the lens follows it as a sibling.
4. **Laid out, not scaled.** The tab bar scales its lens with a `graphicsLayer`, and scales the
   content it samples with it. A control's lens cannot: scaling the glass would magnify the disc it
   samples and show it twice, once on screen and once enlarged in the lens, and would cancel the
   shrink the user asked to keep. The lens is therefore measured at its swollen size every frame of
   the swell (a `layout` modifier reading the press scale, the parent's size unchanged), so its rim
   is a real edge at every size, the sampled disc and the one on screen coincide, and only the rim
   bends it.
5. **Tinted.** A 24dp disc gives the lens little to refract, so the control's lens wears a body:
   `glassLens` gained a `tint`, laid behind what the glass refracts (`backgroundColor`), set to the
   control's lit colour at 15% — the opacity the tab bar's lens has at rest. Where liquid glass
   cannot be drawn (Android below 13) the lens is that tinted disc alone, swelling and fading the
   same way, as the tab bar falls back to its tinted disc.

## Consequences

- Call sites are unchanged; the controls' public API did not move.
- A pressed control costs one captured layer (its 24dp disc) and one glass effect of up to 36dp,
  relaid out each frame of the swell, for the length of the press. Nothing while idle.
- The swell (1.5) and the tint (15%) are estimates against the tab bar's values, not tuned on a
  device; the knobs are the constants at the bottom of `MetoPressLens.kt`. The look of the clear
  lens' rim over a 2dp ring, and whether the tint is enough for the lens to read as a bubble over
  the page, need a device.
- R-COMP-24 names the two ways glass answers a press (a glass control swells itself, a selection
  control brings the lens up), and R-COMP-45 is the rule for the lens.
