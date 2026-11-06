@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController

/**
 * Android's back button already closes the keyboard first, and its lists have their own dismissal
 * conventions; the shared drag dismissal stays off so the platform is left as it is.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false

/** The IME inset is the keyboard: Android reports it directly. */
public actual fun isKeyboardOpen(): Boolean = isImeVisible()

/** Nothing to remember: the platform already answers [isKeyboardOpen]. */
public actual fun noteKeyboardShown() = Unit

/**
 * `WindowInsets.isImeVisible` reads a composable-local inset, so it only works from a composition;
 * this hop keeps the read where the inset exists and lets the caller be any function (the drag's
 * nested-scroll callback is one). The read itself is annotated experimental.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal actual fun isImeVisible(): Boolean = WindowInsets.isImeVisible

/** Android's back button closes it, and its editing toolbar sits above the keyboard already. */
public actual val softwareKeyboardCanDismiss: Boolean = false

/** Android is touch first: back closes the keyboard, Escape is not a dismissal there. */
public actual val escapesFieldOnEscapeKey: Boolean = false

internal actual fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus()
    keyboard?.hide()
}
