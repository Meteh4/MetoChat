@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * Desktop has a pointer and a hardware keyboard: a field is left by clicking elsewhere, and there
 * is no software keyboard to dismiss, so the shared drag dismissal stays off.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false

/** No software keyboard on desktop. */
public actual fun isKeyboardOpen(): Boolean = false

/** Nothing to remember: desktop has no software keyboard. */
public actual fun noteKeyboardShown() = Unit

internal actual fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus()
    keyboard?.hide()
}
