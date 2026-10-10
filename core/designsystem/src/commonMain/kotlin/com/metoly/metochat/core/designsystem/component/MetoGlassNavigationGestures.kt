package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalViewConfiguration
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Touch handling of a [MetoGlassNavigationBar]: one gesture owner for the whole bar.
 *
 * - A tap selects the tab under the finger (also the current one, which scrolls it to the top).
 * - A drag moves the lens with the finger, keeping the point it grabbed under it. The tab the
 *   lens covers is selected as it changes, with a selection haptic, and the lens springs onto the
 *   nearest tab when the finger lifts, carrying its release velocity.
 * - A touch inside the lens lights it up and swells it while it lasts.
 * - Any touch on the bar emits a press on [touch], which the bar uses to swell itself.
 *
 * Only the lens and the bar's glass are touched here; the tab items have no pointer input of their
 * own, which keeps taps and drags from competing.
 */
internal fun Modifier.metoNavigationGestures(
    lens: MetoLensState,
    itemCount: Int,
    selectedIndex: State<Int>,
    onSelect: State<(Int) -> Unit>,
    haptics: MetoHaptics,
    touch: MutableInteractionSource,
): Modifier = pointerInput(lens, itemCount, haptics, touch) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val cell = lens.cellPx
        if (cell <= 0f) return@awaitEachGesture
        // Any touch on the bar presses the bar itself, so the whole bar answers the finger.
        val touchPress = PressInteraction.Press(down.position)
        touch.tryEmit(touchPress)
        val lastIndex = itemCount - 1
        val halfLens = (cell - 2f * lens.insetPx) / 2f
        val touchSlop = viewConfiguration.touchSlop

        lens.cancelSettle()
        val lensCenter = (lens.position + 0.5f) * cell
        val insideLens = abs(down.position.x - lensCenter) <= halfLens
        // Where the finger holds the lens, relative to its centre. Constant while dragging, so the
        // lens follows the finger without jumping.
        var grab = if (insideLens) down.position.x - lensCenter else 0f
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        if (insideLens) {
            lens.press(Offset(halfLens + grab, down.position.y - lens.insetYPx))
        }

        var dragging = false
        var lastSelection = selectedIndex.value
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            tracker.addPosition(change.uptimeMillis, change.position)

            if (!dragging && (change.position - down.position).getDistance() > touchSlop) {
                dragging = true
                if (!insideLens) {
                    // A drag that started off the lens takes it under the finger's centre.
                    grab = 0f
                    lens.press(Offset(halfLens, change.position.y - lens.insetYPx))
                }
                lens.beginDrag()
            }
            if (dragging) {
                change.consume()
                val centre = change.position.x - grab
                val position = (centre / cell - 0.5f).coerceIn(0f, lastIndex.toFloat())
                lens.dragTo(position, tracker.calculateVelocity().x / cell)
                val nearest = position.roundToInt().coerceIn(0, lastIndex)
                if (nearest != lastSelection) {
                    lastSelection = nearest
                    haptics.selectionChanged()
                    onSelect.value(nearest)
                }
            }
        }

        lens.release()
        touch.tryEmit(PressInteraction.Release(touchPress))
        if (dragging) {
            lens.endDrag(lastSelection.toFloat())
        } else {
            val tapped = (down.position.x / cell).toInt().coerceIn(0, lastIndex)
            // A tap on another tab travels there like a drag; a tap on the current tab stays put.
            if (abs(tapped - lens.position) > 0.5f) {
                lens.travelTo(tapped.toFloat())
            } else {
                lens.settleTo(tapped.toFloat())
            }
            onSelect.value(tapped)
        }
    }
}
