@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/** How far a bubble must be dragged to reply, and how far it can go. */
private val ReplyThreshold = MetoSpacing.touchTarget
private val MaxReplyDrag = MetoSpacing.touchTarget + MetoSpacing.lg
private val ReplyIconSize = MetoSpacing.xxl

/** Drag beyond the threshold moves the bubble at this fraction (rubber band). */
private const val OVERDRAG_RESISTANCE = 0.3f

/**
 * Swipe a message towards the layout end to reply: horizontal touch slop leaves vertical movement
 * to the chat list, while the bubble gets a bounded rubber-band offset. Crossing [ReplyThreshold]
 * gives one haptic tick; releasing past it invokes [onReply], while cancellation only springs home.
 *
 * Importantly, [BubbleSwipeLayout] and [content] occupy one invariant Composable call site
 * regardless of [enabled], so toggling multi-selection mode or confirming an outgoing message's
 * server id NEVER disposes or recreates child state, image painters, or preview cards (R-MOT-3).
 */
@Composable
internal fun SwipeToReply(
    enabled: Boolean,
    onReply: () -> Unit,
    modifier: Modifier = Modifier,
    bubbleAlignment: Alignment = Alignment.CenterStart,
    maxBubbleWidthFraction: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val threshold = with(density) { ReplyThreshold.toPx() }
    val maxDrag = with(density) { MaxReplyDrag.toPx() }
    val maxTravel = threshold + (maxDrag - threshold) / OVERDRAG_RESISTANCE
    val haptics = rememberMetoHaptics()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val returnOffset = remember { Animatable(0f) }
    val settleJob = remember { ReplySettleJob() }
    val dragProgress = remember { SwipeReplyProgress() }
    val dragTravel = remember { mutableFloatStateOf(0f) }
    val dragOrigin = remember { mutableFloatStateOf(0f) }
    val isDragging = remember { mutableStateOf(false) }
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val currentSettleSpec = rememberUpdatedState(settleSpec)
    val currentHaptics = rememberUpdatedState(haptics)
    val currentOnReply = rememberUpdatedState(onReply)

    fun currentVisualOffset(): Float = if (isDragging.value) {
        val distance = dragTravel.floatValue
        val visualDistance = if (distance < 0f) {
            distance
        } else {
            resistedReplyOffset(distance, threshold, maxDrag)
        }
        (dragOrigin.floatValue + visualDistance).coerceIn(0f, maxDrag)
    } else {
        returnOffset.value.coerceIn(0f, maxDrag)
    }

    fun beginDrag() {
        settleJob.job?.cancel()
        val currentOffset = currentVisualOffset()
        dragOrigin.floatValue = currentOffset
        dragProgress.begin(minimumDistancePx = -currentOffset)
        dragTravel.floatValue = 0f
        isDragging.value = true
    }

    fun settleToRest() {
        val settleFrom = currentVisualOffset()
        settleJob.job?.cancel()
        settleJob.job = scope.launch {
            returnOffset.snapTo(settleFrom)
            isDragging.value = false
            dragOrigin.floatValue = 0f
            dragTravel.floatValue = 0f
            returnOffset.animateTo(0f, currentSettleSpec.value)
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled && (isDragging.value || returnOffset.value != 0f)) {
            settleToRest()
        }
    }

    val gestureModifier = if (enabled) {
        modifier.pointerInput(isRtl, threshold, maxTravel) {
            detectHorizontalDragGestures(
                onDragStart = { _ -> beginDrag() },
                onDragEnd = {
                    if (dragProgress.shouldReply(threshold)) currentOnReply.value()
                    settleToRest()
                },
                onDragCancel = { settleToRest() },
            ) { change, dragAmount ->
                change.consume()
                val towardEndDelta = towardLayoutEndDelta(dragAmount, isRtl)
                val crossedThreshold = dragProgress.dragBy(towardEndDelta, threshold, maxTravel)
                dragTravel.floatValue = dragProgress.distancePx
                if (crossedThreshold) currentHaptics.value.thresholdReached()
            }
        }
    } else {
        modifier
    }

    BubbleSwipeLayout(
        modifier = gestureModifier,
        bubbleAlignment = bubbleAlignment,
        maxBubbleWidthFraction = maxBubbleWidthFraction,
        indicator = if (enabled) {
            {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = MetoSpacing.xs)
                        .size(ReplyIconSize)
                        .graphicsLayer {
                            val progress = (currentVisualOffset() / threshold).coerceIn(0f, 1f)
                            alpha = progress
                            scaleX = progress
                            scaleY = progress
                        },
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Reply),
                        contentDescription = null,
                        modifier = Modifier.padding(MetoSpacing.xs + MetoSpacing.xxs),
                    )
                }
            }
        } else {
            null
        },
        content = {
            Box(
                modifier = Modifier.graphicsLayer { translationX = currentVisualOffset() },
                content = content,
            )
        },
    )
}

@Composable
private fun BubbleSwipeLayout(
    modifier: Modifier,
    bubbleAlignment: Alignment,
    maxBubbleWidthFraction: Float,
    indicator: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            Box {
                indicator?.invoke(this)
                content()
            }
        },
    ) { measurables, constraints ->
        val maxBubbleWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth * maxBubbleWidthFraction).roundToInt().coerceIn(0, constraints.maxWidth)
        } else {
            constraints.maxWidth
        }
        val anchor = measurables.single().measure(
            constraints.copy(minWidth = 0, maxWidth = maxBubbleWidth, minHeight = 0),
        )
        val layoutWidth = anchor.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val layoutHeight = anchor.height.coerceIn(constraints.minHeight, constraints.maxHeight)
        val position = bubbleAlignment.align(
            size = IntSize(anchor.width, anchor.height),
            space = IntSize(layoutWidth, layoutHeight),
            layoutDirection = layoutDirection,
        )
        layout(layoutWidth, layoutHeight) {
            anchor.place(position.x, position.y)
        }
    }
}

/** Tracks one gesture so the threshold haptic is emitted only once before the pointer lifts. */
internal class SwipeReplyProgress {
    var distancePx: Float = 0f
        private set
    private var minimumDistancePx = 0f
    private var thresholdWasReached = false

    fun begin(minimumDistancePx: Float = 0f) {
        distancePx = 0f
        this.minimumDistancePx = minimumDistancePx.coerceAtMost(0f)
        thresholdWasReached = false
    }

    /** Returns true only on the first crossing of [thresholdPx] in this gesture. */
    fun dragBy(deltaPx: Float, thresholdPx: Float, maxTravelPx: Float): Boolean {
        val previous = distancePx
        distancePx = (distancePx + deltaPx).coerceIn(minimumDistancePx, maxTravelPx)
        if (!thresholdWasReached && previous < thresholdPx && distancePx >= thresholdPx) {
            thresholdWasReached = true
            return true
        }
        return false
    }

    fun shouldReply(thresholdPx: Float): Boolean = distancePx >= thresholdPx
}

/** Holds the cancellable return animation while a user may immediately begin another drag. */
private class ReplySettleJob {
    var job: Job? = null
}

internal fun towardLayoutEndDelta(deltaPx: Float, isRtl: Boolean): Float = if (isRtl) -deltaPx else deltaPx

internal fun resistedReplyOffset(distancePx: Float, thresholdPx: Float, maxOffsetPx: Float): Float {
    val distance = distancePx.coerceAtLeast(0f)
    return if (distance <= thresholdPx) {
        distance
    } else {
        (thresholdPx + (distance - thresholdPx) * OVERDRAG_RESISTANCE).coerceAtMost(maxOffsetPx)
    }
}

/**
 * Calls [onLongPress] when the pointer stays down on the element (or any child, including
 * clickable photos and documents) for the long-press timeout without moving. The events are
 * observed in the [PointerEventPass.Initial] pass, before the children see them; after a long
 * press the rest of the gesture is consumed, so the child does not also get a click.
 */
internal fun Modifier.longPressAnywhere(enabled: Boolean, onLongPress: () -> Unit): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(onLongPress) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val isLongPress = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    awaitReleaseOrMove(down.id, down.position, viewConfiguration.touchSlop)
                    false
                } ?: true
                if (isLongPress) {
                    onLongPress()
                    consumeUntilReleased()
                }
            }
        }
    }

/** Returns when pointer [id] is lifted, canceled, or moves more than [slop] from [start]. */
private suspend fun AwaitPointerEventScope.awaitReleaseOrMove(
    id: PointerId,
    start: Offset,
    slop: Float,
) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == id } ?: return
        if (!change.pressed || (change.position - start).getDistance() > slop) return
    }
}

private suspend fun AwaitPointerEventScope.consumeUntilReleased() {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
        if (event.changes.none { it.pressed }) return
    }
}
