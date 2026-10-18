@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of a [MetoSlider]. The filled part of the track is a light under the track's glass:
 * [coreColor] is its source, under the thumb, and the beam behind the thumb fades towards
 * [glowColor] along the track. The thumb at rest is a solid pill in [thumbColor], the theme's
 * neutral — the toggle's unlit disc — and the glass lens it becomes under a finger is tinted
 * with [coreColor]. The `disabled…` colours are their muted counterparts.
 *
 * The light is the theme's `primary`, like the toggle's lamp and every other "on" in the app, and
 * fades into `primaryContainer` — the deeper tone of the same hue on a dark theme, the paler one on
 * a light theme — so the filled track reads as progress on both without being a flat bar of
 * primary. Create instances through [MetoSliderDefaults.colors] so the theme-derived set stays in
 * one place.
 */
@Immutable
public class MetoSliderColors internal constructor(
    public val coreColor: Color,
    public val glowColor: Color,
    public val thumbColor: Color,
    public val disabledCoreColor: Color,
    public val disabledGlowColor: Color,
    public val disabledThumbColor: Color,
) {
    /** The light's colour at its source. */
    internal fun coreColorFor(enabled: Boolean): Color =
        if (enabled) coreColor else disabledCoreColor

    /** The colour the beam fades towards. */
    internal fun glowColorFor(enabled: Boolean): Color =
        if (enabled) glowColor else disabledGlowColor

    /** The resting thumb's colour. */
    internal fun thumbColorFor(enabled: Boolean): Color =
        if (enabled) thumbColor else disabledThumbColor

    /**
     * The beam's colour at its far end from the thumb: the core faded [BEAM_TAIL_FADE] of the way
     * into the glow, in Oklab (Compose's colour `lerp`). Not the glow itself: a long track in the
     * container tone alone would read as empty on a light theme.
     */
    internal fun tailColorFor(enabled: Boolean): Color =
        lerp(coreColorFor(enabled), glowColorFor(enabled), BEAM_TAIL_FADE)

    /** The light's source under the thumb: the core lifted towards white, as the toggle's filament is. */
    internal fun hotColorFor(enabled: Boolean): Color {
        val core = coreColorFor(enabled)
        return lerp(core, Color.White.copy(alpha = core.alpha), HOT_WHITE_MIX)
    }

    private companion object {
        /** How far the beam's tail fades from the core into the glow: past half way, still clearly lit. */
        const val BEAM_TAIL_FADE = 0.55f

        /** How much white the source carries over the core: a visible hot spot, not a white dot. */
        const val HOT_WHITE_MIX = 0.3f
    }
}

/** Defaults and the themed colour factory for [MetoSlider]. */
public object MetoSliderDefaults {

    /**
     * The [MetoSliderColors]: the light in the theme's `primary`, its beam fading into
     * `primaryContainer`, the resting thumb in the theme's `outline` (the toggle's unlit disc), and
     * every colour at the shared disabled alpha when the slider does not respond. Override the hue
     * for a slider that belongs to a coloured subject, such as a tool.
     */
    @Composable
    public fun colors(
        coreColor: Color = MaterialTheme.colorScheme.primary,
        glowColor: Color = MaterialTheme.colorScheme.primaryContainer,
        thumbColor: Color = MaterialTheme.colorScheme.outline,
        disabledCoreColor: Color = coreColor.copy(alpha = DISABLED_ALPHA),
        disabledGlowColor: Color = glowColor.copy(alpha = DISABLED_ALPHA),
        disabledThumbColor: Color = thumbColor.copy(alpha = DISABLED_ALPHA),
    ): MetoSliderColors = MetoSliderColors(
        coreColor = coreColor,
        glowColor = glowColor,
        thumbColor = thumbColor,
        disabledCoreColor = disabledCoreColor,
        disabledGlowColor = disabledGlowColor,
        disabledThumbColor = disabledThumbColor,
    )

    private const val DISABLED_ALPHA = 0.38f
}
