@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntRect
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import kotlin.math.min

/** The bubble shrinks to this fraction of its shorter side before it dissolves. */
private const val RECALL_END_SCALE = 0.16f

/** The smallest the capsule gets, in pixels, so a short bubble does not vanish to a dot. */
private const val RECALL_MIN_END_PX = 18f

/** Where the composer's send button sits from the trailing edge of the chat. */
private val SendButtonInset = MetoSpacing.sm + MetoSpacing.xl

/** …and how far its centre is above the bottom of the composer. */
private val SendButtonLift = MetoSpacing.xl + MetoSpacing.lg

/** The share of the return over which the bubble dissolves into that button. */
private const val RECALL_FADE_START = 0.55f

/**
 * Takes a **cancelled send** back to the composer (P7).
 *
 * A message that is deleted pops: it existed, and it is gone (R-MOT-7). A message that is cancelled
 * while it is still on its way never left, so it does not break — it shrinks and travels back to
 * the composer's send button, which is where the user took it back from. The model the reader
 * holds is "I called it back", and a flight home is what that looks like.
 *
 * The layer is the burst layer's twin: one `Animatable` per return, every pose read in the draw
 * phase (R-MOT-4), root coordinates translated by the layer's own position. The endpoint is the
 * composer's trailing corner — the composer floats over this layer, so the bubble slips underneath
 * it and dissolves there rather than landing on top of the button. With reduce motion on, the
 * bubble dissolves where it stood (R-MOT-8).
 */
@Composable
internal fun MessageRecallLayer(bursts: MessageBursts, modifier: Modifier = Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val recalls = bursts.recalls
    Box(
        modifier
            .clipToBounds()
            .onGloballyPositioned { coordinates -> origin = coordinates.boundsInRoot().topLeft },
    ) {
        if (recalls.isNotEmpty()) {
            val motion = MaterialTheme.motionScheme
            val reduceMotion = rememberMetoReduceMotion()
            val spec = if (reduceMotion) motion.fastEffectsSpec<Float>() else motion.defaultSpatialSpec<Float>()
            val body = MaterialTheme.colorScheme.primaryContainer
            for (recall in recalls) {
                key(recall.id) {
                    val progress = remember { Animatable(0f) }
                    LaunchedEffect(recall.id) {
                        progress.animateTo(1f, spec)
                        bursts.retireRecall(recall.id)
                    }
                    Spacer(
                        Modifier
                            .matchParentSize()
                            .drawBehind {
                                // The send button is the last thing in the composer, at the trailing
                                // edge and its own height above the bottom of the chat.
                                val target = origin + Offset(
                                    size.width - SendButtonInset.toPx(),
                                    size.height - SendButtonLift.toPx(),
                                )
                                translate(-origin.x, -origin.y) {
                                    drawRecall(recall.bounds, target, body, progress.value, reduceMotion)
                                }
                            },
                    )
                }
            }
        }
    }
}

/**
 * The bubble on its way home: its rectangle converges on a capsule at [target], the corner radius
 * stays a pill, and the fill dissolves over the last stretch so it lands as a press of the button
 * rather than as a shape sitting on top of it.
 */
private fun DrawScope.drawRecall(
    bounds: IntRect,
    target: Offset,
    body: Color,
    progress: Float,
    reduceMotion: Boolean,
) {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width < 1f || height < 1f) return
    // Reduce motion: nothing travels, the bubble simply dissolves where it stood.
    val travel = if (reduceMotion) 0f else progress
    val endSize = (min(width, height) * RECALL_END_SCALE).coerceAtLeast(RECALL_MIN_END_PX)
    val left = mix(bounds.left.toFloat(), target.x - endSize / 2f, travel)
    val top = mix(bounds.top.toFloat(), target.y - endSize / 2f, travel)
    val right = mix(bounds.left + width, target.x + endSize / 2f, travel)
    val bottom = mix(bounds.top + height, target.y + endSize / 2f, travel)
    val size = Size(right - left, bottom - top)
    if (size.width <= 0f || size.height <= 0f) return
    val alpha = if (progress <= RECALL_FADE_START) {
        1f
    } else {
        (1f - (progress - RECALL_FADE_START) / (1f - RECALL_FADE_START)).coerceIn(0f, 1f)
    }
    drawRoundRect(
        color = body,
        topLeft = Offset(left, top),
        size = size,
        cornerRadius = CornerRadius(size.height / 2f),
        alpha = alpha,
    )
}

private fun mix(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction
