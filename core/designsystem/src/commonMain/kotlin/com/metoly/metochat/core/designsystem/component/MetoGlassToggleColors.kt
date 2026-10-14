package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of a [MetoGlassToggle] in both of its states: the `on…` pair lights the indicator
 * while the toggle is checked — a hot core colour and the coloured glow around it — and the `off…`
 * pair does the same unchecked; [labelColor] carries the muted ON/OFF captions. The `disabled…`
 * colours are their muted counterparts.
 *
 * The two hues are signal colours, deliberately theme-independent like traffic lights
 * (`MetoPresenceColors`): a warm amber reads "lit, drawing power", a cool green "idle, safe", in
 * both themes. Create instances through [MetoGlassToggleDefaults.colors] so the signal pair and the
 * theme-derived label colour stay in one place.
 */
@Immutable
public class MetoGlassToggleColors internal constructor(
    public val onCoreColor: Color,
    public val onGlowColor: Color,
    public val offCoreColor: Color,
    public val offGlowColor: Color,
    public val labelColor: Color,
    public val disabledOnCoreColor: Color,
    public val disabledOnGlowColor: Color,
    public val disabledOffCoreColor: Color,
    public val disabledOffGlowColor: Color,
    public val disabledLabelColor: Color,
) {
    /** The indicator's core colour at [travel]: 0 is the unchecked (OFF) rest, 1 the checked (ON) one. */
    internal fun coreColorFor(enabled: Boolean, travel: Float): Color = lerp(
        start = if (enabled) offCoreColor else disabledOffCoreColor,
        stop = if (enabled) onCoreColor else disabledOnCoreColor,
        fraction = travel.coerceIn(0f, 1f),
    )

    /** The indicator's glow colour at [travel], crossing over with the core so one light moves. */
    internal fun glowColorFor(enabled: Boolean, travel: Float): Color = lerp(
        start = if (enabled) offGlowColor else disabledOffGlowColor,
        stop = if (enabled) onGlowColor else disabledOnGlowColor,
        fraction = travel.coerceIn(0f, 1f),
    )

    internal fun labelColorFor(enabled: Boolean): Color =
        if (enabled) labelColor else disabledLabelColor
}

/** Defaults and the themed colour factory for [MetoGlassToggle]. */
public object MetoGlassToggleDefaults {

    /**
     * The [MetoGlassToggleColors]: the amber/green signal pair at full strength, the muted captions
     * in the theme's `onSurfaceVariant`, and every colour at the shared disabled alpha when the
     * toggle does not respond. Override a hue only for a surface where the signal would not carry.
     */
    @Composable
    public fun colors(
        onCoreColor: Color = OnCore,
        onGlowColor: Color = OnGlow,
        offCoreColor: Color = OffCore,
        offGlowColor: Color = OffGlow,
        labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        disabledOnCoreColor: Color = onCoreColor.copy(alpha = DISABLED_ALPHA),
        disabledOnGlowColor: Color = onGlowColor.copy(alpha = DISABLED_ALPHA),
        disabledOffCoreColor: Color = offCoreColor.copy(alpha = DISABLED_ALPHA),
        disabledOffGlowColor: Color = offGlowColor.copy(alpha = DISABLED_ALPHA),
        disabledLabelColor: Color = labelColor.copy(alpha = DISABLED_ALPHA),
    ): MetoGlassToggleColors = MetoGlassToggleColors(
        onCoreColor = onCoreColor,
        onGlowColor = onGlowColor,
        offCoreColor = offCoreColor,
        offGlowColor = offGlowColor,
        labelColor = labelColor,
        disabledOnCoreColor = disabledOnCoreColor,
        disabledOnGlowColor = disabledOnGlowColor,
        disabledOffCoreColor = disabledOffCoreColor,
        disabledOffGlowColor = disabledOffGlowColor,
        disabledLabelColor = disabledLabelColor,
    )

    private const val DISABLED_ALPHA = 0.38f

    /** Checked: a hot amber core, as a lamp lit at full power. */
    private val OnCore = Color(0xFFFFE142)

    /** The warm orange the checked core's light falls off into. */
    private val OnGlow = Color(0xFFFF9A17)

    /** Unchecked: a cool, bright green core — idle, safe. */
    private val OffCore = Color(0xFF38F0A6)

    /** The green the unchecked core's light falls off into. */
    private val OffGlow = Color(0xFF0BD08A)
}
