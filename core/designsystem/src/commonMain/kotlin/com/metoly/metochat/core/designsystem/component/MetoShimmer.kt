@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape

private const val SHIMMER_DURATION_MILLIS = 1_100

/**
 * Loading placeholder block with a sweeping highlight. Size and shape it like the content it
 * stands in for. The animation is read only while drawing, so it never recomposes.
 */
@Composable
public fun MetoShimmer(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
) {
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerHighest
    val highlight = colors.surfaceContainerLow
    val progress = rememberInfiniteTransition(label = "Shimmer").animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(SHIMMER_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "ShimmerProgress",
    )
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val x = size.width * progress.value
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(base, highlight, base),
                        start = Offset(x - size.width / 2, 0f),
                        end = Offset(x + size.width / 2, size.height),
                    ),
                )
            },
    )
}
