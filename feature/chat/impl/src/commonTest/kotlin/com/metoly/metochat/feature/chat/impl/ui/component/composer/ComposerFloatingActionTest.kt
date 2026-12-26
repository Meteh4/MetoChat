@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import kotlin.test.Test
import kotlin.test.assertEquals

class ComposerFloatingActionTest {

    @Test
    fun `the keyboard's own dismiss button takes the slot while the field is focused`() {
        // iOS has no system dismissal (softwareKeyboardCanDismiss): with the keyboard up, the
        // hide-keyboard button is the only way to put it away — even over a scrolled-up list.
        assertEquals(
            ComposerFloatingAction.HideKeyboard,
            composerFloatingAction(isFieldFocused = true, canHideKeyboard = true, isScrolledUp = true),
        )
        assertEquals(
            ComposerFloatingAction.HideKeyboard,
            composerFloatingAction(isFieldFocused = true, canHideKeyboard = true, isScrolledUp = false),
        )
    }

    @Test
    fun `the list keeps its scroll button where the system dismisses the keyboard`() {
        // Android (back button) and desktop: typing never takes the scroll-to-bottom slot.
        assertEquals(
            ComposerFloatingAction.ScrollToBottom,
            composerFloatingAction(isFieldFocused = true, canHideKeyboard = false, isScrolledUp = true),
        )
        assertEquals(
            ComposerFloatingAction.None,
            composerFloatingAction(isFieldFocused = true, canHideKeyboard = false, isScrolledUp = false),
        )
    }

    @Test
    fun `a field without focus shows nothing unless the list is away from its end`() {
        assertEquals(
            ComposerFloatingAction.ScrollToBottom,
            composerFloatingAction(isFieldFocused = false, canHideKeyboard = true, isScrolledUp = true),
        )
        assertEquals(
            ComposerFloatingAction.None,
            composerFloatingAction(isFieldFocused = false, canHideKeyboard = false, isScrolledUp = false),
        )
    }
}
