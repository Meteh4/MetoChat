package com.metoly.metochat.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable

private val MetoTypography = Typography()

/**
 * MetoChat Material 3 theme.
 *
 * @param dynamicColor uses Material You wallpaper colors on Android 12+. Off by default to keep the brand.
 */
@Composable
public fun MetoChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dynamicScheme = if (dynamicColor) platformDynamicColorScheme(darkTheme) else null
    val colorScheme = dynamicScheme ?: if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MetoTypography,
        content = content,
    )
}

/** Returns the platform dynamic color scheme, or `null` when unsupported. */
@Composable
internal expect fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme?
