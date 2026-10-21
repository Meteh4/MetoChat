<!--suppress SpellCheckingInspection -->
# ADR 0035: Theme preference — System, Light, and Dark per device

- **Status:** Accepted
- **Date:** 2026-10-21

## Context

`MetoChatTheme` previously read `isSystemInDarkTheme()` on its own, leaving users no way to keep
MetoChat dark on a daytime phone or bright on an OLED dark phone. Adding `System`, `Light`, and
`Dark` crosses four boundaries that cannot be treated casually:

1. **Cold start, starting window & process death:** Both the OS starting window (`AndroidManifest`
   theme + `DecorView` fill) and an asynchronously loaded Kotlin `Flow` can paint a white flash in a
   dark room before or during frame 1 — or lose an open theme sheet when Android kills the background
   process.
2. **Device scope vs. account scope:** Room (`MetoDatabase`) belongs to one signed-in user and is
   erased on sign-out and account switch (`R-OFF-6`). Display appearance belongs to the physical
   device: the auth screen must honor it before anyone signs in, and logging out must leave it
   untouched.
3. **Edge-to-edge bars, modal windows & native window traits:**
   - On Android, `ModalBottomSheet` and `Dialog` run inside separate `DialogWindowProvider` windows
     whose navigation bar contrast ignores the `Activity` window unless synced explicitly; nested
     dark surfaces (`MediaViewerScreen`) also share the `Activity` window and must never restore
     stale bar flags if the outer theme changes underneath them.
   - On iOS, forcing `UIWindow.overrideUserInterfaceStyle` to `Light` or `Dark` when the user chose
     `System` mutates `traitCollection.userInterfaceStyle` and locks `isSystemInDarkTheme()` out of
     Control Center updates; conversely, scanning `connectedScenes` only inside a one-shot coroutine
     can miss a window attached right after initial composition.
   - On macOS Desktop, leaving AWT's root pane unstyled leaves a bright `Aqua` title bar over dark
     Compose content.
4. **Navigation preservation:** Flipping the theme while browsing must keep the active Navigation 3
   graph, its `ViewModelStore`, scroll positions, and open glass bottom sheets alive.

## Decisions

### 1. Pure domain model and use cases (`core:model`, `core:domain`)

`ThemePreference { System, Light, Dark }` (`ThemePreference.Default = System`) lives in
`core:model` (`com.metoly.metochat.core.model.settings`). `ThemePreferencesRepository`,
`ObserveThemePreferenceUseCase`, and `SetThemePreferenceUseCase` live in `core:domain`.

### 2. Pre-warmed synchronous reads and serialized non-cancellable writes (`core:data`)

`DefaultThemePreferencesRepository` backs a single `StateFlow<ThemePreference>` with a platform
`DevicePreferencesDataSource`:

- **Android:** app-private `SharedPreferences` (`metochat_device_preferences`) pre-warmed eagerly
  (`createdAtStart = true`) during `Application.onCreate` so first-frame reads avoid main-thread
  `awaitLoadedLocked()` stalls (`R-PERF-1`), and written with synchronous `editor.commit()` inside
  `withContext(NonCancellable + ioDispatcher)` so immediate process death never drops a selection.
- **iOS:** `NSUserDefaults.standardUserDefaults`, persisted out-of-process by `cfprefsd`.
- **Desktop (JVM):** a UTF-8 `java.util.Properties` file written via sibling temp file and atomic
  `Files.move(..., REPLACE_EXISTING)` under `FileKit.filesDir` (`java.base` only, keeping `desktopApp`
  jlink runtime modules untouched).

### 3. Single root theme authority & platform window chroming (`:shared`, `androidApp`, `core:designsystem`)

- `AppViewModel` combines `AuthState` and `ThemePreference` into a single immutable `AppUiState`
  (`PROJECT_RULES.md` §5.2), keeping `RootState` independent so `Crossfade` and `GraphViewModelStoreOwner`
  stay untouched across live theme switches.
- `androidApp` defines `Theme.MetoChat` in `values/themes.xml` (`#FBF8FF`) and
  `values-night/themes.xml` (`#131318`), and `MainActivity.onCreate` synchronously configures
  `enableEdgeToEdge(...)` and `window.decorView` fill from `ThemePreferencesRepository` before
  `setContent`, eliminating pre-first-frame and `adjustResize` keyboard flashes.
- `SystemBarsEffect(darkTheme)` resolves `DialogWindowProvider` windows first (for modal sheets and
  dialogs) and the `Activity` window second, maintaining a per-window `WindowBarStack` so nested dark
  surfaces (`MediaViewerScreen`) always hand bar contrast back to the current outer theme.
- `PlatformThemeOverrideEffect(darkThemeOverride)` applies `UIUserInterfaceStyleUnspecified` /
  `Light` / `Dark` synchronously in `SideEffect` and re-applies on `UIWindowDidBecomeVisibleNotification`
  on iOS, and sets `"apple.awt.application.appearance"` on `RootPaneContainer` windows on JVM/macOS.
- Material You dynamic wallpaper colors (`dynamicColor`) remain intentionally disabled in v1 so brand
  surfaces and `MetoSettingColors` jewel discs preserve calibrated contrast across devices.

### 4. Profile "Settings" disclosure row, live glass sheet & process-death state (`feature:profile:impl`)

`ProfileSettingsGroup` (`Res.string.profile_group_app`) exposes a `Theme` `MetoDisclosureRow` lit in
`MetoSettingColors.Appearance` (`#FF4F7B`) whose icon (`Contrast`, `LightMode`, `DarkMode`) and
supporting text reflect the active preference (`System` / `Light` / `Dark`). `ProfileThemeSheet`
presents radio-grouped `MetoSettingTile`s (`Modifier.selectableGroup()`, `Role.RadioButton`,
`MetoRadioButton(onClick = null)` with live selection spring pop and selection haptics) and stays
open on selection (including re-taps on the active choice) so the user can compare the live glass
palette before swiping or tapping outside to dismiss. `ProfileDestination` persists the open
`ProfileSheet` across OS process death via `rememberSaveable`, sanitizing transient `isSaving` flags
on restoration.

### 5. Multi-plane GPU circular reveal ("Eclipse Reveal", `core:designsystem`)

Interpolating 36 `ColorScheme` colors with `animateColorAsState` would recompose the entire screen
tree and every Haze glass surface on every frame (`R-MOT-4`, `R-PERF-5`) while washing `#131318` ↔
`#FBF8FF` through mid-gray mud. Instead, `MetoThemeTransitionHost` (`ThemeTransition.kt`) and
`MetoThemeTransitionPlane` drive a shared-clock GPU snapshot reveal across the root `App` window and
any open overlay window (`MetoGlassModalBottomSheet`, `MetoAlertDialog`):

- **Zero-Blink Pre-Animation Pipeline (`App.kt` + `ThemeTransition.kt` + `PlatformThemeReveal.ios.kt`):**
  - `PlatformThemeOverrideEffect` is gated inside `MetoThemeTransitionHost` until `barFlipFraction`,
    while `rememberDeviceSystemDarkTheme()` reads `UIScreen.mainScreen.traitCollection` directly so
    status bars / `UIWindow.overrideUserInterfaceStyle` never jump 1 frame ahead of snapshot capture.
  - **iOS (`PlatformThemeReveal.ios.kt` + `SystemAppearance.ios.kt` + `ThemeTransition.kt`):**
    `window.snapshotViewAfterScreenUpdates` (`_UIReplicantView`) is **never** used over
    `CAMetalLayer` because `_UIReplicantView` aliases `CAMetalLayer`'s 3-buffer swapchain
    `IOSurface` ring without copying pixels — within 3 rendered frames of flipping the theme, Skia
    wraps around the ring buffer and overwrites the shared `IOSurface` in place, causing the
    curtain itself to flash! Instead:
    1. `enableMetalLayerReadback` sets `CAMetalLayer.framebufferOnly = false`
       (`MTLTextureUsageShaderRead`) on startup and whenever a `ModalBottomSheet` window appears.
    2. `captureFlattenedOpaqueImage` flattens all visible `UIWindow`s (`MainWindow` +
       `SheetWindow`) once into a dedicated `opaque = true`, full-Retina `UIGraphicsImageRenderer`
       `UIImage` (`CGImage`) with **zero shared memory** with `CAMetalLayer` and **zero multi-scrim
       alpha stacking**, placing a single `CAShapeLayer(fillRule = kCAFillRuleEvenOdd)`-masked
       `UIImageView` on `windows.last()`.
    3. `dispatchThemeSelection` scans out that independent `UIImageView` for 2 VSyncs (`~16ms`)
       before mutating ViewModel/DataStore state, lets `CAMetalLayer` render 3 frames in the new
       theme behind the opaque curtain, and sweeps the single `CAShapeLayer` mask at `120Hz`
       ProMotion.
  - **Android & Desktop (`ThemeTransition.kt`):** freezes `Frame 0` on `Frame -1`'s recorded GPU
    display list while `toImageBitmap()` completes on the RenderThread, then draws live content in
    `ClipOp.Intersect` and snapshot content in `ClipOp.Difference` with zero double-alpha flash.
  - When the operating system's Reduce / Remove Motion setting is enabled, snapshot capture is
    skipped completely (`0ms`).
- Each plane records its live content + `ClipOp.Difference` masked snapshot inside its
  `GraphicsLayer` and draws the `1.5.dp` refractive primary rim **outside** the recorded layer, so
  rapid mid-flight interruptions capture the partial wave cleanly without baking frozen ring marks.
  If a window resizes or rotates mid-wave, stale-aspect snapshots drop immediately.
- Touch taps radiate from the exact fingertip pixel (`PointerEventPass.Initial`), LTR/RTL keyboard
  and screen-reader activations radiate from the selected `MetoRadioButton`, and OS-triggered
  `System` changes radiate from the center of `MetoStarBackdrop` (`x = 12%, y = 14%`).

