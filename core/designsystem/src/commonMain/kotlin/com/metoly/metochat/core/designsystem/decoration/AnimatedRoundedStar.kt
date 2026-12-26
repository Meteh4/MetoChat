@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer

/**
 * A slowly spinning [shape] (the brand [RoundedStarShape] by default) used as a decorative background element.
 *
 * The rotation is read only inside [graphicsLayer], so each animation frame updates the layer's
 * transform without recomposing or re-measuring anything.
 *
 * @param brush Fill of the star (solid color via `SolidColor` or a gradient).
 * @param rotationDurationMillis Duration of one full turn.
 * @param clockwise Spin direction.
 */
@Composable
public fun AnimatedRoundedStar(
    brush: Brush,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedStarShape,
    rotationDurationMillis: Int = DEFAULT_ROTATION_DURATION_MILLIS,
    clockwise: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "roundedStarRotation")
    val rotation = transition.animateFloat(
        initialValue = 0f,
        targetValue = if (clockwise) FULL_TURN_DEGREES else -FULL_TURN_DEGREES,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = rotationDurationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "roundedStarRotationDegrees",
    )
    Spacer(
        modifier = modifier
            .graphicsLayer { rotationZ = rotation.value }
            .background(brush = brush, shape = shape),
    )
}

private const val FULL_TURN_DEGREES = 360f
private const val DEFAULT_ROTATION_DURATION_MILLIS = 60_000
