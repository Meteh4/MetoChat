<!--suppress SpellCheckingInspection -->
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

1. **The lens is press feedback, not a state.** On touch a disc of the tab bar's clear glass
   (`glassLens`: `GlassStyle.clear`, edge refraction, no specular, no edge shadow) grows out of the
   control's center, past its ring, to 1.5× its 24dp, and stays while the finger holds it. On
   release it shrinks back into the center and is gone, while the control plays the press it
   already had (shrink under the finger, pop on release). A tap that lets go before the lens has
   grown still gets the whole motion — the lens finishes growing, then shrinks — because a press
   that only showed the glass on a hold would hide it from nearly every tap. The control's checked
   state stays a solid light (R-COMP-22) and is untouched.
2. **One composable, one animation.** `MetoPressLens` (internal, `BoxScope`) holds the whole
   behavior; the controls place it after their disc and pass their own interaction source
   (R-COMP-17), so the lens, the shrink and the wash describe the same touch. The lens' size, as a
   multiple of the control's, is a single `Animatable` on the motion scheme's fast spatial spring
   (the tab bar's swell spring): a press animates it to 1.5, a release to 1.5 and then to 0, and a
   canceled touch to 0, with each new touch event retargeting it. There is no separate fade: the lens
   appears by growing and leaves by shrinking, so nothing animated is read in composition. It is
   composed only while the size is above zero (`derivedStateOf`), so an idle control composes no
   glass and demands no captured layer; a display-only or disabled control never shows it.
3. **It refracts the control alone.** Haze draws only what a `hazeSource` captured, and an effect may
   not consume a source it is drawn inside — a control cannot refract the page it sits on. Each
   control owns a backdrop (R-COMP-42) that holds its disc and nothing else: the disc is drawn with
   its press scale inside the source, the lens follows it as a sibling.
4. **Laid out, not scaled.** The tab bar scales its lens with a `graphicsLayer`, and scales the
   content it samples with it. A control's lens cannot: scaling the glass would magnify the disc it
   samples and show it twice, once on screen and once enlarged in the lens, and would cancel the
   shrink the user asked to keep. The lens is therefore measured at its current size every frame
   (a `layout` modifier reading the animation, the parent's size unchanged), so its rim is a real
   edge at every size, the sampled disc and the one on screen coincide, and only the rim bends it.
5. **Tinted.** A 24dp disc gives the lens little to refract, so the control's lens wears a body:
   `glassLens` gained a `tint`, laid behind what the glass refracts (`backgroundColor`), set to the
   control's lit color at 15% — the opacity the tab bar's lens has at rest. Where liquid glass
   cannot be drawn (Android below 13) the lens is that tinted disc alone, swelling and fading the
   same way, as the tab bar falls back to its tinted disc.

## Consequences

- Call sites are unchanged; the controls' public API did not move.
- A touched control costs one captured layer (its 24dp disc) and one glass effect of up to 36dp,
  relaid out each frame it grows or shrinks, for the length of the press and its release. Nothing
  while idle.
- The lens answers touches only: a keyboard or accessibility activation pops the control (from the
  click itself) but grows no lens, since there is no press to grow it from.
- The swell (1.5) and the tint (15%) are estimates against the tab bar's values, not tuned on a
  device; the knobs are the constants at the bottom of `MetoPressLens.kt`. The look of the clear
  lens' rim over a 2dp ring, and whether the tint is enough for the lens to read as a bubble over
  the page, need a device.
- R-COMP-24 names the two ways glass answers a press (a glass control swells itself, a selection
  control brings the lens up), and R-COMP-45 is the rule for the lens.
