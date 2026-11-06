<!--suppress SpellCheckingInspection -->
# ADR 0010: Material 3 liquid glass

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

Glass surfaces (the auth sheet, the bottom navigation bar and the dropdown menu pills) used
Haze's frosted blur (`haze-blur-materials`). Haze 2 also ships **Glass**, a liquid-glass effect
with refraction, depth blur and a lit rim, and `haze-glass-material3`, which takes its surface
color from the Material 3 theme. We want this look across the app.

Glass is marked `@ExperimentalHazeApi`. It needs runtime shaders. Without them (Android below 13)
Haze draws a simplified version with no refraction or blur, and that version shows the backdrop
**unblurred** behind the content, so text over it can be hard to read.

## Decisions

1. **Dependencies.** `core:designsystem` adds `dev.chrisbanes.haze:haze-glass` and
   `haze-glass-material3`, the same version as the other Haze artifacts. They stay
   implementation details of the design system. Feature modules still never see Haze types.
2. **One entry point.** Every glass component fills itself through the internal
   `glassFill(backdrop, shape, opaqueColor, …)` (`decoration/MetoGlass.kt`), which is the only
   place that opts in to `ExperimentalHazeApi`:
   - **Liquid:** `Modifier.hazeGlass(HazeInput.Sources(…), GlassStyle.regular.material3())` with
     the surface's `RoundedCornerShape`. We use the Regular style because it is the one meant
     for surfaces with text.
   - **Frosted:** where `isGlassRenderingSupported` is false (Android API < 33, an
     `expect`/`actual` value), we keep the old `hazeBlur` with `HazeMaterials.thin`, so text stays
     legible.
   - **Opaque:** without a backdrop, an opaque container color, as before.
3. **Rim and press.** Liquid glass draws its own lit rim, so components add their own hairline
   or gradient rim only for Frosted and Opaque. The bottom bar keeps its 2dp border, which is
   part of its design. Clickable glass (menu pills) passes its `InteractionSource` to Glass, which
   lights up and shrinks slightly (0.97) on press in place of a ripple. Frosted and Opaque pills
   keep the ripple.
4. **Full blur and tint.** Regular blurs small surfaces only partly: below 64dp it mixes 65%
   blur with 35% sharp backdrop. Glass that holds text over busy content, such as the chat
   message field, passes `fullyBlurred = true`. It keeps Regular's refraction and rim, but uses
   `depth = 1` and a 25dp blur at every size. It may also add a `tint`. The message field uses
   10% primary over 35% surface. On frosted glass (older Android) the tint is laid over the
   container color.
5. **As close to iOS as Haze allows** (decided after decision 4):
   - **Untinted.** Glass keeps Haze's Regular tone, which is calibrated against native iOS 27. The
     message field's brand and surface tint from decision 4 is removed. Tint is only for prominent
     controls, as on iOS (`MetoGlassFab`).
     Floating chrome over content is the other exception: like iOS controls over photos, the
     round buttons (`MetoGlassIconButton`) and title pills of the chat and media viewer top bars,
     and the viewer's reply field, use fully blurred glass tinted with
     `MetoGlassDefaults.chromeTint` (25% black in dark themes, 25% white in light ones), so icons
     and text stay legible over busy or bright content.
   - **Diffusion.** iOS 27 diffuses busy content more where text sits on glass. The message field
     and the menu pills use `fullyBlurred`: full depth at every size. The blur was first 25dp, the
     value Regular gives large panels. That looked too frosted on small surfaces, so it is now
     22.5dp (10% less). Frosted glass on older Android also uses 10% less than
     `HazeMaterials.thin`: 21.6dp instead of 24dp.
   - **Edges.** Liquid glass edges itself with a dark rim under a specular highlight, as iOS 27
     does. The bottom bar's 2dp border is drawn only for frosted and opaque glass.
   - **Interactive glass.** On press, light gathers under the finger (light radius 1.2× the
     shortest side) and the lens deepens (refraction ×1.08, white point +0.04). Controls swell
     with a bouncy spring through `glassPressScale` (1.06, small buttons 1.12), because Glass
     itself only scales down. Menu rows do not swell, matching iOS.
6. **Input.** We keep `HazeInput.Sources`, not `HazeInput.Backdrop`. Menus are popups in their
   own window, and only Sources reaches across a window boundary.
7. **No outlines** (decided after decision 6, supersedes the rims of decisions 3 and 5). Glass has
   no outline at all: `glassFill` turns off Glass's lit rim (`specularIntensity(0f)` and a
   transparent `edgeShadow`), and no component draws a border for frosted or opaque glass.
   Surfaces are told apart by blur, refraction and tone only. **The bottom bar is the exception**
   and keeps its outline, which is part of its design: `glassFill(withRim = true)` keeps the lit
   rim on liquid glass, and frosted and opaque bars draw the 2dp border.
   The system's increase contrast and show borders settings still bring Glass's rim back.

8. **Overlays say which sources they sample** (decided with decision 6). A surface Material
   presents in a layer of its own — a menu popup, a modal sheet, a dialog — finishes after the
   screen it covers, so it asks its state for the capture it encloses
   (`glassFill(ownLayer = true)` → `HazeSourceSelection.All`) instead of relying on Haze's ancestor
   discovery, which is written for glass drawn *inside* the pass it samples. Glass drawn inside the
   capture's own pass (a toast, a bar within a screen) keeps the default `Behind`: sampling the
   source it is drawing into is the feedback loop Haze refuses to render.

   The first iOS report — the kebab menu and every bottom sheet with no glass at all — was **not**
   this. It was the app-wide outside-tap keyboard rule that had been put on the shell's capture
   node, and the glass returned when that rule was removed ([ADR 0061](0061-keyboard-dismissal.md),
   R-COMP in §11.2). Both decisions stay and they answer different questions: this one says which
   pixels a covering layer samples, the other keeps a capture node a node that only draws. The
   internal reason a pointer handler there could empty a capture was never proven; the correlation
   was a device result, and it is recorded as one.

## Consequences

- The app looks the same on iOS, desktop and Android 13+. Older Android devices keep frosted glass.
- Glass is experimental. A Haze update may change its API. The change is limited to `MetoGlass.kt`.
- Where the platform has no separate windows (iOS), an overlay's glass depends on the shell's
  capture being drawn before the overlay layer, which is why `RootNavigation` captures the whole
  graph for every non-auth screen and why the overlays read that state rather than a local one.
- Glass costs more GPU time than blur. Measure it on low-end Android 13 devices before release
  (PROJECT_RULES §12.3).
