package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of a [MetoGlassToggle]. Checked, the indicator is a lamp: [coreColor] is its hot body
 * and [glowColor] the light it casts. Unchecked, the lamp is out and the indicator is a solid disc
 * in [thumbColor], the theme's neutral; between the two — while the indicator travels, or is held
 * part-way by a finger — the disc warms from the one into the other. [labelColor] carries the muted
 * ON / OFF captions. The `disabled…` colours are their muted counterparts.
 *
 * The lamp's hue is a signal colour, deliberately theme-independent like traffic lights
 * (`MetoPresenceColors`): a warm amber reads "lit, drawing power" in both themes. The unlit disc and
 * the captions are the theme's neutrals instead, so "off" is quiet. Create instances through
 * [MetoGlassToggleDefaults.colors] so the signal pair and the theme-derived neutrals stay in one place.
 */
@Immutable
public class MetoGlassToggleColors internal constructor(
    public val coreColor: Color,
    public val glowColor: Color,
    public val thumbColor: Color,
    public val labelColor: Color,
    public val disabledCoreColor: Color,
    public val disabledGlowColor: Color,
    public val disabledThumbColor: Color,
    public val disabledLabelColor: Color,
) {
    /**
     * The indicator's body colour when it is [lit] of the way from the unlit disc (0) to the lamp at
     * full power (1): the disc brightens as it warms, then takes the lamp's colour — the way a
     * filament lights up — rather than crossing straight from grey to yellow, which passes through
     * olive on a dark disc. Both steps interpolate in Oklab (Compose's colour `lerp`).
     */
    internal fun bodyColorFor(enabled: Boolean, lit: Float): Color {
        val fraction = lit.coerceIn(0f, 1f)
        val brightened = lerp(thumbColorFor(enabled), Color.White.copy(alpha = thumbColorFor(enabled).alpha), fraction)
        return lerp(brightened, coreColorFor(enabled), fraction)
    }

    /** The lamp's body colour at full power. */
    internal fun coreColorFor(enabled: Boolean): Color =
        if (enabled) coreColor else disabledCoreColor

    /** The lamp's glow colour; its strength, not its hue, follows how lit the indicator is. */
    internal fun glowColorFor(enabled: Boolean): Color =
        if (enabled) glowColor else disabledGlowColor

    /** The unlit disc's colour. */
    internal fun thumbColorFor(enabled: Boolean): Color =
        if (enabled) thumbColor else disabledThumbColor

    internal fun labelColorFor(enabled: Boolean): Color =
        if (enabled) labelColor else disabledLabelColor
}

/** Defaults and the themed colour factory for [MetoGlassToggle]. */
public object MetoGlassToggleDefaults {

    /**
     * The [MetoGlassToggleColors]: the amber lamp at full strength, the unlit disc in the theme's
     * `outline` (the colour Material gives an unchecked switch's thumb), the muted captions in its
     * `onSurfaceVariant`, and every colour at the shared disabled alpha when the toggle does not
     * respond. Override a hue only for a surface where the signal would not carry.
     */
    @Composable
    public fun colors(
        coreColor: Color = Core,
        glowColor: Color = Glow,
        thumbColor: Color = MaterialTheme.colorScheme.outline,
        labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        disabledCoreColor: Color = coreColor.copy(alpha = DISABLED_ALPHA),
        disabledGlowColor: Color = glowColor.copy(alpha = DISABLED_ALPHA),
        disabledThumbColor: Color = thumbColor.copy(alpha = DISABLED_ALPHA),
        disabledLabelColor: Color = labelColor.copy(alpha = DISABLED_ALPHA),
    ): MetoGlassToggleColors = MetoGlassToggleColors(
        coreColor = coreColor,
        glowColor = glowColor,
        thumbColor = thumbColor,
        labelColor = labelColor,
        disabledCoreColor = disabledCoreColor,
        disabledGlowColor = disabledGlowColor,
        disabledThumbColor = disabledThumbColor,
        disabledLabelColor = disabledLabelColor,
    )

    private const val DISABLED_ALPHA = 0.38f

    /** Checked: a hot amber body, as a lamp lit at full power. */
    private val Core = Color(0xFFFFE142)

    /** The warm orange the lit body's light falls off into. */
    private val Glow = Color(0xFFFF9A17)
}
