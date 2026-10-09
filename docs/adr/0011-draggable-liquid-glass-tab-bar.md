# ADR 0011: Draggable liquid-glass tab bar

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

The Home bottom bar (`MetoGlassNavigationBar`) drew a clear glass lens behind the selected tab, but
the lens could only be tapped to a new position. It did not follow the finger, had no stretch, and
the selected colour switched at once instead of being revealed as the lens moved.

The iOS 26 tab bar, which the bar is meant to match, behaves differently:

- the selection lens is a clear glass pill that follows a drag and springs onto the nearest tab on
  release;
- it lights up and swells under the finger, and stretches along its motion;
- the selected tab's icon and label take the accent colour only where the lens covers them.

Haze 2.0.1 provides the building blocks: `GlassStyle.clear`, `hazeGlass(interactionSource = …)` with
`pressed { }` responses, and `interactionLightRadiusFraction`. Its sample `GlassSlider` shows how a
draggable glass thumb is driven from pointer input.

## Decisions

1. **One gesture owner.** The bar's root handles all touches (`Modifier.metoNavigationGestures`).
   The tab items have no pointer input and only describe themselves to accessibility services
   (`Role.Tab`, `selected`, `onClick`). Taps and drags therefore never compete.
2. **Lens geometry.** The lens sits one tab cell wide, inset by 4dp, and is positioned in tab cells
   (`MetoLensState.position`). A grab offset keeps the point the finger holds under the lens
   constant while dragging, so the lens never jumps under a finger that started on it.
3. **Drag and selection.** While a finger drags, the lens follows it and the selection changes when
   the lens crosses into another tab. Each change plays `MetoHaptics.selectionChanged()` (R-FB-2:
   "a drag moved the selection onto another choice"). On release the lens springs to the nearest tab
   with the release velocity. A tap selects the tab under the finger, including the current one,
   which scrolls it to the top (R-FB-8).
4. **No haptic on a tap.** The previous bar played a haptic on every tab switch. R-FB-2 lists tab
   switches among the places without haptics, so that feedback was removed.
5. **Refraction and press.** The lens is `GlassStyle.clear` (Haze's refraction at its edges). A
   touch inside it uses Haze's interactive response: light gathers under the finger, refraction
   deepens and the white point rises. Its size grows with `glassPressScale` to 1.3×: at rest the
   lens is 54dp tall inside the 62dp bar, and under the finger it is about 70dp, so it rises past
   the bar's edges. The bar's container is clipped, but the lens and the tab layers are not.
6. **Stretch.** The lens stretches along the direction of motion (up to 12%, squeezed 6% in height)
   in proportion to its velocity, read from the drag while the finger is down and from the settle
   animation afterwards. The stretch is continuous through the release.
7. **Content under the lens.** The tab row is a Haze source (`zIndex = 1`), above the backdrop
   (`zIndex = 0`). The lens samples every source (`HazeSourceSelection.All`), so the icons beneath it
   are refracted together with the backdrop. The bar's container samples only the backdrop
   (`All.where { zIndex < 1 }`), so it never blurs its own icons. Without liquid glass, no source is
   declared and the lens is the plain disc.
8. **Colour reveal.** The primary-colour tab row is drawn above the lens, clipped to the lens
   rectangle, and scaled about the lens centre with the lens, so the selected icon sits exactly
   where the lens magnifies it. The unscaled rectangle is used inside the layer, since the layer
   scales it. This layer has cleared semantics, so each tab is announced once.
9. **Motion.** The settle spring is `MaterialTheme.motionScheme.defaultSpatialSpec()`. The press
   response uses `fastSpatialSpec()` instead of an explicit spring (R-MOT-1). Lens position,
   velocity and press are read only in draw and layer lambdas, so moving the lens does not
   recompose the bar (R-MOT-4, R-PERF-5).
10. **Fallbacks.** When `glassLens` returns `null` (no backdrop, or a renderer that Haze does not
   support), the lens is a translucent primary disc. The container keeps the frosted or opaque fallbacks of ADR 0010.
   Haze stays inside `core:designsystem` (`MetoGlass.kt` is the only file that opts in to
   `ExperimentalHazeApi`).

## Consequences

- The bar's public API changed: `MetoGlassNavigationBar` takes an `onSelect: (Int) -> Unit`
  callback, and `MetoGlassNavigationBarItem` takes `onSelect` instead of `onClick`. Home is the only
  caller.
- Haze Glass is experimental, and its interactive response may change between releases. Changes
  stay in `MetoGlass.kt` and the `MetoGlassNavigation*` files.
- Each frame of a drag draws two tab rows, the lens glass and the bar glass, and the tab row is
  captured as a source. Measure it on a low-end Android 13 device before release (PROJECT_RULES
  §12.3, ADR 0010).
- Visual result is not verified here. The look of the swollen lens over the icons needs review on
  a device.
- The press response now uses the motion scheme's fast spatial spring, which is slightly stiffer
  than the explicit spring it replaces. The same change applies to every glass control that uses
  `glassPressScale`.
