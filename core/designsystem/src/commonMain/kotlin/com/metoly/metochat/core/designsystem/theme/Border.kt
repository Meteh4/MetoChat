@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/**
 * The faint light-grey ring that edges the app's own controls: the glass floating action button,
 * the circular selection controls and the labelled icon button all wear this one ring, so it is
 * defined once instead of per component.
 *
 * It is an edge, not a frame — a control is recognised by its shape, its icon and its light, and
 * the ring only separates it from busy content.
 */
public object MetoBorder {
    /** 2dp: thin enough to read as an edge on a 24dp control and on a 56dp one alike. */
    public val width: Dp = MetoSpacing.xxs

    /**
     * 80/255. Deliberately faint so content behind a control shows through the ring instead of
     * being stamped over; a full-strength outline would compete with the control's own light.
     */
    public const val ALPHA: Float = 0.31f

    /** The ring colour: the theme's `outlineVariant` at [ALPHA], so it follows light and dark. */
    public val color: Color
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.outlineVariant.copy(alpha = ALPHA)
}
