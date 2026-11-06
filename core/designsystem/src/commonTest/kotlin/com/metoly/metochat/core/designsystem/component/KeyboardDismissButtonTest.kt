@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The one decision a text field makes about the keyboard's way out (ADR 0061): the button belongs
 * to the field being typed in, on the platforms that need one.
 */
class KeyboardDismissButtonTest {

    @Test
    fun `a field being typed in shows the way out`() {
        assertTrue(showsKeyboardDismiss(isFocused = true, dismissAction = {}))
    }

    @Test
    fun `a field at rest shows nothing`() {
        assertFalse(showsKeyboardDismiss(isFocused = false, dismissAction = {}))
    }

    @Test
    fun `a platform with its own dismissal shows nothing, focused or not`() {
        assertFalse(showsKeyboardDismiss(isFocused = true, dismissAction = null))
        assertFalse(showsKeyboardDismiss(isFocused = false, dismissAction = null))
    }
}
