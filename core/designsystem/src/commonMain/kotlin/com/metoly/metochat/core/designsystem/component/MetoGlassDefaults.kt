package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Shared values for the glass components. */
public object MetoGlassDefaults {
    /**
     * The tint of floating glass chrome over content (top bar buttons and pills, the media
     * viewer's reply field): it deepens the glass towards the theme's surface tone, so icons and
     * text stay legible over busy or bright content while the content still shows through,
     * blurred. A light black in dark themes, a light white in light themes.
     */
    public val chromeTint: Color
        @Composable
        @ReadOnlyComposable
        get() = if (MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE) {
            Color.Black.copy(alpha = CHROME_TINT_ALPHA)
        } else {
            Color.White.copy(alpha = CHROME_TINT_ALPHA)
        }
}

private const val CHROME_TINT_ALPHA = 0.25f
private const val DARK_SURFACE_LUMINANCE = 0.5f
