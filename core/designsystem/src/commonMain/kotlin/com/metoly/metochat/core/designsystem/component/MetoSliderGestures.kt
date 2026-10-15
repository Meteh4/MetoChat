package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics

/**
 * The touch of a [MetoSlider]. A tap moves the thumb to the finger; a horizontal drag takes it to
 * the finger and carries it along — the value follows the finger at once while the thumb catches
 * up ([MetoSliderMotion]). The press is held in [interactionSource] for the length of the touch,
 * so the thumb's lens grows and stays while the finger does (R-COMP-17). The gesture claims a
 * pointer only once it has moved horizontally past the touch slop — a vertical scroll or a pager's
 * swipe that starts on the track can still take it — and from then on consumes every move, so
 * nothing under the slider follows a seek. Arriving at either end of the range is felt once
 * (R-FB-2); when the finger lifts, [onFinished] follows the last value.
 *
 * @param onFraction Reports the fraction under the finger; the slider turns it into a value.
 * @param rest The fraction the caller's value is at, where the thumb settles after a release.
 */
internal fun Modifier.metoSliderGestures(
    enabled: Boolean,
    motion: MetoSliderMotion,
    geometry: SliderGeometry,
    interactionSource: MutableInteractionSource,
    onFraction: State<(Float) -> Unit>,
    onFinished: State<() -> Unit>,
    rest: State<Float>,
    haptics: MetoHaptics,
): Modifier = pointerInput(enabled, motion, geometry, interactionSource, haptics) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // The touch is the slider's: a tap detector under it (a viewer toggling its chrome) must not
        // answer it too. A scroll or pager under it still watches for its own slop.
        down.consume()
        val press = PressInteraction.Press(down.position)
        interactionSource.tryEmit(press)
        val width = size.width.toFloat()
        var held = false
        var atEnd = isAtEnd(rest.value)
        var completed = false

        fun take(x: Float) {
            val fraction = geometry.fractionAt(x, width)
            if (held) motion.moveTo(fraction) else motion.hold(fraction)
            held = true
            onFraction.value(fraction)
            val nowAtEnd = isAtEnd(fraction)
            if (nowAtEnd && !atEnd) haptics.thresholdReached()
            atEnd = nowAtEnd
        }

        try {
            // Consuming the slop change claims the pointer: a scroll or pager under the slider
            // sees a consumed change and lets go.
            val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
            completed = if (slop != null) {
                take(slop.position.x)
                horizontalDrag(slop.id) { change ->
                    change.consume()
                    take(change.position.x)
                }
            } else {
                // No horizontal slop: the finger lifted — a tap — or another gesture took the pointer.
                val tap = liftedInside(down.id)
                if (tap != null) {
                    tap.consume()
                    take(tap.position.x)
                }
                tap != null
            }
        } finally {
            // Also disabled, re-keyed or removed mid-touch: the press and the hold are both let go,
            // so the lens and the thumb are never left in a finger's hold.
            val letGo = if (completed) PressInteraction.Release(press) else PressInteraction.Cancel(press)
            interactionSource.tryEmit(letGo)
            if (held) {
                motion.release(rest)
                onFinished.value()
            }
        }
    }
}

/** The change of pointer [id] if it has just lifted, unconsumed, within the slider's bounds — a tap. */
private fun AwaitPointerEventScope.liftedInside(id: PointerId): PointerInputChange? {
    val change = currentEvent.changes.firstOrNull { it.id == id } ?: return null
    val lifted = !change.pressed && !change.isConsumed && !change.isOutOfBounds(size, extendedTouchPadding)
    return if (lifted) change else null
}

/**
 * Keyboard control of a focused [MetoSlider] (a desktop, a TV, an external keyboard): the arrows
 * move the value by a hundredth of the range — left and right along the track, so they mirror
 * right to left — Page Up and Page Down by a tenth, Home and End to the ends ([keyboardTarget]);
 * the change is final when the key is released. Other keys pass on.
 */
internal fun Modifier.metoSliderKeys(
    enabled: Boolean,
    mirrored: Boolean,
    fraction: State<Float>,
    onFraction: State<(Float) -> Unit>,
    onFinished: State<() -> Unit>,
): Modifier = onKeyEvent { event ->
    if (!enabled) return@onKeyEvent false
    val target = keyboardTarget(event.key, fraction.value, mirrored) ?: return@onKeyEvent false
    when (event.type) {
        KeyEventType.KeyDown -> onFraction.value(target)
        KeyEventType.KeyUp -> onFinished.value()
        else -> return@onKeyEvent false
    }
    true
}
