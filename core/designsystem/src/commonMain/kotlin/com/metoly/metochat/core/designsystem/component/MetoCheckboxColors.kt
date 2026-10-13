package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of a [MetoCheckbox] in every state: [checkedColor] is the ambient light colour
 * (the lit disc and its rim) of a checked, enabled checkbox, [uncheckedBorderColor] the
 * light-grey ring, [checkedBorderColor] the ring once the glow has filled the circle, and
 * [checkmarkColor] the drawn mark; the `disabled…` colours are their muted counterparts.
 * Create instances through [MetoCheckboxDefaults.colors] so theme changes stay in one place.
 */
@Immutable
public class MetoCheckboxColors internal constructor(
    public val checkedColor: Color,
    public val uncheckedBorderColor: Color,
    public val checkedBorderColor: Color,
    public val checkmarkColor: Color,
    public val disabledCheckedColor: Color,
    public val disabledUncheckedBorderColor: Color,
    public val disabledCheckmarkColor: Color,
) {
    internal fun checkedColorFor(enabled: Boolean): Color =
        if (enabled) checkedColor else disabledCheckedColor

    internal fun borderColorFor(enabled: Boolean, progress: Float): Color = lerp(
        start = if (enabled) uncheckedBorderColor else disabledUncheckedBorderColor,
        stop = if (enabled) checkedBorderColor else disabledCheckedColor,
        fraction = progress,
    )

    internal fun checkmarkColorFor(enabled: Boolean): Color =
        if (enabled) checkmarkColor else disabledCheckmarkColor
}

/** Defaults and the themed colour factory for [MetoCheckbox]. */
public object MetoCheckboxDefaults {

    /**
     * The themed [MetoCheckboxColors]: a primary ambient light, a light-grey unchecked
     * ring (`outlineVariant`) and a check mark in `onPrimary`. The checked ring defaults to
     * the light colour lifted towards white — the lit rim of the ring. Every colour can be overridden for
     * a call site that genuinely needs its own set; the disabled colours then derive from
     * the overridden ones unless they are given too.
     */
    @Composable
    public fun colors(
        checkedColor: Color = MaterialTheme.colorScheme.primary,
        uncheckedBorderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BORDER_ALPHA),
        checkedBorderColor: Color = lerp(checkedColor, Color.White, RIM_LIGHT_FRACTION),
        checkmarkColor: Color = MaterialTheme.colorScheme.onPrimary,
        disabledCheckedColor: Color = checkedColor.copy(alpha = DISABLED_ALPHA),
        disabledUncheckedBorderColor: Color = uncheckedBorderColor.copy(alpha = DISABLED_ALPHA),
        disabledCheckmarkColor: Color = checkmarkColor.copy(alpha = DISABLED_ALPHA),
    ): MetoCheckboxColors = MetoCheckboxColors(
        checkedColor = checkedColor,
        uncheckedBorderColor = uncheckedBorderColor,
        checkedBorderColor = checkedBorderColor,
        checkmarkColor = checkmarkColor,
        disabledCheckedColor = disabledCheckedColor,
        disabledUncheckedBorderColor = disabledUncheckedBorderColor,
        disabledCheckmarkColor = disabledCheckmarkColor,
    )

    private const val DISABLED_ALPHA = 0.38f

    /** Alpha of the 2dp light-grey unchecked ring, so it blends with what is behind it. */
    private const val BORDER_ALPHA = 0.31f

    /** How far the checked ring is lifted towards white: its lit rim. */
    private const val RIM_LIGHT_FRACTION = 0.3f
}
