@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * iOS has no keyboard-dismissal key and no back button: dragging the content is the platform's own
 * way out, so the shared drag dismissal applies here.
 */
public actual val dismissesKeyboardOnDrag: Boolean = true

/**
 * Compose exposes no "is the keyboard on screen" on iOS, and asking UIKit for the responder instead
 * would latch onto Compose's own hidden text input rather than the field the user tapped. So the
 * keyboard counts as up while a dismissal has not cleared it: a control shown by this value appears
 * with the field's focus and goes with the dismissal — the case the control exists for — and a
 * keyboard the user closed another way costs at most one tap that finds nothing to close.
 */
private var isKeyboardUp: Boolean by mutableStateOf(false)

@Composable
public actual fun isKeyboardOpen(): Boolean = isKeyboardUp

public actual fun noteKeyboardShown() {
    isKeyboardUp = true
}

/** The flag above: iOS has no inset to read (see [isKeyboardOpen]). */
@Composable
internal actual fun isImeVisible(): Boolean = isKeyboardUp

/** iOS has no dismissal key and no back button: a field's own control is the only way out. */
public actual val softwareKeyboardCanDismiss: Boolean = true

/** iOS is touch first: its ways out are the control and the gestures, not a key. */
public actual val escapesFieldOnEscapeKey: Boolean = false

/** The one dismissal path, so the flag and the two focus/IME calls never drift apart. */
internal actual fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    isKeyboardUp = false
    focusManager.clearFocus()
    keyboard?.hide()
}
