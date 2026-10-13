package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * The acrylic ambient glow shared by the circular selection controls ([MetoCheckbox],
 * [MetoRadioButton]): as [progress] goes from 0 to 1, [drawAmbientGlow] blooms the soft halo
 * outside the ring and [drawAcrylicFill] fills the disc with lit, translucent acrylic. Both
 * are pure drawing — the animated progress is read by the caller in its draw phase, so a
 * frame costs a redraw, never a recomposition (R-MOT-4, R-PERF-5).
 */

/** The soft light spilling outside the ring: one radial gradient fading to transparent. */
internal fun DrawScope.drawAmbientGlow(color: Color, radius: Float, progress: Float) {
    val haloRadius = radius + MetoSpacing.md.toPx() * progress
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                color.copy(alpha = AMBIENT_GLOW_ALPHA * progress),
                color.copy(alpha = AMBIENT_GLOW_ALPHA * AMBIENT_GLOW_MID_FRACTION * progress),
                Color.Transparent,
            ),
            center = center,
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = center,
    )
}

/**
 * The acrylic disc: a translucent radial gradient lit from the top start (a pale tint falling
 * into the saturated colour, then a deeper shade), with a specular highlight clipped to the
 * circle, so the fill reads as lit frosted acrylic rather than a flat colour.
 */
internal fun DrawScope.drawAcrylicFill(color: Color, radius: Float, progress: Float) {
    val circle = Path().apply {
        addOval(Rect(center = center, radius = radius))
    }
    val lightCenter = center + Offset(-radius * LIGHT_OFFSET_FRACTION, -radius * LIGHT_OFFSET_FRACTION)
    clipPath(circle) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    lerp(color, Color.White, LIGHT_TINT_FRACTION),
                    color,
                    lerp(color, Color.Black, SHADE_TINT_FRACTION),
                ),
                center = lightCenter,
                radius = radius * GRADIENT_RADIUS_FRACTION,
            ),
            radius = radius,
            center = center,
            alpha = progress,
        )
        drawCircle(
            color = Color.White.copy(alpha = SPECULAR_ALPHA * progress),
            radius = radius * SPECULAR_RADIUS_FRACTION,
            center = center + Offset(-radius * LIGHT_OFFSET_FRACTION, -radius * SPECULAR_OFFSET_FRACTION),
        )
    }
}

private const val AMBIENT_GLOW_ALPHA = 0.45f
private const val AMBIENT_GLOW_MID_FRACTION = 0.4f

private const val LIGHT_OFFSET_FRACTION = 0.35f
private const val LIGHT_TINT_FRACTION = 0.45f
private const val SHADE_TINT_FRACTION = 0.18f
private const val GRADIENT_RADIUS_FRACTION = 1.8f
private const val SPECULAR_ALPHA = 0.28f
private const val SPECULAR_RADIUS_FRACTION = 0.75f
private const val SPECULAR_OFFSET_FRACTION = 0.55f
