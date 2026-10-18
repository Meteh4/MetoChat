@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * The light shared by the circular selection controls ([MetoCheckbox],
 * [MetoRadioButton]) and the glass floating action button (`MetoGlassFab`).
 *
 * The light almost never leaves the component, and then only just barely: a selection
 * control fills with [drawLitDisc] — solid, lit colour inside its ring — and casts a
 * short reflection onto the surface immediately around its ring ([drawLightReflection],
 * reaching only half a radius out, where the wide halo would have gone several times
 * further). The glass FAB has no reflection at all: it wears the same radial falloff as
 * a wash over its own glass ([drawRadialLight]), clipped to its shape.
 *
 * This is light, not glass: there is no blur, no backdrop, no translucency in the fill
 * and no specular highlight — the disc is opaque. Both helpers are pure drawing; the
 * animated progress is read by the caller in its draw phase, so a frame costs a redraw,
 * never a recomposition (R-MOT-4, R-PERF-5).
 */

/**
 * The radial falloff of the contained light as a brush: brightest where the light sits,
 * fading to nothing at its edge. Shared by every lit component; callers always clip it
 * to their own shape, so the falloff is only ever seen inside the component.
 */
internal fun ambientLightBrush(color: Color, center: Offset, radius: Float, progress: Float): Brush =
    Brush.radialGradient(
        0f to color.copy(alpha = LIGHT_CORE_ALPHA * progress),
        LIGHT_MID_STOP to color.copy(alpha = LIGHT_MID_ALPHA * progress),
        LIGHT_FAR_STOP to color.copy(alpha = LIGHT_FAR_ALPHA * progress),
        1f to Color.Transparent,
        center = center,
        radius = radius,
    )

/**
 * The short reflection a lit disc casts around its own ring: the ambient falloff, but
 * capped at [REFLECTION_RADIUS_FRACTION] of the disc radius, so the light hugs the
 * component instead of washing over the content around it. Drawn before the disc, so
 * only the part outside the ring is ever visible.
 */
internal fun DrawScope.drawLightReflection(color: Color, radius: Float, progress: Float) {
    val reflectionRadius = radius * REFLECTION_RADIUS_FRACTION
    drawCircle(
        brush = ambientLightBrush(color = color, center = center, radius = reflectionRadius, progress = progress),
        radius = reflectionRadius,
        center = center,
    )
}

/**
 * A radial wash of light over a surface (the glass FAB): brightest in the middle, fading
 * to nothing at [radius]. Uses the ambient falloff at miniature scale; the caller clips
 * it to its own shape.
 */
internal fun DrawScope.drawRadialLight(color: Color, radius: Float, intensity: Float, lightCenter: Offset = center) {
    drawCircle(
        brush = ambientLightBrush(color = color, center = lightCenter, radius = radius, progress = intensity),
        radius = radius,
        center = lightCenter,
    )
}

/** The lit disc itself: a flat, opaque fill. No gradient, no highlight — just lit colour. */
internal fun DrawScope.drawLitDisc(color: Color, radius: Float, progress: Float) {
    drawCircle(
        color = color,
        radius = radius,
        center = center,
        alpha = progress,
    )
}

/** How far the lit disc's reflection reaches, as a multiple of the disc radius. */
private const val REFLECTION_RADIUS_FRACTION = 1.5f

/**
 * Strength of the shared radial wash ([drawRadialLight]) at rest and under the finger. Worn by
 * every surface the wash lights — the glass floating action button and the labelled icon button —
 * so a press brightens the light by the same amount everywhere.
 */
internal const val LIGHT_IDLE_INTENSITY = 0.55f
internal const val LIGHT_PRESSED_INTENSITY = 1f

private const val LIGHT_CORE_ALPHA = 0.5f
private const val LIGHT_MID_ALPHA = 0.22f
private const val LIGHT_FAR_ALPHA = 0.06f
private const val LIGHT_MID_STOP = 0.45f
private const val LIGHT_FAR_STOP = 0.75f
