@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * Android's back button already closes the keyboard first, and its lists have their own dismissal
 * conventions; the shared drag dismissal stays off so the platform is left as it is.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false

/** The IME inset is the keyboard: Android reports it directly. */
public actual fun isKeyboardOpen(): Boolean =
    WindowInsets.isImeVisible

/** Nothing to remember: the platform already answers [isKeyboardOpen]. */
public actual fun noteKeyboardShown() = Unit

internal actual fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus()
    keyboard?.hide()
}
