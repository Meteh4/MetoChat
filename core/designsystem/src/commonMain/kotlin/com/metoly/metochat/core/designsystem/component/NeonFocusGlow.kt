@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Animated 0..1 glow strength that follows the focus state of [interactionSource]. */
@Composable
internal fun rememberFocusGlowStrength(interactionSource: InteractionSource): State<Float> {
    val focused = interactionSource.collectIsFocusedAsState().value
    return animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = GLOW_ANIMATION_MILLIS),
        label = "neonFocusGlow",
    )
}

/**
 * Draws a soft neon glow *outside* the [shape] outline (the inside stays untouched, so it also
 * works on transparent / outlined containers).
 *
 * [strength] is only read in the draw phase: animating it redraws without recomposing.
 *
 * @param topInset Space at the top of the modified element that is not part of the outlined
 *   container (e.g. the label cut-out padding of an outlined text field).
 */
internal fun Modifier.neonGlow(
    shape: Shape,
    color: Color,
    strength: () -> Float,
    topInset: Dp = 0.dp,
    glowRadius: Dp = DEFAULT_GLOW_RADIUS,
): Modifier = drawWithCache {
    val inset = topInset.toPx()
    val outlineSize = Size(size.width, (size.height - inset).coerceAtLeast(0f))
    val outlinePath = Path().apply {
        addOutline(shape.createOutline(outlineSize, layoutDirection, this@drawWithCache))
        translate(Offset(0f, inset))
    }
    val radius = glowRadius.toPx()
    onDrawBehind {
        val currentStrength = strength()
        if (currentStrength <= 0f || outlineSize.height <= 0f) return@onDrawBehind
        clipPath(outlinePath, clipOp = ClipOp.Difference) {
            // Wide, faint strokes first, then narrower ones: overlapping layers fade out smoothly
            // from the outline to `radius`.
            for (layer in 0 until GLOW_LAYERS) {
                val reach = 1f - layer.toFloat() / GLOW_LAYERS
                drawPath(
                    path = outlinePath,
                    color = color,
                    alpha = currentStrength * LAYER_ALPHA,
                    style = Stroke(width = radius * 2f * reach),
                )
            }
        }
    }
}

private const val GLOW_LAYERS = 8
private const val LAYER_ALPHA = 0.08f
private const val GLOW_ANIMATION_MILLIS = 220
private val DEFAULT_GLOW_RADIUS = 10.dp

/**
 * Glow modifier shared by the Meto outlined text fields: primary (or error) neon that fades in
 * while the field is focused.
 */
@Composable
internal fun rememberFieldGlowModifier(
    interactionSource: InteractionSource,
    shape: Shape,
    isError: Boolean,
): Modifier {
    val strength = rememberFocusGlowStrength(interactionSource)
    val colors = MaterialTheme.colorScheme
    val color = if (isError) colors.error else colors.primary
    val topInset = outlinedLabelTopInset()
    return Modifier.neonGlow(shape = shape, color = color, strength = { strength.value }, topInset = topInset)
}
