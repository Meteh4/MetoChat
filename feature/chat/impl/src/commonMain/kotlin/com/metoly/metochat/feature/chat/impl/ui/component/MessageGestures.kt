package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_swipe_hint
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How far a bubble must be dragged to reply, and how far it can go. */
private val ReplyThreshold = 64.dp
private val MaxReplyDrag = 88.dp
private val ReplyIconSize = 32.dp

/** Drag beyond the threshold moves the bubble at this fraction (rubber band). */
private const val OVERDRAG_RESISTANCE = 0.3f

/**
 * Swipe a message towards the end (to the right in left-to-right layouts) to reply to it, as in
 * other messengers. A reply icon fades in behind the bubble; passing [ReplyThreshold] ticks once
 * (haptics), and letting go there calls [onReply]. The bubble always springs back.
 *
 * The offset is read in the layout phase only (`offset {}`, `graphicsLayer {}`), so dragging
 * never recomposes the row (R-PERF-6). Vertical scrolling is unaffected: the drag is horizontal.
 */
@Composable
internal fun SwipeToReply(
    enabled: Boolean,
    onReply: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier, content = content)
        return
    }
    val density = LocalDensity.current
    val threshold = with(density) { ReplyThreshold.toPx() }
    val maxDrag = with(density) { MaxReplyDrag.toPx() }
    val haptics = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val currentOnReply by rememberUpdatedState(onReply)
    // Raw finger travel; the shown offset resists beyond the threshold.
    val travel = remember { floatArrayOf(0f) }

    val dragState = rememberDraggableState { delta ->
        val before = travel[0]
        travel[0] = (before + delta).coerceAtLeast(0f)
        if (before < threshold && travel[0] >= threshold) {
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
        val shown = if (travel[0] <= threshold) travel[0] else threshold + (travel[0] - threshold) * OVERDRAG_RESISTANCE
        scope.launch { offset.snapTo(shown.coerceAtMost(maxDrag)) }
    }

    Box(
        modifier = modifier.draggable(
            state = dragState,
            orientation = Orientation.Horizontal,
            // `offset {}` mirrors in right-to-left layouts, so the drag must too.
            reverseDirection = isRtl,
            onDragStopped = {
                if (travel[0] >= threshold) currentOnReply()
                travel[0] = 0f
                offset.animateTo(0f, settleSpec)
            },
        ),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp)
                .size(ReplyIconSize)
                .graphicsLayer {
                    val progress = (offset.value / threshold).coerceIn(0f, 1f)
                    alpha = progress
                    scaleX = progress
                    scaleY = progress
                },
        ) {
            Icon(
                painter = painterResource(MetoIcons.Reply),
                contentDescription = stringResource(Res.string.chat_reply_swipe_hint),
                modifier = Modifier.padding(6.dp),
            )
        }
        Box(modifier = Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }, content = content)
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

/** Returns when pointer [id] is lifted, cancelled, or moves more than [slop] from [start]. */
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

/** The long-press haptic, shared by the bubble and the chat list. */
@Composable
internal fun rememberLongPressHaptic(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.LongPress) } }
}
