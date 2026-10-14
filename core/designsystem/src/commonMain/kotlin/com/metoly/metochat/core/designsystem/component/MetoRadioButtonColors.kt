package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.metoly.metochat.core.designsystem.theme.MetoBorder

/**
 * The colours of a [MetoRadioButton] in every state: [selectedColor] is the lamp a selected,
 * enabled radio button lights behind its glass — its hot body — and [glowColor] the colour that
 * lamp falls off into at the disc's edge; [unselectedBorderColor] the light-grey ring,
 * [selectedBorderColor] the ring once the light has filled the circle, and [dotColor] the core
 * dot drawn inside it; the `disabled…` colours are their muted counterparts. Create instances
 * through [MetoRadioButtonDefaults.colors] so theme changes stay in one place.
 */
@Immutable
public class MetoRadioButtonColors internal constructor(
    public val selectedColor: Color,
    public val glowColor: Color,
    public val unselectedBorderColor: Color,
    public val selectedBorderColor: Color,
    public val dotColor: Color,
    public val disabledSelectedColor: Color,
    public val disabledGlowColor: Color,
    public val disabledUnselectedBorderColor: Color,
    public val disabledDotColor: Color,
) {
    internal fun selectedColorFor(enabled: Boolean): Color =
        if (enabled) selectedColor else disabledSelectedColor

    internal fun glowColorFor(enabled: Boolean): Color =
        if (enabled) glowColor else disabledGlowColor

    internal fun borderColorFor(enabled: Boolean, progress: Float): Color = lerp(
        start = if (enabled) unselectedBorderColor else disabledUnselectedBorderColor,
        stop = if (enabled) selectedBorderColor else disabledSelectedColor,
        fraction = progress,
    )

    internal fun dotColorFor(enabled: Boolean): Color =
        if (enabled) dotColor else disabledDotColor
}

/** Defaults and the themed colour factory for [MetoRadioButton]. */
public object MetoRadioButtonDefaults {

    /**
     * The themed [MetoRadioButtonColors]: a lamp in `primary` falling off into `primaryContainer`
     * — the glass toggle's lamp, so every lit control in the app lights the same way — the shared
     * light-grey unselected ring (`MetoBorder`) and a core dot in `onPrimary`, mirroring
     * [MetoCheckboxDefaults.colors]. The selected ring defaults to the lamp colour lifted towards
     * white — the lit rim of the ring. Every colour can be overridden for a call site that
     * genuinely needs its own set; the disabled colours then derive from the overridden ones
     * unless they are given too.
     */
    @Composable
    public fun colors(
        selectedColor: Color = MaterialTheme.colorScheme.primary,
        glowColor: Color = MaterialTheme.colorScheme.primaryContainer,
        unselectedBorderColor: Color = MetoBorder.color,
        selectedBorderColor: Color = lerp(selectedColor, Color.White, RIM_LIGHT_FRACTION),
        dotColor: Color = MaterialTheme.colorScheme.onPrimary,
        disabledSelectedColor: Color = selectedColor.copy(alpha = DISABLED_ALPHA),
        disabledGlowColor: Color = glowColor.copy(alpha = DISABLED_ALPHA),
        disabledUnselectedBorderColor: Color = unselectedBorderColor.copy(alpha = DISABLED_ALPHA),
        disabledDotColor: Color = dotColor.copy(alpha = DISABLED_ALPHA),
    ): MetoRadioButtonColors = MetoRadioButtonColors(
        selectedColor = selectedColor,
        glowColor = glowColor,
        unselectedBorderColor = unselectedBorderColor,
        selectedBorderColor = selectedBorderColor,
        dotColor = dotColor,
        disabledSelectedColor = disabledSelectedColor,
        disabledGlowColor = disabledGlowColor,
        disabledUnselectedBorderColor = disabledUnselectedBorderColor,
        disabledDotColor = disabledDotColor,
    )

    private const val DISABLED_ALPHA = 0.38f

    /** How far the selected ring is lifted towards white: its lit rim. */
    private const val RIM_LIGHT_FRACTION = 0.3f
}
