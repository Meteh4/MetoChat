@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The drag policy is one pure decision per scroll delta, so it is checked without rendering or a
 * pointer: only a downward, user-driven drag past the threshold dismisses, and only while the
 * keyboard is actually up.
 */
class KeyboardDismissalTest {

    @Test
    fun `a downward user drag past the threshold dismisses`() {
        assertTrue(policy(deltaY = 20f))
        assertTrue(policy(deltaY = 12f))
    }

    @Test
    fun `a wobble under the threshold keeps the keyboard`() {
        assertFalse(policy(deltaY = 4f))
        assertFalse(policy(deltaY = -20f))
    }

    @Test
    fun `a fling or a programmatic scroll never dismisses`() {
        // A new message bringing the list to its end, or a jump to a search result, is the app
        // scrolling: the keyboard must stay exactly where the user put it.
        assertFalse(policy(deltaY = 200f, isUserInput = false))
    }

    @Test
    fun `a drag with no keyboard up does nothing`() {
        // Reading an old conversation with a hardware keyboard attached: nothing is on screen to
        // put away, so the gesture must not clear the field's focus behind the user's back.
        assertFalse(policy(deltaY = 200f, isKeyboardOpen = false))
    }

    private fun policy(deltaY: Float, isUserInput: Boolean = true, isKeyboardOpen: Boolean = true) =
        shouldDismissKeyboardOnDrag(
            deltaY = deltaY,
            isUserInput = isUserInput,
            isKeyboardOpen = isKeyboardOpen,
            thresholdPx = 12f,
        )
}
