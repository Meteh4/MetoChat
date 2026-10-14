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
pill's end; the ON / OFF caption sits at the other end.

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
     light reads through the tint. The captions are drawn over the glass in both cases and stay
     crisp.
   The toggle is the only caller; no component tunes Haze optics on its own (ADR 0010, decision 2).
3. **Conventional rest places.** The travel fraction is now 0 unchecked, 1 checked: the indicator
   rests at the **end** when checked (the right in left-to-right layouts) with ON captioning the
   start, and at the start when unchecked with OFF captioning the end, mirrored in right-to-left
   layouts. `MetoGlassToggleColors` lerps from the off pair to the on pair accordingly.
4. **The light's shape.** The three layers (shared ambient wash, halo, body) are ovals, longer than
   they are tall: at rest the body lies 1.45× as wide as it is tall, inset 0.6 track heights from
   its end, and the wash and halo are carried towards the middle of the track (40% and 20% of the
   way); on the move the light gathers into a round body (`travelSpread`) and stretches along its
   motion as the lens does (`travelStretch`). Brushes are centred on the origin and translated to
   the light, so `drawWithCache` rebuilds them only while the indicator travels and the resting
   breath redraws cached brushes.

## Consequences

- The toggle is liquid glass everywhere runtime shaders exist, including the two settings screens
  that never had a backdrop. Each toggle costs one captured layer and one glass effect of 76×36dp,
  redrawn every frame by the breath; measure a settings list on a low-end Android 13 device
  (PROJECT_RULES §12.3).
- The light's geometry and the lit-content optics were tuned against a simulation of the blur and
  depth mix, not on a device. The refraction at the pill's ends and the glass lighting still need a
  look on hardware; the knobs are the constants at the bottom of `MetoGlassToggle.kt` and
  `LitContentOptics` in `MetoGlass.kt`.
- `MetoGlassFab` still draws its radial light with `drawBehind` under its glass and has the same
  problem under liquid glass. It is out of scope here and can adopt the same arrangement.
