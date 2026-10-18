<!--suppress SpellCheckingInspection -->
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
   The bar is `BAR_CELL_WIDTH` (84dp) times the item count wide and centred. Tabs are not stretched
   to the screen, so the space between icons is set by that one constant.
2. **Lens geometry.** The lens sits one tab cell wide, inset by 6dp horizontally and not at all vertically, and is positioned in tab cells
   (`MetoLensState.position`). A grab offset keeps the point the finger holds under the lens
   constant while dragging, so the lens never jumps under a finger that started on it.
3. **Drag and selection.** While a finger drags, the lens follows it and the selection changes when
   the lens crosses into another tab. Each change plays `MetoHaptics.selectionChanged()` (R-FB-2:
   "a drag moved the selection onto another choice"). On release the lens springs to the nearest tab
   with the release velocity. A tap on another tab makes the lens travel there as if dragged: it is pressed (swells, glass on) for
   the whole trip and releases on arrival. A tap selects the tab under the finger, including the current one,
   which scrolls it to the top (R-FB-8).
4. **No haptic on a tap.** The previous bar played a haptic on every tab switch. R-FB-2 lists tab
   switches among the places without haptics, so that feedback was removed.
5. **Refraction and press.** The lens is `GlassStyle.clear` (Haze's refraction at its edges). A
   touch inside it uses Haze's interactive response: light gathers under the finger, refraction
   deepens and the white point rises. Its size grows with `glassPressScale` to 1.3×: at rest the
   lens is 58dp tall inside the 62dp bar, and under the finger it is about 70dp, so it rises past
   the bar's edges. The bar's container is clipped, but the lens and the tab layers are not.
6. **Stretch.** The lens stretches along the direction of motion (up to 12%, squeezed 6% in height)
   in proportion to its velocity, read from the drag while the finger is down and from the settle
   animation afterward. The stretch is continuous through the release.
7. **Edge-only glass.** The lens optics set `depth = 0` and `refractionProfile = Edge(16dp)`. The
   boundary refracts and fades to zero 16dp inward, and the centre is not diffused. Clear's default
   diffusion layer is removed, so the centre stays sharp.
8. **Active and idle lens.** The lens is glass only while it is pressed, dragged or settling
   (`MetoLensState.isActive`). At rest, it is a tinted primary disc, so an idle bar does no blur work.
   The glass fades in and out with the motion scheme's effects spec, through Haze's style alpha
   (`GlassStyle.alpha`), which Haze applies to the whole glass. The fade is animated, so the bar
   recomposes once per frame while it runs. The glass is composed only while its opacity is above
   zero. Lens movement is still read in layer lambdas only.
9. **Colour under the lens.** Tabs outside the lens keep the unselected colour: the unselected row is
   clipped to the lens rectangle (`ClipOp.Difference`). Inside the lens, the selected colour is
   shown by a lens window: a copy of the whole tab row, in the primary colour, laid out at the bar's
   own tab positions (no translation, so no offset) and clipped to the lens oval, the same shape
   as the glass. While the lens is
   active, that window is the Haze source (`zIndex = 2`), and the glass refracts it. The lens
   therefore refracts the primary-coloured tab, not the unselected one. The container samples only
   the page (`zIndex < 1`). The bar tint is a separate, unblurred source at `zIndex = 1`, so the lens
   refracts the sharp page under it. The container glass only blurs; it is not a lens source. The window has cleared semantics, so each tab is
   announced once.
10. **Bar touch.** Any touch on the bar presses it, and the whole bar swells to 1.04 with the
   motion scheme's fast spring. This value is an estimate tuned by eye, not measured from Apple.
11. **Motion.** The settle spring is `MaterialTheme.motionScheme.defaultSpatialSpec()`. The press
   response uses `fastSpatialSpec()` instead of an explicit spring (R-MOT-1). Lens position,
   velocity and press are read only in draw and layer lambdas, so moving the lens does not
   recompose the bar (R-MOT-4, R-PERF-5).
12. **Edge cases.** The selection is clamped to `0 until itemCount`, so a stale index cannot park the
    lens outside the bar. The bar lays itself out left-to-right even under a right-to-left locale,
    because tab positions are indices from the left. Apple Health's search-tab split and bar
    collapse are not part of this bar.
13. **Fallbacks.** When `glassLens` returns `null` (no backdrop, or a renderer that Haze does not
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
- The bar's touch scale (1.04) and the lens swell (1.3) are estimates. Tune them on a device.
- Visual result is not verified here. The look of the swollen lens over the icons needs review on
  a device.
- The press response now uses the motion scheme's fast spatial spring, which is slightly stiffer
  than the explicit spring it replaces. The same change applies to every glass control that uses
  `glassPressScale`.
