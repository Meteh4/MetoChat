@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** How far a finger has to have scrolled a list before the software keyboard is put away. */
public val MetoKeyboardDismissTravel: Dp = 12.dp

/**
 * A modifier for a list that shares the screen with the software keyboard: once the user has
 * scrolled it by [travel], [onDismiss] is called and the list has the screen to itself again.
 *
 * iOS leaves Compose's keyboard with no dismissal of its own — Android's back button and the
 * desktop's physical keyboard are the other platforms' answers — so a chat with a focused message
 * field keeps the keyboard up until the app takes it away. Dragging the conversation is what every
 * other messenger does with that gesture, and it is what users reach for before they go looking
 * for a button (ADR 0061).
 *
 * Only the user's own drag counts — [NestedScrollSource.UserInput], and only the distance the list
 * actually moved. A scroll the app started (following a new message, jumping to a search result)
 * never takes the keyboard away from the middle of a sentence, and neither does a fling's momentum
 * after the finger has left the screen: the drag that threw it has already been counted. The count
 * starts over whenever the keyboard goes away, so a second dismissal takes a new scroll.
 *
 * [isKeyboardUp] is the caller's knowledge of the keyboard, not something this modifier inspects:
 * the screen that owns the field knows whether it is focused, and the platforms disagree about
 * what a focused field means. While it is `false` the modifier is silent and forgets what it
 * counted.
 *
 * @param isKeyboardUp whether a software keyboard is on screen for a field of this screen.
 * @param travel how far the finger has to scroll before the gesture counts as a decision.
 * @param onDismiss what putting the keyboard away means here, usually clearing the field's focus
 *   and hiding the keyboard.
 */
@Composable
public fun rememberMetoKeyboardDismissOnScroll(
    isKeyboardUp: Boolean,
    travel: Dp = MetoKeyboardDismissTravel,
    onDismiss: () -> Unit,
): Modifier {
    val travelPx = with(LocalDensity.current) { travel.toPx() }
    val counted = remember(travelPx) { KeyboardDismissTravel(travelPx) }
    // The connection outlives a recomposition: it reads today's keyboard and callback when it runs.
    val keyboardIsUp = rememberUpdatedState(isKeyboardUp)
    val dismiss = rememberUpdatedState(onDismiss)
    val connection = remember(counted) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && keyboardIsUp.value) {
                    if (counted.onScrolled(consumed.y)) dismiss.value.invoke()
                }
                return Offset.Zero
            }
        }
    }
    // A count that outlived the keyboard would dismiss the next one before it was asked for.
    SideEffect { if (!isKeyboardUp) counted.reset() }
    return remember(connection) { Modifier.nestedScroll(connection) }
}

/**
 * How far a finger has scrolled a list since the last time it said the keyboard should go. It is
 * fed the distance the list actually moved — either way: the user who scrolls while typing has
 * turned to reading, and which way their finger went says nothing about that — and answers `true`
 * once, when the scrolled distance is far enough.
 */
internal class KeyboardDismissTravel(private val travelPx: Float) {
    private var scrolledPx = 0f

    /** Counts [movedPx] of the list's travel and reports whether it has now gone far enough. */
    fun onScrolled(movedPx: Float): Boolean {
        if (movedPx == 0f) return false
        scrolledPx += abs(movedPx)
        if (scrolledPx < travelPx) return false
        scrolledPx = 0f
        return true
    }

    /** Starts counting again: the keyboard is down, or the list is not the one being read. */
    fun reset() {
        scrolledPx = 0f
    }
}
