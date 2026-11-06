@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp

/**
 * Whether dragging scrolling content puts the software keyboard away.
 *
 * iOS only: the platform has no keyboard-dismissal key and no back button, so dragging the content
 * is the gesture its users know from Messages, Mail and WhatsApp
 * (`UIScrollView.keyboardDismissMode = .onDrag`). Android's back button and desktop's pointer
 * already dismiss it, and both have their own scroll conventions, so the behaviour stays off there.
 */
public expect val dismissesKeyboardOnDrag: Boolean

/**
 * The drag distance after which a downward drag counts as "put it away", not as a wobble. Far
 * above a finger's jitter and far below a deliberate drag; not a visual token.
 */
private val DragDismissThreshold = 12.dp

/**
 * Puts the software keyboard away when the content under a field is dragged down — the iOS
 * convention Compose Multiplatform does not provide.
 *
 * `Modifier.imeNestedScroll()` (the analogue of SwiftUI's `scrollDismissesKeyboard`) exists only in
 * compose-foundation's `androidMain`, and commonizing it on iOS is still open (CMP-3694: iOS had no
 * API to move the keyboard). So this listens to the same nested-scroll chain and does the half that
 * a list can carry: the keyboard goes as soon as the drag starts (`.onDrag`). Making it follow the
 * finger frame by frame (`.interactive`) needs an iOS keyboard-position API the platform does not
 * expose to Compose, so the dismissal is immediate rather than rubber-banded.
 *
 * Nothing is consumed from the scroll, so the list keeps moving exactly as it would without this:
 * the gesture dismisses and scrolls at the same time. Only user drags count — programmatic scrolls
 * (a new message bringing the list to its end, a jump to a result) leave the keyboard alone.
 *
 * Apply it to the container *around* the scrolling content, once per screen.
 *
 * @param enabled `false` on the screens that own their dismissal (e.g. a chat with its own
 *   hide-keyboard button policy), or where the content must not react to drags.
 */
@Composable
public fun Modifier.dismissKeyboardOnDrag(enabled: Boolean = true): Modifier {
    // Remembered on every path, so turning it off and on again never strands a half-built connection.
    val connection = rememberKeyboardDragDismissConnection()
    return if (enabled && dismissesKeyboardOnDrag) nestedScroll(connection) else this
}

@Composable
private fun rememberKeyboardDragDismissConnection(): NestedScrollConnection {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val threshold = with(LocalDensity.current) { DragDismissThreshold.toPx() }
    return remember(focusManager, keyboard, threshold) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (shouldDismissKeyboardOnDrag(available.y, source == NestedScrollSource.UserInput, threshold)) {
                    // The focus goes with the keyboard: a hidden IME over a focused field comes back
                    // on the next tap and leaves the caret behind (the "sticky keyboard" report).
                    focusManager.clearFocus()
                    keyboard?.hide()
                }
                // Watching the scroll, not taking it: the list scrolls on as if this were absent.
                return Offset.Zero
            }
        }
    }
}

/**
 * The drag policy on its own, so it can be reasoned about without rendering: a downward, user-driven
 * drag past [thresholdPx] dismisses, and it is the finger's own movement that counts, never a fling
 * or a scroll the app asked for. Compose reports a downward drag as a positive `y`, whichever way
 * the list is laid out, so a reverse-layout chat (newest first) and a plain search list agree.
 */
internal fun shouldDismissKeyboardOnDrag(deltaY: Float, isUserInput: Boolean, thresholdPx: Float): Boolean =
    isUserInput && deltaY >= thresholdPx
