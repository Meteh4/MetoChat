package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import kotlin.math.abs

/** Callbacks and current rest state read by [MetoRangeSlider]'s pointer and keyboard modifiers. */
@Stable
internal class RangeSliderGestureCallbacks(
    val restStart: State<Float>,
    val restEnd: State<Float>,
    val restPlayhead: State<Float>,
    val minSpan: State<Float>,
    val hasPlayhead: Boolean,
    val startSource: MutableInteractionSource,
    val endSource: MutableInteractionSource,
    val playheadSource: MutableInteractionSource,
    val onRangeFraction: State<(ClosedFloatingPointRange<Float>) -> Unit>,
    val onPlayheadFraction: State<((Float) -> Unit)?>,
    val onActiveThumb: State<((MetoRangeActiveThumb?) -> Unit)?>,
    val onFinished: State<() -> Unit>,
)

@Composable
internal fun rememberRangeGestureCallbacks(
    value: ClosedFloatingPointRange<Float>,
    valueRange: ClosedFloatingPointRange<Float>,
    restStart: State<Float>,
    restEnd: State<Float>,
    restPlayhead: State<Float>,
    restMinSpan: State<Float>,
    hasPlayhead: Boolean,
    startSource: MutableInteractionSource,
    endSource: MutableInteractionSource,
    playheadSource: MutableInteractionSource,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onPlayheadChange: ((Float) -> Unit)?,
    onActiveThumbChange: ((MetoRangeActiveThumb?) -> Unit)?,
    onValueChangeFinished: (() -> Unit)?,
): RangeSliderGestureCallbacks {
    val reportRange = rememberUpdatedState<(ClosedFloatingPointRange<Float>) -> Unit> { chosen ->
        val nextStart = valueOf(chosen.start, valueRange)
        val nextEnd = valueOf(chosen.endInclusive, valueRange).coerceAtLeast(nextStart)
        if (nextStart != value.start || nextEnd != value.endInclusive) onValueChange(nextStart..nextEnd)
    }
    val reportPlayhead = rememberUpdatedState(onPlayheadChange)
    val reportActiveThumb = rememberUpdatedState(onActiveThumbChange)
    val reportFinished = rememberUpdatedState<() -> Unit> { onValueChangeFinished?.invoke() }
    return remember(startSource, endSource, playheadSource, hasPlayhead) {
        RangeSliderGestureCallbacks(
            restStart, restEnd, restPlayhead, restMinSpan, hasPlayhead,
            startSource, endSource, playheadSource,
            reportRange, reportPlayhead, reportActiveThumb, reportFinished,
        )
    }
}

internal fun stepBoundSemantics(
    isStart: Boolean,
    delta: Float,
    minSpan: Float,
    callbacks: RangeSliderGestureCallbacks,
): Boolean {
    val start = callbacks.restStart.value
    val end = callbacks.restEnd.value
    val next = if (isStart) {
        val (clamped, _) = clampRangeStart(start + delta, end, minSpan)
        if (clamped == start) return false else clamped..end
    } else {
        val (clamped, _) = clampRangeEnd(end + delta, start, minSpan)
        if (clamped == end) return false else start..clamped
    }
    callbacks.onRangeFraction.value(next)
    callbacks.onFinished.value()
    return true
}

internal fun Modifier.metoRangeSliderGestures(
    enabled: Boolean,
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    callbacks: RangeSliderGestureCallbacks,
    haptics: MetoHaptics,
): Modifier {
    if (!enabled) return this
    return pointerInput(motion, geometry, callbacks) {
        val slop = viewConfiguration.touchSlop
        val holdMillis = viewConfiguration.longPressTimeoutMillis
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val width = size.width.toFloat().coerceAtLeast(1f)
            val initialGrip = pickRangeGrip(
                down.position.x, width, motion.startFraction, motion.endFraction, geometry, callbacks.hasPlayhead,
            ) ?: return@awaitEachGesture

            val press = PressInteraction.Press(down.position)
            val primarySource = sourceForGrip(initialGrip, callbacks)
            primarySource.tryEmit(press)

            val claim = awaitRangeSliderClaim(down.id, slop, holdMillis)
            if (claim.aborted) {
                primarySource.tryEmit(PressInteraction.Cancel(press))
                return@awaitEachGesture
            }

            val canSlideWindow = initialGrip == MetoRangeActiveThumb.Playhead &&
                claim.heldWithoutMoving &&
                (callbacks.restEnd.value - callbacks.restStart.value) < WHOLE_WINDOW_THRESHOLD
            val activeGrip = if (canSlideWindow) MetoRangeActiveThumb.Window else initialGrip
            if (activeGrip == MetoRangeActiveThumb.Window) {
                callbacks.startSource.tryEmit(press)
                callbacks.endSource.tryEmit(press)
            }

            haptics.selectionChanged()
            callbacks.onActiveThumb.value?.invoke(activeGrip)

            if (claim.change != null) {
                val downSpan = (callbacks.restEnd.value - callbacks.restStart.value).coerceAtLeast(callbacks.minSpan.value)
                val dragged = dragRangeGrip(
                    down.id, claim.change, activeGrip, down.position.x, callbacks.restStart.value,
                    downSpan, width, motion, geometry, callbacks, haptics,
                )
                releaseGripSources(activeGrip, press, dragged, callbacks)
                motion.releaseThumb(activeGrip, callbacks.restStart, callbacks.restEnd, callbacks.restPlayhead)
            } else {
                handleTapOnRange(activeGrip, down.position.x, width, geometry, callbacks)
                releaseGripSources(activeGrip, press, completed = true, callbacks)
            }
            callbacks.onActiveThumb.value?.invoke(null)
            callbacks.onFinished.value()
        }
    }
}

private fun sourceForGrip(grip: MetoRangeActiveThumb, cb: RangeSliderGestureCallbacks): MutableInteractionSource =
    when (grip) {
        MetoRangeActiveThumb.Start -> cb.startSource
        MetoRangeActiveThumb.End -> cb.endSource
        MetoRangeActiveThumb.Playhead, MetoRangeActiveThumb.Window -> cb.playheadSource
    }

private fun releaseGripSources(
    grip: MetoRangeActiveThumb,
    press: PressInteraction.Press,
    completed: Boolean,
    callbacks: RangeSliderGestureCallbacks,
) {
    val endEvent = if (completed) PressInteraction.Release(press) else PressInteraction.Cancel(press)
    when (grip) {
        MetoRangeActiveThumb.Start -> callbacks.startSource.tryEmit(endEvent)
        MetoRangeActiveThumb.End -> callbacks.endSource.tryEmit(endEvent)
        MetoRangeActiveThumb.Playhead -> callbacks.playheadSource.tryEmit(endEvent)
        MetoRangeActiveThumb.Window -> {
            callbacks.playheadSource.tryEmit(endEvent)
            callbacks.startSource.tryEmit(endEvent)
            callbacks.endSource.tryEmit(endEvent)
        }
    }
}

private fun handleTapOnRange(
    grip: MetoRangeActiveThumb,
    pointerX: Float,
    width: Float,
    geometry: RangeSliderGeometry,
    callbacks: RangeSliderGestureCallbacks,
) {
    val fraction = geometry.fractionAt(pointerX, width)
    when (grip) {
        MetoRangeActiveThumb.Playhead -> {
            val clamped = fraction.coerceIn(callbacks.restStart.value, callbacks.restEnd.value)
            callbacks.onPlayheadFraction.value?.invoke(clamped)
        }
        MetoRangeActiveThumb.Start -> {
            val (nextStart, _) = clampRangeStart(fraction, callbacks.restEnd.value, callbacks.minSpan.value)
            callbacks.onRangeFraction.value(nextStart..callbacks.restEnd.value)
        }
        MetoRangeActiveThumb.End -> {
            val (nextEnd, _) = clampRangeEnd(fraction, callbacks.restStart.value, callbacks.minSpan.value)
            callbacks.onRangeFraction.value(callbacks.restStart.value..nextEnd)
        }
        MetoRangeActiveThumb.Window -> Unit
    }
}

private class RangeSliderClaim(val change: PointerInputChange?, val aborted: Boolean, val heldWithoutMoving: Boolean)

private suspend fun AwaitPointerEventScope.awaitRangeSliderClaim(
    pointerId: PointerId,
    slop: Float,
    holdMillis: Long,
): RangeSliderClaim {
    var moved = Offset.Zero
    var held = false
    while (true) {
        val event = if (held) awaitPointerEvent() else withTimeoutOrNull(holdMillis) { awaitPointerEvent() }
        if (event == null) {
            held = true
            continue
        }
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return RangeSliderClaim(null, true, held)
        if (!change.pressed) {
            change.consume()
            return RangeSliderClaim(null, aborted = false, held)
        }
        if (held) {
            change.consume()
            return RangeSliderClaim(change, aborted = false, heldWithoutMoving = true)
        }
        moved += change.positionChange()
        if (abs(moved.x) > slop) {
            change.consume()
            return RangeSliderClaim(change, aborted = false, heldWithoutMoving = false)
        }
        if (abs(moved.y) > slop || change.isConsumed) return RangeSliderClaim(null, aborted = true, false)
    }
}

private suspend fun AwaitPointerEventScope.dragRangeGrip(
    pointerId: PointerId,
    firstChange: PointerInputChange,
    grip: MetoRangeActiveThumb,
    downX: Float,
    downStart: Float,
    downSpan: Float,
    width: Float,
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    callbacks: RangeSliderGestureCallbacks,
    haptics: MetoHaptics,
): Boolean {
    var atBound = stepGripAt(
        firstChange.position.x, grip, isFirstStep = true, downX, downStart, downSpan, width,
        atBound = false, motion, geometry, callbacks, haptics,
    )
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return false
        if (!change.pressed) {
            change.consume()
            return true
        }
        if (change.positionChange() != Offset.Zero) {
            change.consume()
            atBound = stepGripAt(
                change.position.x, grip, isFirstStep = false, downX, downStart, downSpan, width,
                atBound = atBound, motion, geometry, callbacks, haptics,
            )
        }
    }
}

private fun stepGripAt(
    pointerX: Float,
    grip: MetoRangeActiveThumb,
    isFirstStep: Boolean,
    downX: Float,
    downStart: Float,
    downSpan: Float,
    width: Float,
    atBound: Boolean,
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    callbacks: RangeSliderGestureCallbacks,
    haptics: MetoHaptics,
): Boolean {
    val raw = geometry.fractionAt(pointerX, width)
    var nextStart = callbacks.restStart.value
    var nextEnd = callbacks.restEnd.value
    var nextPlayhead = callbacks.restPlayhead.value
    var bounded = false
    when (grip) {
        MetoRangeActiveThumb.Start -> {
            val (clamped, hitBound) = clampRangeStart(raw, nextEnd, callbacks.minSpan.value)
            nextStart = clamped
            nextPlayhead = clamped
            bounded = hitBound
            callbacks.onRangeFraction.value(nextStart..nextEnd)
            callbacks.onPlayheadFraction.value?.invoke(nextStart)
        }
        MetoRangeActiveThumb.End -> {
            val (clamped, hitBound) = clampRangeEnd(raw, nextStart, callbacks.minSpan.value)
            nextEnd = clamped
            nextPlayhead = clamped
            bounded = hitBound
            callbacks.onRangeFraction.value(nextStart..nextEnd)
            callbacks.onPlayheadFraction.value?.invoke(nextEnd)
        }
        MetoRangeActiveThumb.Playhead -> {
            nextPlayhead = raw.coerceIn(nextStart, nextEnd)
            bounded = raw <= nextStart || raw >= nextEnd
            callbacks.onPlayheadFraction.value?.invoke(nextPlayhead)
        }
        MetoRangeActiveThumb.Window -> {
            val delta = raw - geometry.fractionAt(downX, width)
            val (shifted, hitBound) = shiftRangeWindow(downStart + delta, downSpan)
            nextStart = shifted.start
            nextEnd = shifted.endInclusive
            nextPlayhead = nextStart
            bounded = hitBound
            callbacks.onRangeFraction.value(shifted)
            callbacks.onPlayheadFraction.value?.invoke(nextStart)
        }
    }
    if (isFirstStep) {
        motion.holdThumb(grip, nextStart, nextEnd, nextPlayhead)
    } else {
        motion.moveThumbTo(grip, nextStart, nextEnd, nextPlayhead)
    }
    if (bounded && !atBound) haptics.selectionChanged()
    return bounded
}

internal fun Modifier.metoRangeSliderKeys(
    enabled: Boolean,
    mirrored: Boolean,
    isStartFocused: State<Boolean>,
    onToggleFocusedThumb: () -> Unit,
    callbacks: RangeSliderGestureCallbacks,
): Modifier = onKeyEvent { event ->
    if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
    if (event.key == Key.Tab) {
        onToggleFocusedThumb()
        return@onKeyEvent true
    }
    val next = rangeKeyboardTarget(
        event.key, callbacks.restStart.value, callbacks.restEnd.value,
        callbacks.minSpan.value, isStartFocused.value, mirrored,
    ) ?: return@onKeyEvent false
    if (next.start != callbacks.restStart.value || next.endInclusive != callbacks.restEnd.value) {
        callbacks.onRangeFraction.value(next)
        callbacks.onPlayheadFraction.value?.invoke(if (isStartFocused.value) next.start else next.endInclusive)
        callbacks.onFinished.value()
    }
    true
}

private const val WHOLE_WINDOW_THRESHOLD = 0.98f
