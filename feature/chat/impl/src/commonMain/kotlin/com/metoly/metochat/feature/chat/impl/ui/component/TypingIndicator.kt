@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_typing_indicator_description
import org.jetbrains.compose.resources.stringResource

private const val DOT_COUNT = 3
private const val BOUNCE_MILLIS = 450
private const val DOT_DELAY_MILLIS = 150
private const val MIN_DOT_ALPHA = 0.3f
private val DotSize = MetoSpacing.sm
private val BounceHeight = MetoSpacing.xs
private val IndicatorShape = RoundedCornerShape(
    topStart = MetoSpacing.xl,
    topEnd = MetoSpacing.xl,
    bottomEnd = MetoSpacing.xl,
    bottomStart = MetoSpacing.xs,
)

/**
 * Three bouncing dots in a peer bubble. The animation is read in the draw / layer phase only,
 * so it never recomposes (R-PERF-5).
 *
 * This is the chat's only perpetual animation, which is exactly the case WCAG 2.2.2 asks to be
 * stoppable: under reduce motion the dots are drawn at rest instead of blinking (R-MOT-8). The
 * dots already stop when the row leaves composition — a chat that is not open has nothing to
 * animate — so no second switch is needed.
 */
@Composable
internal fun TypingIndicator(modifier: Modifier = Modifier) {
    val description = stringResource(Res.string.chat_typing_indicator_description)
    val reduceMotion = rememberMetoReduceMotion()
    // A null phase is a dot at rest: nothing to read in the layer phase, so it never recomposes
    // and the dot is simply drawn fully lit where it belongs.
    val phases: List<State<Float>?> = if (reduceMotion) {
        List(DOT_COUNT) { null }
    } else {
        val transition = rememberInfiniteTransition(label = "Typing")
        List(DOT_COUNT) { index ->
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = BOUNCE_MILLIS, delayMillis = index * DOT_DELAY_MILLIS),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "TypingDot$index",
            )
        }
    }
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant

    Box(modifier = modifier.fillMaxWidth().padding(top = MetoSpacing.sm)) {
        Surface(
            shape = IndicatorShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md),
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                phases.forEach { phase ->
                    Box(
                        modifier = Modifier
                            .size(DotSize)
                            .graphicsLayer {
                                if (phase == null) return@graphicsLayer
                                translationY = -BounceHeight.toPx() * phase.value
                                alpha = MIN_DOT_ALPHA + (1f - MIN_DOT_ALPHA) * phase.value
                            }
                            .drawBehind { drawCircle(dotColor) },
                    )
                }
            }
        }
    }
}
