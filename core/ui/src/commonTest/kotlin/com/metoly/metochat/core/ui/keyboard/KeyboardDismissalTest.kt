@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The drag policy is one pure decision per scroll delta, so it is checked without rendering or a
 * pointer: only a downward, user-driven drag past the threshold dismisses.
 */
class KeyboardDismissalTest {

    @Test
    fun `a downward user drag past the threshold dismisses`() {
        assertTrue(shouldDismissKeyboardOnDrag(deltaY = 20f, isUserInput = true, thresholdPx = 12f))
        assertTrue(shouldDismissKeyboardOnDrag(deltaY = 12f, isUserInput = true, thresholdPx = 12f))
    }

    @Test
    fun `a wobble under the threshold keeps the keyboard`() {
        assertFalse(shouldDismissKeyboardOnDrag(deltaY = 4f, isUserInput = true, thresholdPx = 12f))
        assertFalse(shouldDismissKeyboardOnDrag(deltaY = -20f, isUserInput = true, thresholdPx = 12f))
    }

    @Test
    fun `a fling or a programmatic scroll never dismisses`() {
        // A new message bringing the list to its end, or a jump to a search result, is the app
        // scrolling: the keyboard must stay exactly where the user put it.
        assertFalse(shouldDismissKeyboardOnDrag(deltaY = 200f, isUserInput = false, thresholdPx = 12f))
    }
}
