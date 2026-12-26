@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.metoly.metochat.core.designsystem.theme.MetoBorder

/**
 * The colors of a [MetoRadioButton] in every state. [selectedColor] is the ambient light
 * color (the lit disc and its rim) of a selected, enabled radio button,
 * [unselectedBorderColor] is the light-gray ring, [selectedBorderColor] is the ring once the glow
 * has filled the circle, and [dotColor] is the core dot drawn inside it; the `disabled…`
 * colors are their muted counterparts. Create instances through
 * [MetoRadioButtonDefaults.colors] so theme changes stay in one place.
 */
@Immutable
public class MetoRadioButtonColors internal constructor(
    public val selectedColor: Color,
    public val unselectedBorderColor: Color,
    public val selectedBorderColor: Color,
    public val dotColor: Color,
    public val disabledSelectedColor: Color,
    public val disabledUnselectedBorderColor: Color,
    public val disabledDotColor: Color,
) {
    internal fun selectedColorFor(enabled: Boolean): Color =
        if (enabled) selectedColor else disabledSelectedColor

    internal fun borderColorFor(enabled: Boolean, progress: Float): Color = lerp(
        start = if (enabled) unselectedBorderColor else disabledUnselectedBorderColor,
        stop = if (enabled) selectedBorderColor else disabledSelectedColor,
        fraction = progress,
    )

    internal fun dotColorFor(enabled: Boolean): Color =
        if (enabled) dotColor else disabledDotColor
}

/** Defaults and the themed color factory for [MetoRadioButton]. */
public object MetoRadioButtonDefaults {

    /**
     * The themed [MetoRadioButtonColors]: a primary ambient light, the shared light-gray
     * unselected ring (`MetoBorder`) and a core dot in `onPrimary`, mirroring
     * [MetoCheckboxDefaults.colors]. The selected ring defaults to the light color lifted
     * towards white — the lit rim of the ring. Every color can be overridden for a call site that
     * genuinely needs its own set; the disabled colors then derive from the overridden
     * ones unless they are given too.
     */
    @Composable
    public fun colors(
        selectedColor: Color = MaterialTheme.colorScheme.primary,
        unselectedBorderColor: Color = MetoBorder.color,
        selectedBorderColor: Color = lerp(selectedColor, Color.White, RIM_LIGHT_FRACTION),
        dotColor: Color = MaterialTheme.colorScheme.onPrimary,
        disabledSelectedColor: Color = selectedColor.copy(alpha = DISABLED_ALPHA),
        disabledUnselectedBorderColor: Color = unselectedBorderColor.copy(alpha = DISABLED_ALPHA),
        disabledDotColor: Color = dotColor.copy(alpha = DISABLED_ALPHA),
    ): MetoRadioButtonColors = MetoRadioButtonColors(
        selectedColor = selectedColor,
        unselectedBorderColor = unselectedBorderColor,
        selectedBorderColor = selectedBorderColor,
        dotColor = dotColor,
        disabledSelectedColor = disabledSelectedColor,
        disabledUnselectedBorderColor = disabledUnselectedBorderColor,
        disabledDotColor = disabledDotColor,
    )

    private const val DISABLED_ALPHA = 0.38f

    /** How far the selected ring is lifted towards white: its lit rim. */
    private const val RIM_LIGHT_FRACTION = 0.3f
}
