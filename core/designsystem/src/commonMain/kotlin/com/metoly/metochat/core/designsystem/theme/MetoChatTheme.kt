@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable

/**
 * MetoChat Material 3 theme.
 *
 * Motion uses the expressive Material scheme: components and app animations take their specs
 * from `MaterialTheme.motionScheme` (PROJECT_RULES §11.4).
 *
 * @param dynamicColor uses Material You wallpaper colors on Android 12+. Off by default to keep the brand.
 */
// The opt-in covers versions where the expressive motion scheme is still experimental.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
public fun MetoChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dynamicScheme = if (dynamicColor) platformDynamicColorScheme(darkTheme) else null
    val colorScheme = dynamicScheme ?: if (darkTheme) DarkColorScheme else LightColorScheme
    val transitionController = LocalThemeTransitionController.current
    SystemBarsEffect(darkTheme = transitionController?.barsDarkTheme ?: darkTheme)
    MaterialTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = metoTypography(),
        content = content,
    )
}

/** Returns the platform dynamic color scheme, or `null` when unsupported. */
@Composable
@Suppress("unused") // Used by the Android actual implementation.
internal expect fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme?
