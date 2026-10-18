@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of a [MetoGlassToggle]. Checked, the indicator is a lamp: [coreColor] is its hot
 * source and [glowColor] the light its beam fades into and casts around it. Unchecked, the lamp is
 * out and the indicator is a solid disc in [thumbColor], the theme's neutral; between the two —
 * while the indicator travels, or is held part-way by a finger — the disc brightens and takes the
 * lamp's colour as it dissolves into it. The `disabled…` colours are their muted counterparts.
 *
 * The lamp is lit in the theme's `primary`, like every other "on" in the app, and its beam fades
 * into `primaryContainer` — the deeper tone of the same hue on a dark theme, the paler one on a
 * light theme, so the light falls off into its own colour on both. The unlit disc is the theme's
 * neutral, so "off" is quiet. Create instances through [MetoGlassToggleDefaults.colors] so the
 * theme-derived set stays in one place.
 */
@Immutable
public class MetoGlassToggleColors internal constructor(
    public val coreColor: Color,
    public val glowColor: Color,
    public val thumbColor: Color,
    public val disabledCoreColor: Color,
    public val disabledGlowColor: Color,
    public val disabledThumbColor: Color,
) {
    /**
     * The indicator's body colour when it is [lit] of the way from the unlit disc (0) to the lamp at
     * full power (1): the disc brightens, then takes the lamp's colour — the way a filament lights
     * up — rather than crossing straight from grey to the lamp's hue, which dulls halfway on a
     * dark disc. Both steps interpolate in Oklab (Compose's colour `lerp`).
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
}

/** Defaults and the themed colour factory for [MetoGlassToggle]. */
public object MetoGlassToggleDefaults {

    /**
     * The [MetoGlassToggleColors]: the lamp in the theme's `primary`, its beam fading into
     * `primaryContainer`, the unlit disc in the theme's `outline` (the colour Material gives an
     * unchecked switch's thumb), and every colour at the shared disabled alpha when the toggle does
     * not respond. Override a hue only for a surface where the primary would not carry.
     */
    @Composable
    public fun colors(
        coreColor: Color = MaterialTheme.colorScheme.primary,
        glowColor: Color = MaterialTheme.colorScheme.primaryContainer,
        thumbColor: Color = MaterialTheme.colorScheme.outline,
        disabledCoreColor: Color = coreColor.copy(alpha = DISABLED_ALPHA),
        disabledGlowColor: Color = glowColor.copy(alpha = DISABLED_ALPHA),
        disabledThumbColor: Color = thumbColor.copy(alpha = DISABLED_ALPHA),
    ): MetoGlassToggleColors = MetoGlassToggleColors(
        coreColor = coreColor,
        glowColor = glowColor,
        thumbColor = thumbColor,
        disabledCoreColor = disabledCoreColor,
        disabledGlowColor = disabledGlowColor,
        disabledThumbColor = disabledThumbColor,
    )

    private const val DISABLED_ALPHA = 0.38f
}
