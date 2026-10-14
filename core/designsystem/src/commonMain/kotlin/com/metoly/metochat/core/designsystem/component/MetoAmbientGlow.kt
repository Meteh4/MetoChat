package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp

/**
 * The light shared by every lit component: the lamp the glass toggle ([MetoGlassToggle]) and the
 * circular selection controls ([MetoCheckbox], [MetoRadioButton]) light behind their glass
 * ([lampBrush]), and the radial wash the glass floating action button (`MetoGlassFab`) and the
 * labelled icon button wear ([drawRadialLight], [ambientLightBrush]).
 *
 * The light never leaves the component: every caller clips it to its own shape, so no halo washes
 * over the content around a control. The lit controls are light under glass (ADR 0015): the lamp
 * is drawn first and captured as the control's own backdrop, and the control's glass over it
 * refracts and diffuses it — the glass is never painted on. These helpers are pure drawing; the
 * animated progress is read by the caller in its draw phase, so a frame costs a redraw, never a
 * recomposition (R-MOT-4, R-PERF-5).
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
 * The lamp every lit control lights behind its glass: a hot source — [coreColor] whitened a
 * little — the solid core colour, then the [glowColor] it fades into, to nothing at [radius].
 * The toggle pulls it into its beam; a selection control fills its disc with it and lets it run
 * on past the disc's edge, so the glass over the disc finds light, not the page, when it bends
 * the rim inwards. Centred on [center], so a caller that translates its drawing keeps it at the
 * origin and the brush survives a resting animation unchanged.
 */
internal fun lampBrush(coreColor: Color, glowColor: Color, radius: Float, center: Offset = Offset.Zero): Brush =
    Brush.radialGradient(
        0f to lerp(coreColor, Color.White, LAMP_HOT_WHITENING),
        LAMP_CORE_STOP to coreColor,
        LAMP_WARM_STOP to lerp(coreColor, glowColor, LAMP_WARM_FRACTION),
        1f to glowColor.copy(alpha = 0f),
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

/**
 * The lamp's stops: how far its source whitens, where the solid core colour sits, and where it
 * starts fading into the glow colour.
 */
private const val LAMP_HOT_WHITENING = 0.35f
private const val LAMP_CORE_STOP = 0.3f
private const val LAMP_WARM_STOP = 0.65f
private const val LAMP_WARM_FRACTION = 0.5f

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
