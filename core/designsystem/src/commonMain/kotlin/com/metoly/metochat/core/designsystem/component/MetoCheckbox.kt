package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.launch

/**
 * MetoChat's circular checkbox (see `COMPONENT_RULES.md`, R-COMP-*).
 *
 * Unchecked, it is an empty circle with a 2dp light-grey ring. When [checked], an acrylic
 * ambient glow blooms inside the ring: a translucent, luminous disc (a light-tinted radial
 * gradient with a soft specular highlight, like light caught in frosted acrylic) plus a halo
 * of the same colour spilling just outside the ring. While the glow settles, the check mark
 * draws itself stroke by stroke. Unchecking runs the same choreography in reverse.
 *
 * There is deliberately no Material ripple (no default Material 3 indication): the press
 * feedback is the circle itself. Under the finger the disc shrinks and a soft circular wash
 * fills the inside of the ring; on release it springs back with a pop, growing into the new
 * state. A toggle the checkbox performs itself is also felt with `MetoHaptics.toggled`
 * (R-FB-2); a display-only checkbox plays nothing, because its parent owns that tap.
 *
 * One animated progress value drives the glow, the ring colour and the check mark, and it is
 * read only in the draw / layer phases, so animating never recomposes (R-MOT-4, R-PERF-5).
 * The first composition never animates: a checkbox that is already checked when it scrolls
 * into view is simply shown checked (R-MOT-3).
 *
 * Pass `null` for [onCheckedChange] to render a display-only indicator; the parent then owns
 * the toggle semantics (e.g. a whole row declared `toggleable` with [Role.Checkbox]), exactly
 * like Material 3's checkbox. A non-null [onCheckedChange] makes the checkbox itself
 * toggleable with a [MetoSpacing.touchTarget] touch target around the visual circle.
 *
 * @param checked Whether the box shows the glow and the check mark.
 * @param onCheckedChange Called with the new value on tap, or `null` for a display-only
 *   indicator driven by a parent that owns the click and the semantics.
 * @param enabled Disabled checkboxes do not respond and are drawn muted.
 * @param colors The colour set; override only through [MetoCheckboxDefaults.colors].
 * @param interactionSource Hoist this to observe or drive the press state from outside;
 *   a private one is created when omitted.
 */
@Composable
public fun MetoCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: MetoCheckboxColors = MetoCheckboxDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = motion.fastSpatialSpec<Float>(),
        label = "metoCheckboxProgress",
    )
    val isPressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && onCheckedChange != null) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec<Float>(),
        label = "metoCheckboxPress",
    )
    // One-shot pop on activation (grow past size, then settle), started from the click itself,
    // so keyboard and accessibility activations bounce too, not only touches.
    val clickScope = rememberCoroutineScope()
    val clickPop = remember { Animatable(1f) }
    // The circular wash inside the ring while pressed: the custom replacement for a ripple.
    val pressedWash by animateFloatAsState(
        targetValue = if (isPressed && onCheckedChange != null) 1f else 0f,
        animationSpec = motion.fastEffectsSpec<Float>(),
        label = "metoCheckboxPressedWash",
    )
    Box(
        modifier = modifier
            .then(if (onCheckedChange != null) Modifier.size(MetoSpacing.touchTarget) else Modifier)
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        interactionSource = source,
                        // No Material indication: press feedback is circular (see KDoc).
                        indication = null,
                        onValueChange = { newValue ->
                            haptics.toggled(newValue)
                            clickScope.launch {
                                clickPop.animateTo(CLICK_POP_SCALE, motion.fastSpatialSpec<Float>())
                                clickPop.animateTo(1f, motion.fastSpatialSpec<Float>())
                            }
                            onCheckedChange(newValue)
                        },
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(MetoSpacing.checkboxSize)
                .graphicsLayer {
                    // Animated values are read in the layer phase only (R-PERF-5): the disc
                    // grows into its glow and answers a press, without recomposing.
                    val settled = progress.coerceIn(0f, 1f)
                    val scale = pressScale * clickPop.value * (UNCHECKED_SCALE + (1f - UNCHECKED_SCALE) * settled)
                    scaleX = scale
                    scaleY = scale
                }
                .drawBehind {
                    drawMetoCheckbox(progress = progress, pressedProgress = pressedWash, colors = colors, enabled = enabled)
                },
        )
    }
}

/**
 * How far the check mark has drawn itself for a glow [checkedProgress] of 0..1. The glow
 * blooms first and the mark follows it, so the stroke only starts once the disc is visibly
 * filled; unchecking reverses the mapping. Pure and clamped, so it can be unit-tested
 * without a composition.
 */
internal fun checkMarkProgress(checkedProgress: Float): Float =
    ((checkedProgress - CHECK_MARK_START) / (1f - CHECK_MARK_START)).coerceIn(0f, 1f)

/** Draws the halo, the acrylic disc, the ring and the check mark for one animation frame. */
private fun DrawScope.drawMetoCheckbox(progress: Float, pressedProgress: Float, colors: MetoCheckboxColors, enabled: Boolean) {
    val settled = progress.coerceIn(0f, 1f)
    val radius = size.minDimension / 2f
    val checkedColor = colors.checkedColorFor(enabled)
    if (settled > 0f) {
        drawAmbientGlow(color = checkedColor, radius = radius, progress = settled)
        drawAcrylicFill(color = checkedColor, radius = radius, progress = settled)
    }
    val borderWidth = MetoSpacing.xxs.toPx()
    if (pressedProgress > 0f) {
        // Circular pressed wash, flush with the inside of the ring (never a boxed ripple).
        drawCircle(
            color = checkedColor.copy(alpha = PRESSED_WASH_ALPHA * pressedProgress.coerceIn(0f, 1f)),
            radius = radius - borderWidth,
            center = center,
        )
    }
    // The 2dp ring: its colour follows the glow from light grey to the checked colour.
    drawCircle(
        color = colors.borderColorFor(enabled = enabled, progress = settled),
        radius = radius - borderWidth / 2f,
        style = Stroke(width = borderWidth),
        center = center,
    )
    drawCheckMark(progress = settled, color = colors.checkmarkColorFor(enabled), radius = radius)
}

/** The soft light spilling outside the ring: one radial gradient fading to transparent. */
private fun DrawScope.drawAmbientGlow(color: Color, radius: Float, progress: Float) {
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
private fun DrawScope.drawAcrylicFill(color: Color, radius: Float, progress: Float) {
    val circle = Path().apply {
        addOval(Rect(center = center, radius = radius))
    }
    val lightCenter = center + Offset(-radius * LIGHT_OFFSET_FRACTION, -radius * LIGHT_OFFSET_FRACTION)
    clipPath(circle) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    lerpColor(color, Color.White, LIGHT_TINT_FRACTION),
                    color,
                    lerpColor(color, Color.Black, SHADE_TINT_FRACTION),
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

/** The check mark, drawn as a stroked path that grows along its two segments. */
private fun DrawScope.drawCheckMark(progress: Float, color: Color, radius: Float) {
    val drawn = checkMarkProgress(progress)
    if (drawn <= 0f) return
    val diameter = radius * 2f
    val origin = center - Offset(radius, radius)
    fun point(xFraction: Float, yFraction: Float): Offset =
        Offset(origin.x + xFraction * diameter, origin.y + yFraction * diameter)

    val start = point(CHECK_START_X, CHECK_START_Y)
    val elbow = point(CHECK_ELBOW_X, CHECK_ELBOW_Y)
    val end = point(CHECK_END_X, CHECK_END_Y)
    val path = Path().apply {
        moveTo(start.x, start.y)
        if (drawn <= CHECK_ELBOW_FRACTION) {
            val tip = lerp(start, elbow, drawn / CHECK_ELBOW_FRACTION)
            lineTo(tip.x, tip.y)
        } else {
            lineTo(elbow.x, elbow.y)
            val tip = lerp(elbow, end, (drawn - CHECK_ELBOW_FRACTION) / (1f - CHECK_ELBOW_FRACTION))
            lineTo(tip.x, tip.y)
        }
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = radius * CHECK_STROKE_FRACTION,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

/** The glow reaches this fraction of the animation before the check mark starts drawing. */
private const val CHECK_MARK_START = 0.35f

private const val PRESSED_SCALE = 0.84f
private const val CLICK_POP_SCALE = 1.12f
private const val PRESSED_WASH_ALPHA = 0.16f
private const val UNCHECKED_SCALE = 0.94f

private const val AMBIENT_GLOW_ALPHA = 0.45f
private const val AMBIENT_GLOW_MID_FRACTION = 0.4f

private const val LIGHT_OFFSET_FRACTION = 0.35f
private const val LIGHT_TINT_FRACTION = 0.45f
private const val SHADE_TINT_FRACTION = 0.18f
private const val GRADIENT_RADIUS_FRACTION = 1.8f
private const val SPECULAR_ALPHA = 0.28f
private const val SPECULAR_RADIUS_FRACTION = 0.75f
private const val SPECULAR_OFFSET_FRACTION = 0.55f

/** Check mark geometry, as fractions of the disc diameter (start, elbow, end). */
private const val CHECK_START_X = 0.30f
private const val CHECK_START_Y = 0.54f
private const val CHECK_ELBOW_X = 0.44f
private const val CHECK_ELBOW_Y = 0.68f
private const val CHECK_END_X = 0.72f
private const val CHECK_END_Y = 0.35f

/** Share of the stroke animation spent on the first (downward) segment. */
private const val CHECK_ELBOW_FRACTION = 0.45f

/** Stroke width of the check mark, as a fraction of the disc radius. */
private const val CHECK_STROKE_FRACTION = 0.22f
