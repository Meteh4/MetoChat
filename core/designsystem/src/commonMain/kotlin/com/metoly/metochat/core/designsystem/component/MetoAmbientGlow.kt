package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * The light shared by the circular selection controls ([MetoCheckbox],
 * [MetoRadioButton]) and the glass floating action button (`MetoGlassFab`).
 *
 * The light never leaves the component: there is no halo behind or around a control and
 * nothing spills onto the surrounding content. A selection control simply fills with
 * [drawLitDisc] — solid, lit colour inside its ring — and the glass FAB wears the same
 * radial falloff as a wash over its own glass ([drawRadialLight]), clipped to its shape.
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

private const val LIGHT_CORE_ALPHA = 0.5f
private const val LIGHT_MID_ALPHA = 0.22f
private const val LIGHT_FAR_ALPHA = 0.06f
private const val LIGHT_MID_STOP = 0.45f
private const val LIGHT_FAR_STOP = 0.75f
