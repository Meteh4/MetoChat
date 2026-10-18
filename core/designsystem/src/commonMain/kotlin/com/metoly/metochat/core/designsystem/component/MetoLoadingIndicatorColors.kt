@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The colours of [MetoLoadingIndicator] and [MetoLoadingScreen]: one lights the morphing shape and
 * draws its edge, one carries the optional label, one backs a full-screen wait.
 */
@Immutable
public class MetoLoadingIndicatorColors(
    public val indicatorColor: Color,
    public val labelColor: Color,
    public val containerColor: Color,
)

public object MetoLoadingIndicatorDefaults {

    /**
     * The themed [MetoLoadingIndicatorColors]: the brand primary lights the shape, the label stays
     * the neutral `onSurfaceVariant`, and a full-screen wait sits on the theme background.
     *
     * Override for a wait on a background of its own — the media viewer's black, for instance —
     * where the theme colour would not carry.
     */
    @Composable
    public fun colors(
        indicatorColor: Color = MaterialTheme.colorScheme.primary,
        labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        containerColor: Color = MaterialTheme.colorScheme.background,
    ): MetoLoadingIndicatorColors = MetoLoadingIndicatorColors(
        indicatorColor = indicatorColor,
        labelColor = labelColor,
        containerColor = containerColor,
    )
}
