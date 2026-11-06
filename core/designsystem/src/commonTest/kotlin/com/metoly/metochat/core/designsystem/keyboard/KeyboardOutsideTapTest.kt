@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeyboardOutsideTapTest {

    @Test
    fun `a tap nobody wanted puts the keyboard away`() {
        assertTrue(
            shouldDismissKeyboardOnOutsideTap(
                downConsumed = false,
                gestureTaken = false,
                upConsumed = false,
            ),
        )
    }

    @Test
    fun `a tap on a field or a button is that element's`() {
        // A text field consumes the down: the user is typing, not leaving.
        assertFalse(
            shouldDismissKeyboardOnOutsideTap(
                downConsumed = true,
                gestureTaken = false,
                upConsumed = false,
            ),
        )
        // A clickable consumes the up.
        assertFalse(
            shouldDismissKeyboardOnOutsideTap(
                downConsumed = false,
                gestureTaken = false,
                upConsumed = true,
            ),
        )
    }

    @Test
    fun `a gesture something below took is not a tap`() {
        // A drag a list followed, or a gesture a pager cancelled: the pointer went somewhere.
        assertFalse(
            shouldDismissKeyboardOnOutsideTap(
                downConsumed = false,
                gestureTaken = true,
                upConsumed = false,
            ),
        )
    }

    @Test
    fun `every reason against a dismissal at once still says no`() {
        assertFalse(
            shouldDismissKeyboardOnOutsideTap(
                downConsumed = true,
                gestureTaken = true,
                upConsumed = true,
            ),
        )
    }
}
