@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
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
 * Whether a soft keyboard can be dismissed by the app at all: the gate for a field's own
 * hide-keyboard control. Android's back button already closes it and the platform brings its own
 * editing toolbar there, so a control inside the field would be a second, unfamiliar answer; iOS has
 * neither, which is why only iOS asks for one. Desktop has no soft keyboard to close.
 *
 * Distinct from [dismissesKeyboardOnDrag] even though the two agree today: one says "this platform's
 * lists dismiss by dragging", the other "this platform's fields need their own way out".
 */
public expect val softwareKeyboardCanDismiss: Boolean

/**
 * Whether Escape leaves a focused field: the desktop convention (`Esc` deselects, as it does in
 * every desktop form). Android and iOS never had it and keep their own ways out, so a hardware
 * keyboard attached to a phone is unaffected.
 */
public expect val escapesFieldOnEscapeKey: Boolean

/**
 * Whether the software keyboard is on screen right now — what a hide-keyboard control is shown by,
 * rather than a platform constant. On iOS there is no way to read it back from the platform, so the
 * value follows the focus a [dismissKeyboardOnDrag] dismissal clears; on Android it is the IME
 * inset; desktop never has one.
 */
@Composable
public expect fun isKeyboardOpen(): Boolean

/**
 * The platform's own answer to [isKeyboardOpen]. Android reads a composition-local inset; callers
 * capture the value from composition before using it in non-composable gesture callbacks.
 */
@Composable
internal expect fun isImeVisible(): Boolean

/**
 * Records, for the platforms that cannot be asked ([isKeyboardOpen]), that the keyboard is up: a
 * field took focus. Call it from the field's `onFocusChanged`.
 */
public expect fun noteKeyboardShown(): Unit

/**
 * A field that is above no scrollable content has no drag to dismiss it with, so it says when its
 * keyboard came up: [isKeyboardOpen] on iOS knows it no other way, and both the button above and the
 * tap-to-dismiss ([rememberTapToDismissKeyboard]) read it. Wire it to the field's `onFocusChanged`:
 * `Modifier.onFocusChanged { noteKeyboardFocus(it.isFocused) }`.
 */
public fun noteKeyboardFocus(isFocused: Boolean) {
    if (isFocused) noteKeyboardShown()
}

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
 * Off [softwareKeyboardCanDismiss] (Android, desktop) it returns [onTap] untouched.
 */
@Composable
public fun rememberTapToDismissKeyboard(onTap: () -> Unit): () -> Unit {
    val dismiss = dismisser()
    // Callbacks are not composable; read the latest visibility sampled in composition.
    val keyboardIsOpen = rememberUpdatedState(isKeyboardOpen())
    // The latest handler: the viewer's tap changes with the chrome, the editor's is a constant.
    val current = rememberUpdatedState(onTap)
    return remember(dismiss) {
        {
            if (softwareKeyboardCanDismiss && keyboardIsOpen.value) dismiss() else current.value()
        }
    }
}

/**
 * Puts the keyboard away when the content around it leaves the screen: a sheet, a dialog, a page
 * going back.
 *
 * A container that closes while one of its fields holds focus takes the field away with it but not
 * always the keyboard, because nothing ever cleared that focus — the caret is gone, the IME is
 * still up over the screen underneath (C4). One effect inside the container's content fixes it for
 * every way out at once: the drag, the scrim, the back gesture, a button.
 *
 * Off [softwareKeyboardCanDismiss] (Android, desktop) it does nothing: the IME closes with the
 * window there, and a dismissal on the way out would only fight the platform.
 */
@Composable
public fun DismissKeyboardOnDispose() {
    val dismiss = dismisser()
    DisposableEffect(dismiss) {
        onDispose { if (softwareKeyboardCanDismiss) dismiss() }
    }
}

/**
 * Puts the keyboard away the one way the app does it: focus cleared first, then the IME hidden, so a
 * dismissal never leaves the caret behind and the keyboard does not come back on the next tap. The
 * control that calls it is [com.metoly.metochat.core.designsystem.component.MetoHideKeyboardButton];
 * the drag ([dismissKeyboardOnDrag]), the tap ([rememberTapToDismissKeyboard]) and the containers run
 * the same pair.
 */
@Composable
public fun rememberKeyboardDismisser(): () -> Unit = dismisser()

/** The dismisser without the public gate: callers that have already asked the platform use it. */
@Composable
internal fun dismisser(): () -> Unit {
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
 * Whether the screen behind this field dismisses the keyboard on a tap
 * ([rememberTapToDismissKeyboard], [tapToDismissKeyboardOn]).
 *
 * A field that floats over content which already has a tap — the media viewer's reply bar over the
 * photo, the media editor's caption over the preview — sets it, because there the screen's tap is a
 * simpler way out than a control, and a control as well would be two answers to one question. Any
 * other surface leaves it `false`: its screen scrolls, or its container closes, or it needs the
 * control. `MetoMessageField` reads this to decide whether it carries the shared hide-keyboard
 * button beside its action.
 */
public val LocalKeyboardTapToDismiss: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }

/**
 * A tap modifier for the content under a field: while the keyboard is up a tap puts it away, and
 * while it is down the tap does nothing and falls through to whatever the content does.
 *
 * Use it where the content has no tap of its own to give (a sheet's body, a form's background) —
 * `rememberTapToDismissKeyboard` where it has. Off [softwareKeyboardCanDismiss] it is absent, so
 * Android's back button and desktop's pointer stay the only dismissal there.
 *
 * Apply it beside the field's tap target, not over it: a surface covering the field would eat the
 * caret the user is reaching for.
 */
@Composable
public fun Modifier.tapToDismissKeyboardOn(): Modifier {
    if (!softwareKeyboardCanDismiss) return this
    val dismiss = dismisser()
    val keyboardIsOpen = rememberUpdatedState(isKeyboardOpen())
    return pointerInput(dismiss) {
        detectTapGestures { if (keyboardIsOpen.value) dismiss() }
    }
}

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
    val dismiss = dismisser()
    val threshold = with(LocalDensity.current) { DragDismissThreshold.toPx() }
    // Read from the composition: the nested-scroll callback runs outside it (see isImeVisible).
    val keyboardIsOpen = isImeVisible()
    return remember(dismiss, threshold, keyboardIsOpen) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val isDragToDismiss = shouldDismissKeyboardOnDrag(
                    deltaY = available.y,
                    isUserInput = source == NestedScrollSource.UserInput,
                    isKeyboardOpen = keyboardIsOpen,
                    thresholdPx = threshold,
                )
                // The focus goes with the keyboard: a hidden IME over a focused field comes back on
                // the next tap and leaves the caret behind (the "sticky keyboard" report).
                if (isDragToDismiss) dismiss()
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
