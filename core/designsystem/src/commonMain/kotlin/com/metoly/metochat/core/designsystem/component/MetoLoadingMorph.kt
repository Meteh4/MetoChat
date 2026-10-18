@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The pure geometry of the loading indicator's morph, kept out of the composable so it can be
 * reasoned about and unit-tested without a composition.
 *
 * The outline is a circle whose radius is modulated by two lobed harmonics:
 *
 * `r(θ) = 1 + firstDepth · cos(firstLobes · θ) + secondDepth · cos(secondLobes · θ)`
 *
 * A shape is therefore described by how many lobes it has and how deeply they cut, and morphing is
 * a **cross-fade between two of them**: the outgoing shape's depth fades out while the incoming
 * one's fades in. Both lobe counts stay whole numbers, so the outline always closes on itself
 * exactly — the seam a fractional lobe count would leave never appears — while the blend in
 * between reads as one organic shape turning into the next.
 *
 * The cycle passes through the brand's eight lobes ([com.metoly.metochat.core.designsystem.decoration.RoundedStarShape]
 * is an eight-lobed star), so the loader is the app's own shape language in motion rather than a
 * generic spinner.
 */

/** One shape in the cycle: [lobes] lobes cut to [depth] of the radius (0 is a plain circle). */
internal data class MetoMorphKeyframe(val lobes: Int, val depth: Float)

/**
 * Deepest cut a lobe makes, as a fraction of the radius. Kept well under a third so the outline
 * stays a single closed curve at every blend: two cross-fading harmonics add up to at most the
 * deeper of them, never to a self-intersecting spike.
 */
internal const val MAX_DEPTH = 0.26f

/**
 * The shapes the indicator cycles through, in order; the last one morphs back into the first. It
 * opens and closes on a circle, so the loop has no visible seam, and visits the brand's eight
 * lobes on the way.
 */
internal val MetoMorphCycle: List<MetoMorphKeyframe> = listOf(
    MetoMorphKeyframe(lobes = 8, depth = 0f),
    MetoMorphKeyframe(lobes = 8, depth = MAX_DEPTH * 0.82f),
    MetoMorphKeyframe(lobes = 4, depth = MAX_DEPTH * 0.64f),
    MetoMorphKeyframe(lobes = 6, depth = MAX_DEPTH),
    MetoMorphKeyframe(lobes = 3, depth = MAX_DEPTH * 0.55f),
)

/** Two harmonics cross-fading: [firstDepth] of [firstLobes] plus [secondDepth] of [secondLobes]. */
internal data class MetoMorphFrame(
    val firstLobes: Int,
    val firstDepth: Float,
    val secondLobes: Int,
    val secondDepth: Float,
)

/**
 * The frame at [progress] through the cycle. [progress] wraps, so 0 and 1 are the same moment and
 * the loop never jumps. Pure and clamped, so it can be unit-tested without a composition.
 */
internal fun morphFrameAt(progress: Float): MetoMorphFrame {
    val count = MetoMorphCycle.size
    val wrapped = progress - floor(progress)
    val scaled = wrapped * count
    val index = scaled.toInt().coerceIn(0, count - 1)
    val blend = morphEase(scaled - index)
    val from = MetoMorphCycle[index]
    val to = MetoMorphCycle[(index + 1) % count]
    return MetoMorphFrame(
        firstLobes = from.lobes,
        firstDepth = from.depth * (1f - blend),
        secondLobes = to.lobes,
        secondDepth = to.depth * blend,
    )
}

/**
 * Ease in and out of each keyframe (smoothstep), so a shape holds for a moment before turning into
 * the next one instead of sliding at a constant rate. Pure and clamped to 0..1.
 */
internal fun morphEase(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/** One full turn of the shape around its own axis, which each morph step spends. */
internal const val TURN_DEGREES = 360f

/**
 * The shape's own-axis turn at [progress] through the cycle: **one full turn per morph step**, so
 * the shape spins as it changes and settles into the next one with a bounce.
 */
internal fun morphTurnAt(progress: Float): Float {
    val count = MetoMorphCycle.size
    val wrapped = progress - floor(progress)
    val scaled = wrapped * count
    val index = scaled.toInt().coerceIn(0, count - 1)
    return (index + turnBounce(scaled - index)) * TURN_DEGREES
}

/**
 * How far through its turn one morph step is at [t] of that step: an underdamped spring's step
 * response, so the shape whips round, overshoots the turn by about a tenth of it, rebounds once and
 * holds — the bounce Material 3's indicator gets from driving its morph at `dampingRatio = 0.6`.
 */
internal fun turnBounce(t: Float): Float = turnSpring(t.coerceIn(0f, 1f)) / TURN_SETTLED

/** The spring's response before the normalisation that lands its end on exactly 1. */
private fun turnSpring(x: Float): Float =
    1f - exp(-TURN_DAMPING * TURN_SPAN * x) * (cos(TURN_WAVE * x) + TURN_DAMPING_RATIO * sin(TURN_WAVE * x))

/** Damping of the turn's spring: Material 3 drives its loading morph at 0.6. */
private const val TURN_DAMPING = 0.6f
private const val TURN_SPAN = 12f
private val TURN_WAVE: Float = sqrt(1f - TURN_DAMPING * TURN_DAMPING) * TURN_SPAN
private val TURN_DAMPING_RATIO: Float = TURN_DAMPING / sqrt(1f - TURN_DAMPING * TURN_DAMPING)
private val TURN_SETTLED: Float = turnSpring(1f)

/** Radius of the outline at [angle] radians, as a multiple of the shape's own base radius. */
internal fun morphRadius(frame: MetoMorphFrame, angle: Float): Float =
    1f + frame.firstDepth * cos(frame.firstLobes * angle) + frame.secondDepth * cos(frame.secondLobes * angle)

/**
 * The largest radius any frame reaches, so every shape of the cycle is scaled by the same amount:
 * each one fits the box, and a shallow shape reads as smaller than a deep one.
 */
internal val MetoMorphNormaliser: Float = 1f + MetoMorphCycle.maxOf { it.depth }

/**
 * Traces [frame] into [path], scaled by [MetoMorphNormaliser] so it fits a box of [radius], around
 * [center]. The path is reused across frames: a morph costs a redraw, never an allocation.
 */
internal fun buildMorphPath(
    path: Path,
    frame: MetoMorphFrame,
    radius: Float,
    center: Offset,
    samples: Int = MORPH_PATH_SAMPLES,
) {
    path.reset()
    val scale = radius / MetoMorphNormaliser
    for (sample in 0..samples) {
        val angle = sample.toFloat() / samples * TWO_PI
        val distance = scale * morphRadius(frame, angle)
        val x = center.x + distance * cos(angle)
        val y = center.y + distance * sin(angle)
        if (sample == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

/**
 * Draws the outer liquid-glass lens that houses the morphing shape: a soft radial refraction wash
 * in [indicatorColor], a diagonal top-lit specular glass sheen, and a luminous glass rim.
 */
internal fun DrawScope.drawGlassLensOverlay(
    indicatorColor: Color,
    borderColor: Color,
    intensity: Float,
) {
    val radius = min(size.width, size.height) / 2f
    drawRadialLight(
        color = indicatorColor,
        radius = radius,
        intensity = intensity * LENS_GLOW_FACTOR,
    )
    drawCircle(
        brush = Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = LENS_SPECULAR_TOP_ALPHA),
                Color.Transparent,
                indicatorColor.copy(alpha = LENS_REFRACTION_BOTTOM_ALPHA),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        radius = radius,
        center = center,
    )
    val strokeWidth = MetoBorder.width.toPx()
    drawCircle(
        brush = Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = LENS_RIM_TOP_ALPHA),
                borderColor.copy(alpha = LENS_RIM_MID_ALPHA),
                indicatorColor.copy(alpha = LENS_RIM_BOTTOM_ALPHA),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        radius = (radius - strokeWidth / 2f).coerceAtLeast(0f),
        center = center,
        style = Stroke(width = strokeWidth),
    )
}

/**
 * Draws one moment of the morph into this scope: a translucent body of [color], the shared radial
 * light and liquid-glass specular sheen clipped inside the shape (R-COMP-21), and a luminous
 * glass-etched edge.
 */
internal fun DrawScope.drawMorphShape(
    path: Path,
    frame: MetoMorphFrame,
    color: Color,
    intensity: Float,
) {
    buildMorphPath(
        path = path,
        frame = frame,
        radius = min(size.width, size.height) / 2f,
        center = center,
    )
    drawPath(path = path, color = color.copy(alpha = BODY_ALPHA))
    clipPath(path) {
        drawRadialLight(color = color, radius = size.minDimension / 2f, intensity = intensity)
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = SHAPE_SPECULAR_ALPHA),
                    Color.Transparent,
                    color.copy(alpha = SHAPE_INNER_TINT_ALPHA),
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
    }
    drawPath(
        path = path,
        color = color.copy(alpha = EDGE_ALPHA),
        style = Stroke(width = MetoBorder.width.toPx()),
    )
}

/** Outline samples per turn; at indicator sizes each step is well under a pixel of arc. */
private const val MORPH_PATH_SAMPLES = 220

/** The body the light sits on, so the shape holds together inside the glass lens. */
private const val BODY_ALPHA = 0.18f

/** The hairline edge: present enough to read as a shape, faint enough to stay light. */
private const val EDGE_ALPHA = 0.68f
private const val SHAPE_SPECULAR_ALPHA = 0.24f
private const val SHAPE_INNER_TINT_ALPHA = 0.14f

private const val LENS_GLOW_FACTOR = 0.42f
private const val LENS_SPECULAR_TOP_ALPHA = 0.22f
private const val LENS_REFRACTION_BOTTOM_ALPHA = 0.10f
private const val LENS_RIM_TOP_ALPHA = 0.48f
private const val LENS_RIM_MID_ALPHA = 0.32f
private const val LENS_RIM_BOTTOM_ALPHA = 0.28f

private const val TWO_PI: Float = 2f * PI.toFloat()
