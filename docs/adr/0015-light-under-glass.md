# ADR 0015: A component's own light under its glass

- **Status:** Accepted
- **Date:** 2026-10-14

## Context

`MetoGlassToggle` (R-COMP-44) is a glass pill with a travelling light for a thumb. The light was
drawn with `drawBehind` under the track's `glassFill` and the KDoc promised it would "show through"
the glass. It did not:

- Haze Glass renders only what `hazeSource` captured. The light was never a source, so the glass
  (an opaque Material 3 `surface` background behind the captured backdrop) painted over it and hid
  it wherever liquid glass was drawn.
- Neither production call site (`NotificationSettingsSection`, `CreatePollSheet`) provides a
  `LocalMetoBackdropState`, so the toggle always fell back to its **opaque** fill, where the light
  was painted *on top of* a flat colour — light on glass, not light through it.
- The rest places were the reference's (checked = light on the left), the opposite of a switch.

The intended look (a reference the toggle reproduces frame by frame) is a hot, long body of light
inset into one end of a dark glass pill, its glow leaning towards the middle, bent by the glass at the
pill's end. Review of the first versions added four requirements: an unchecked toggle should not
shine at all — a lamp that is off is a solid disc — and should show no glass effect either, with the
glass effect growing as the toggle comes on; the indicator should follow a finger that drags it,
lighting up on the way; the lit light's source is not the centre of a thumb but the very edge of the
track — a torch held at the end and shone along it; and there are no ON / OFF captions.

## Decisions

1. **The light is the glass's backdrop.** The toggle draws its light first, captures it with
   `metoBackdropSource`, and draws the track's glass over it as a **sibling**, exactly as a screen
   arranges glass over a photo (R-COMP-42). The backdrop is the toggle's own
   (`rememberMetoBackdropState()`), holds nothing but the light, and is sampled by nothing but the
   toggle's glass. The toggle therefore needs no backdrop from its screen, never blurs the page,
   never leaks its light into a sheet's or bar's glass, and looks the same in a list, a sheet and a
   preview. R-COMP-42 is amended to name this one exception: a component owns a backdrop only for a
   light it draws itself.
2. **`glassFill(litContent = true)`.** Regular's optics and colour grading are calibrated for page
   content, not for a lamp:
   - Regular blurs a 36dp surface 65% deep at 20dp, which spreads a light the size of the
     indicator into a dim smear (and `fullyBlurred`, which the toggle used, erases it entirely).
     Lit content keeps a shallow blur — 8dp at 60% depth — so the body stays hot and the blur only
     softens its edge and casts its glow. A simulation of the depth mix over the drawn light chose
     these values; the refraction and lighting passes are not simulated and need a device check.
   - Refraction decays over 12dp from the rim — a third of the track height, the proportion the tab
     bar's lens uses — so the light bends along the pill's ends and is left alone in the middle.
   - Regular's white point (+0.55 light, −0.22 dark) is set to 0 so the light keeps its colour in
     both themes. The press response (light under the finger, +0.04 white point) is unchanged.
   - Frosted glass (Android below 13) wears `HazeMaterials.ultraThin` instead of `thin`, so the
     light reads through the tint. The unlit disc is drawn over the glass in both cases and stays
     crisp.
   The toggle is the only caller; no component tunes Haze optics on its own (ADR 0010, decision 2).
3. **Conventional rest places.** The travel fraction is now 0 unchecked, 1 checked: the indicator
   rests at the **end** when checked (the right in left-to-right layouts) with ON captioning the
   start, and at the start when unchecked with OFF captioning the end, mirrored in right-to-left
   layouts. `MetoGlassToggleColors` lerps from the off pair to the on pair accordingly.
4. **A torch at the rim.** The lamp's three layers (shared ambient wash, halo, beam) are soft
   ovals, longer than they are tall. At the checked rest the beam's source — the hot centre of its
   radial gradient — sits 0.3 track heights in from the end, inside the track's end cap but past
   its centre, and the beam lies 2× as wide as it is tall, so the track's rounded end cuts its
   outer half and the beam appears to be shone from the edge of the track along it, fading from
   the hot source through the core colour into the glow colour towards the middle; the wash and
   halo are carried the same way (40% and 20% of the distance to the middle). A pill-shaped beam
   (a stadium filled edge to edge with a gradient along the track) and a soft light held in a pill
   were both tried in review and rejected: the lit state is a light, and a light has no edge. On
   the move the light gathers into a short oval of the disc's aspect (`travelSpread`) and
   stretches with its speed as the lens does (`velocityStretch`, whether a spring or a finger
   moves it). Brushes are centred on the origin and translated to the source, so `drawWithCache`
   rebuilds them only while the indicator moves and the resting breath redraws cached brushes.
5. **A disc over the glass when unchecked, dissolving into the lamp.** How lit the indicator is
   follows the travel fraction — ahead of it: a quadratic ease-out (`litAt`), so a toggle dragged
   half way is three quarters lit and the change reads as light early instead of a warm disc that
   only lights up on arrival; the indicator's *place* still follows the travel exactly. The
   indicator is two layers that cross-fade along that light. The disc — a small, solid, crisp
   **pill** 1.45× as wide as it is tall and 0.58 track heights tall (the track's own shape in
   small, lying along it, and smaller than the lit beam, as a switch's thumb is smaller off than
   on; a plain ellipse was tried and read as a wrong shape against the pill track; the gathered
   beam has the same aspect, so the disc dissolves into a light of its own proportions), in the
   theme's `outline` (Material's colour for an unchecked switch's thumb), its end cap concentric
   with the start's so the margin runs evenly round it like a thumb's —
   is drawn **over** the glass as its content at opacity `1 − lit`, so an unchecked toggle shows no
   glass effect at all (the glass over an empty backdrop is a flat surface). The lamp is drawn
   **behind** the glass at opacity `lit`. As the light grows the disc brightens and then takes the
   lamp's colour (two Oklab `lerp`s: a straight grey-to-hue lerp dulls half way on a light theme's
   dark disc) while it fades, and the refracted, diffused lamp takes over beneath it: the glass
   effect grows with the light. Haze's Glass style is immutable and replaced only through
   recomposition, so the optics themselves cannot follow the travel per frame (R-MOT-4); the
   cross-fade gives the same reading at no per-frame cost. An unchecked toggle reads nothing per
   frame — the breath is read only by a lit lamp. The green "off" lamp and the ON / OFF captions
   of the first version are gone, and with them the caption string resources;
   `MetoGlassToggleColors` is now `core`, `glow`, `thumb` and their disabled counterparts. The
   disc's rest (0.63 heights from the start) and the lamp's (0.3 from the end) make the travel
   asymmetric; a drag still moves the indicator 1:1 over that range.
6. **The lamp is the theme's primary.** The first versions lit an amber signal colour, independent
   of the theme; review asked for the primary instead, so "on" is the same colour as every other
   "on" in the app. The beam's source is `primary` (whitened a little at its very centre) and it
   fades into `primaryContainer` — the deeper tone of the same hue on a dark theme, so the light
   falls off like a lamp's, and the paler one on a light theme, where it reads as the light's spill
   on a pale surface. Both come from `MaterialTheme.colorScheme` through
   `MetoGlassToggleDefaults.colors`, so a themed palette carries into the toggle unchanged. The
   track was narrowed from 76×36dp to 64×36dp at the same time: the beam's 2:1 oval reaches 45% of
   the track from the rim either way, and a shorter travel suits a one-finger drag.
6. **Drag to toggle.** `toggleable` keeps taps, keyboard and the `Switch` semantics; a horizontal
   drag detector after it in the chain takes the gesture over once the touch slop is crossed, which
   cancels the tap. The indicator follows the finger 1:1 along its travel range, so the light comes
   on under the finger; the glass is pressed for the length of the drag (a `PressInteraction` at
   the finger, in the glass's coordinates) so it swells and lights as for a tap; crossing the
   midpoint plays `thresholdReached()` once, the vocabulary's haptic for a drag that passed the
   point where letting go acts (R-FB-2). On release a flick of 125 dp/s or more (Material's switch
   threshold) goes the way it was thrown, a slower release settles on the nearer rest; the chosen
   end is reported through `onCheckedChange` when it differs from `checked`, and the indicator
   springs there with its release velocity. The state stays the caller's: the toggle re-syncs to
   `checked` whenever it changes, and should the caller keep its state, the indicator springs back
   to it when the settle ends. One `Animatable` (`MetoToggleTravel`) carries both taps and drags —
   the finger takes it over and hands it back where it left it — replacing the `updateTransition`
   of the first version, which cannot be seeked by a finger.

7. **The selection controls join.** Review asked for the same language on the checkbox and the
   radio button, so that every lit control in the app lights the same way. Both are now a lamp
   behind clear glass inside their ring (`LitGlassDisc`, shared by the two): the toggle's lamp
   (`lampBrush` in `MetoAmbientGlow.kt`, hot centre in `primary` falling off into
   `primaryContainer`) captured as the control's own backdrop, and lit-content glass over it with
   a **transparent** container — Haze composites the container colour behind the sampled input,
   so a transparent one leaves the glass nothing but what it refracts. That gives the toggle's
   "no glass when off" for free: an unselected control is only its ring, and the glass arrives
   with the light as the lamp fades in. Two details carry the pattern to a 24dp disc:
   - The lamp is a light at the centre, not a fill. A first version filled the disc edge to edge
     (bleeding past it so the refracted rim would find light), and on the device the glass did
     not show: a uniform fill gives it nothing to soften or bend. The lamp now reaches 80% of the
     radius — solid over the middle half of the diameter, a quarter of the disc, where the mark or
     dot sits, and faded out before the ring — so the page stays visible through the glass around
     it, and the glass shows in the falloff it softens and the page it bends in at the rim.
   - The frosted fallback (`HazeMaterials`) tints with the container colour at a luminance alpha,
     which for a transparent container is black at 55%; `glassFill` gives a transparent
     container an untinted blur instead.
   The old short reflection outside the ring (R-COMP-21's one exception) is removed: with the
   lamp behind glass the lit character comes from the glass, and no light leaves any control any
   more. The flat lit disc and the reflection helpers are gone from `MetoAmbientGlow.kt`. The
   selection progress, the press scale, the pop and the haptics are unchanged. Because these
   controls appear by the dozen in lists (contact pickers, poll options, storage rows), nothing
   of the lamp or the glass is composed while a control is out — the flip is a `derivedStateOf`
   on the progress, two recompositions per selection change, none per frame — so only the
   selected controls on screen cost a captured layer and a glass effect.

## Consequences

- The toggle is liquid glass everywhere runtime shaders exist, including the two settings screens
  that never had a backdrop. Each toggle costs one captured layer and one glass effect of 64×36dp,
  redrawn every frame by the breath; measure a settings list on a low-end Android 13 device
  (PROJECT_RULES §12.3).
- Each *selected* checkbox or radio button costs one captured layer and one glass effect of 24dp;
  unselected ones cost nothing. A multi-select list with many rows
  selected (the contact picker) is the case to measure; if it does not hold, the fallback is a
  per-screen switch to the opaque lit disc, not a change to the language.
- The light's geometry and the lit-content optics were tuned against a simulation of the blur and
  depth mix, not on a device. The refraction at the pill's ends and the glass lighting still need a
  look on hardware; the knobs are the constants at the bottom of `MetoGlassToggle.kt` and
  `LitContentOptics` in `MetoGlass.kt`.
- `MetoGlassFab` still draws its radial light with `drawBehind` under its glass and has the same
  problem under liquid glass. It is out of scope here and can adopt the same arrangement.
- The drag's feel — the 125 dp/s flick threshold, the stretch per travel per second, the brightening
  curve — was set from Material's switch and the navigation lens, not tuned on a device. The pure
  rules (`settleTarget`, `velocityStretch`, `bodyColorFor`) are unit-tested; the gesture itself
  needs a hand on hardware, including a drag inside the scrolling settings list.
