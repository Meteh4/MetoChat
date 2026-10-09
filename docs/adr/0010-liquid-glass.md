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
   `depth = 1` and a 28dp blur at every size. It may also add a `tint`. The message field uses
   10% primary over 35% surface. On frosted glass (older Android) the tint is laid over the
   container color.
5. **Input.** We keep `HazeInput.Sources`, not `HazeInput.Backdrop`. Menus are popups in their
   own window, and only Sources reaches across a window boundary.

## Consequences

- The app looks the same on iOS, desktop and Android 13+. Older Android devices keep frosted glass.
- Glass is experimental. A Haze update may change its API. The change is limited to `MetoGlass.kt`.
- Glass costs more GPU time than blur. Measure it on low-end Android 13 devices before release
  (PROJECT_RULES §12.3).
