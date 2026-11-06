@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.runtime.Composable

/**
 * Aligns edge-to-edge status and navigation bar foreground contrast with [darkTheme] on platforms
 * that expose window bar icon brightness per composition subtree (Android).
 *
 * Restores the previous bar flags on disposal so a nested dark surface (for example the full-screen
 * media viewer) temporarily switches the status bar to light glyphs and hands control cleanly back
 * to the outer theme when dismissed.
 */
@Composable
@Suppress("unused")
internal expect fun SystemBarsEffect(darkTheme: Boolean)

/**
 * Temporarily requests bar contrast for a full-screen surface independent of the root theme
 * transition. Nested owners restore the current outer setting when disposed.
 */
@Composable
public expect fun MetoSystemBarsOverride(darkTheme: Boolean)

/**
 * Applies an explicit platform window appearance override at the application root:
 * - `null` follows the operating system (`UIUserInterfaceStyleUnspecified`) so `isSystemInDarkTheme()`
 *   stays live when the user toggles the OS Control Center switch;
 * - `false` forces light window chrome (`UIUserInterfaceStyleLight`);
 * - `true` forces dark window chrome (`UIUserInterfaceStyleDark`).
 */
@Composable
@Suppress("unused")
public expect fun PlatformThemeOverrideEffect(darkThemeOverride: Boolean?)

/**
 * Reads the underlying operating system's own dark-appearance setting directly from the device
 * screen/configuration so holding a temporary window override during a theme reveal never masks
 * `System` mode resolution.
 */
@Composable
public expect fun rememberDeviceSystemDarkTheme(): Boolean

/**
 * Reads the device's own Reduce / Remove Motion setting. Screens do not call this: they call the
 * public [rememberMetoReduceMotion], which also honours [LocalReduceMotion] (R-MOT-8).
 */
@Composable
internal expect fun rememberPlatformReduceMotion(): Boolean
