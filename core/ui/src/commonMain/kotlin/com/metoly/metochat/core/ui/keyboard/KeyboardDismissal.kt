@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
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
 * Whether the software keyboard is on screen right now — what a hide-keyboard control is shown by,
 * rather than a platform constant. On iOS there is no way to read it back from the platform, so the
 * value follows the focus a [dismissKeyboardOnDrag] dismissal clears; on Android it is the IME
 * inset; desktop never has one.
 */
public expect fun isKeyboardOpen(): Boolean

/**
 * Records, for the platforms that cannot be asked ([isKeyboardOpen]), that the keyboard is up: a
 * field took focus. Call it from the field's `onFocusChanged`.
 */
public expect fun noteKeyboardShown()

/**
 * Wraps a tap handler so that a tap puts the keyboard away whenever it is up, and otherwise does
 * exactly what the handler did before ([onTap]).
 *
 * This is what a screen with nothing to scroll offers instead of a drag: the media viewer's photo,
 * the preview behind the media editor's caption. Tapping the content is already a gesture there —
 * showing and hiding the chrome, or nothing — so handing it the dismissal costs no new surface and
 * no extra button over the picture. While the keyboard is up, the dismissal wins and the content's
 * own action is skipped: a tap meant to reach the photo would otherwise hide the chrome and leave
 * the keyboard where it was.
 *
 * Off [dismissesKeyboardOnDrag] (Android, desktop) it returns [onTap] untouched.
 */
@Composable
public fun rememberTapToDismissKeyboard(onTap: () -> Unit): () -> Unit {
    val dismiss = rememberKeyboardDismisser()
    // The latest handler: the viewer's tap changes with the chrome, the editor's is a constant.
    val current = rememberUpdatedState(onTap)
    return remember(dismiss) {
        {
            if (dismissesKeyboardOnDrag && isKeyboardOpen()) dismiss() else current.value()
        }
    }
}

/**
 * Puts the keyboard away the one way the app does it: focus cleared first, then the IME hidden, so a
 * dismissal never leaves the caret behind and the keyboard does not come back on the next tap. The
 * control that calls it is `MetoHideKeyboardButton` (`core:designsystem`); the drag
 * ([dismissKeyboardOnDrag]), the tap ([rememberTapToDismissKeyboard]) and the containers run the
 * same pair.
 */
@Composable
public fun rememberKeyboardDismisser(): () -> Unit {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(focusManager, keyboard) { { dismissKeyboard(focusManager, keyboard) } }
}

/** The pair both the dismissal and the platform bookkeeping go through. */
internal expect fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?)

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
 * (a new message bringing the list to its end, a jump to a result) leave the keyboard alone — and
 * only while the keyboard is actually up ([isKeyboardOpen]), so reading an old conversation with a
 * hardware keyboard attached is not a drag that does nothing visible.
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
                val isDragToDismiss = shouldDismissKeyboardOnDrag(
                    deltaY = available.y,
                    isUserInput = source == NestedScrollSource.UserInput,
                    isKeyboardOpen = isKeyboardOpen(),
                    thresholdPx = threshold,
                )
                // The focus goes with the keyboard: a hidden IME over a focused field comes back on
                // the next tap and leaves the caret behind (the "sticky keyboard" report).
                if (isDragToDismiss) dismissKeyboard(focusManager, keyboard)
                // Watching the scroll, not taking it: the list scrolls on as if this were absent.
                return Offset.Zero
            }
        }
    }
}

/**
 * The drag policy on its own, so it can be reasoned about without rendering: a downward, user-driven
 * drag past [thresholdPx] dismisses *while the keyboard is up*, and it is the finger's own movement
 * that counts, never a fling or a scroll the app asked for. Compose reports a downward drag as a
 * positive `y`, whichever way the list is laid out, so a reverse-layout chat (newest first) and a
 * plain search list agree.
 */
internal fun shouldDismissKeyboardOnDrag(
    deltaY: Float,
    isUserInput: Boolean,
    isKeyboardOpen: Boolean,
    thresholdPx: Float,
): Boolean = isUserInput && isKeyboardOpen && deltaY >= thresholdPx
