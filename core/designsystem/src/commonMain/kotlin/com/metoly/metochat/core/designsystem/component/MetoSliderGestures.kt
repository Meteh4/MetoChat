@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
 * pointer once it has moved horizontally past the touch slop, so a vertical scroll or a pager's
 * swipe that starts on the track can still take it. It also claims a pointer once it has stayed
 * for a long press without moving; the thumb then comes to the resting finger and follows it
 * whichever way it moves from there. From the claim on every move is consumed, so nothing
 * under the slider follows a seek. Arriving at either end of the range is felt once (R-FB-2);
 * when the finger lifts, [onFinished] follows the last value.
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
            completed = follow(down) { x -> take(x) }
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

/**
 * Claims the pointer of [down] and follows it, giving [take] every x the finger chooses: the
 * horizontal slop's, then every move's. A finger that stays put for a long press is claimed where
 * it is; a lift without either is a tap. Consuming the slop change claims the pointer — a scroll
 * or pager under the slider sees a consumed change and yields — and the timeout leaves [lost]
 * false, which tells a claim by stillness from a pointer lifted or taken. Returns whether the
 * touch ended with a lift rather than being taken by another gesture or canceled.
 */
private suspend fun AwaitPointerEventScope.follow(down: PointerInputChange, take: (Float) -> Unit): Boolean {
    var lost = false
    val slop = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
            .also { lost = it == null }
    }
    return when {
        slop != null -> {
            take(slop.position.x)
            horizontalDrag(slop.id) { change ->
                change.consume()
                take(change.position.x)
            }
        }
        !lost -> {
            take(positionOf(down).x)
            drag(down.id) { change ->
                change.consume()
                take(change.position.x)
            }
        }
        else -> {
            // No horizontal slop: the finger lifted — a tap — or another gesture took the pointer.
            val tap = liftedInside(down.id)
            if (tap != null) {
                tap.consume()
                take(tap.position.x)
            }
            tap != null
        }
    }
}

/** The change of pointer [id] if it has just lifted, unconsumed, within the slider's bounds — a tap. */
private fun AwaitPointerEventScope.liftedInside(id: PointerId): PointerInputChange? {
    val change = currentEvent.changes.firstOrNull { it.id == id } ?: return null
    val lifted = !change.pressed && !change.isConsumed && !change.isOutOfBounds(size, extendedTouchPadding)
    return if (lifted) change else null
}

/** Where the pointer of [down] is now, as of the last event. */
private fun AwaitPointerEventScope.positionOf(down: PointerInputChange): Offset =
    currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: down.position

/**
 * Keyboard control of a focused [MetoSlider] (a desktop, a TV, an external keyboard). The arrows
 * move the value by a hundredth of the range — left and right along the track, so they mirror
 * right to left — while Page Up and Page Down move by a tenth, and Home and End jump to the ends
 * ([keyboardTarget]). The change is final when the key is released. Other keys pass on.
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
