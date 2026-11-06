@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * Desktop has a pointer and a hardware keyboard: a field is left by clicking elsewhere, and there
 * is no software keyboard to dismiss, so the shared drag dismissal stays off.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false

/** No software keyboard on desktop. */
@Composable
public actual fun isKeyboardOpen(): Boolean = false

/** Nothing to remember: desktop has no software keyboard. */
public actual fun noteKeyboardShown(): Unit = Unit

/** No software keyboard to read; the drag does not run here either. */
@Composable
internal actual fun isImeVisible(): Boolean = false

/** A hardware keyboard has nothing to close. */
public actual val softwareKeyboardCanDismiss: Boolean = false

/** A desktop field is left with Escape (F-K8). */
public actual val escapesFieldOnEscapeKey: Boolean = true

internal actual fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus()
    keyboard?.hide()
}
