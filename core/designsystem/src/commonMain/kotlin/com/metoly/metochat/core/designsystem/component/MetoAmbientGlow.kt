package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * The ambient light shared by the circular selection controls ([MetoCheckbox],
 * [MetoRadioButton]): as [progress] goes from 0 to 1, a spotlight seems to switch on
 * behind the disc. [drawAmbientLight] spills a soft halo onto whatever is behind the
 * control, brightest at the ring and falling off outwards, and [drawLitDisc] fills the
 * disc itself with the same colour, lit and solid.
 *
 * This is light, not glass: there is no blur, no backdrop, no translucency in the fill
 * and no specular highlight — the disc is opaque, and only the halo around it fades.
 * Both are pure drawing; the animated progress is read by the caller in its draw phase,
 * so a frame costs a redraw, never a recomposition (R-MOT-4, R-PERF-5). The same radial
 * falloff is reused as a light wash over the glass floating action button
 * ([drawRadialLight] in `MetoGlassFab`): one shared lighting language for the selection
 * controls and the prominent floating actions.
 */

/**
 * The spotlight spilling from behind the disc: one radial gradient whose falloff is
 * steepest just outside the ring, like light escaping around a backlit object.
 */
internal fun DrawScope.drawAmbientLight(color: Color, radius: Float, progress: Float) {
    val haloRadius = radius * HALO_RADIUS_FRACTION
    drawCircle(
        brush = ambientLightBrush(color = color, center = center, radius = haloRadius, progress = progress),
        radius = haloRadius,
        center = center,
    )
}

/**
 * The radial falloff of the ambient light as a brush, shared by the backlit halo behind
 * the selection controls and the light wash over the glass floating action button.
 */
internal fun ambientLightBrush(color: Color, center: Offset, radius: Float, progress: Float): Brush =
    Brush.radialGradient(
        0f to color.copy(alpha = HALO_CORE_ALPHA * progress),
        HALO_MID_STOP to color.copy(alpha = HALO_MID_ALPHA * progress),
        HALO_FAR_STOP to color.copy(alpha = HALO_FAR_ALPHA * progress),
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

/** How far the spotlight spills, as a multiple of the disc radius. */
private const val HALO_RADIUS_FRACTION = 2.6f

private const val HALO_CORE_ALPHA = 0.5f
private const val HALO_MID_ALPHA = 0.22f
private const val HALO_FAR_ALPHA = 0.06f
private const val HALO_MID_STOP = 0.45f
private const val HALO_FAR_STOP = 0.75f
