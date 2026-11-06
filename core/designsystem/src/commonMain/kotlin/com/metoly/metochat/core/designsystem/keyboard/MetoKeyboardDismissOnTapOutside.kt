@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * What putting the software keyboard away means for this part of the app, or `null` where the
 * platform has a dismissal of its own (Android's back gesture, the desktop's physical keyboard)
 * and the app must not take it from the user.
 *
 * Provided once, by the navigation shell, for the whole app; `core:designsystem` cannot ask the
 * platform itself, because the platform facts live above it (`core:ui` depends on this module).
 * A sheet — drawn in a window of its own — keeps the value, so
 * [metoKeyboardDismissOnTapOutside] works inside it too.
 */
public val LocalMetoKeyboardDismissal: ProvidableCompositionLocal<(() -> Unit)?> =
    staticCompositionLocalOf { null }

/**
 * Puts the software keyboard away on a tap that **no element wanted** — the dismissal iOS does not
 * have. Applied to the app's root and to the sheets, so every screen answers it without wiring
 * anything (ADR 0061).
 *
 * Scrolling is the gesture a list answers with (ADR 0061 §1); a form, a sheet or a picker has
 * nothing to scroll, and on iOS the keyboard then stays up until the field is focused away or the
 * screen is left. Tapping the empty part of the screen is how every native iOS app lets them
 * leave.
 *
 * Who wanted the tap is read from the event itself, so this never steals one: the gesture is
 * followed on the `Main` pass, which reaches this modifier **after** everything below it, and a
 * tap that a field (it consumes the down), a button (it consumes the up), a bubble, a pager or a
 * sheet's drag handle consumed never dismisses anything. Only a complete tap counts: a gesture
 * that was taken or cancelled below — a drag a list followed — is not one.
 *
 * Nothing happens without [LocalMetoKeyboardDismissal]; the app provides it only where the
 * platform needs it.
 */
@Composable
public fun Modifier.metoKeyboardDismissOnTapOutside(): Modifier {
    val dismissal = LocalMetoKeyboardDismissal.current ?: return this
    val dismiss = rememberUpdatedState(dismissal)
    return remember(dismissal) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // Null when the gesture was cancelled or taken by something below: that element
                // owns it, and this was not a tap on the screen.
                val up = waitForUpOrCancellation()
                if (
                    shouldDismissKeyboardOnOutsideTap(
                        downConsumed = down.isConsumed,
                        gestureTaken = up == null,
                        upConsumed = up?.isConsumed == true,
                    )
                ) {
                    dismiss.value.invoke()
                }
            }
        }
    }
}

/**
 * What a finished gesture means for the keyboard: a tap nobody below consumed is the user asking
 * to be done.
 *
 * Split out of the pointer handling so the decision is tested without a device: the modifier's job
 * is only to read the event, and Compose's own bookkeeping is the reason each part is checked —
 * a text field consumes the down, a clickable consumes the up, and a drag hands the pointer to
 * whichever scrollable followed it.
 */
internal fun shouldDismissKeyboardOnOutsideTap(
    downConsumed: Boolean,
    gestureTaken: Boolean,
    upConsumed: Boolean,
): Boolean = !downConsumed && !gestureTaken && !upConsumed
