@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.haptics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * The app's haptic vocabulary (PROJECT_RULES §11.7). Screens say *what happened* and this class
 * picks the platform feedback, so the same moment feels the same everywhere: Android's haptic
 * constants (which follow the system touch-feedback setting) and iOS's impact, selection and
 * notification generators. Desktop has none.
 *
 * Haptics confirm what the hand did or tell an outcome the eyes may miss. They are not added to
 * ordinary taps, sends, scrolling or navigation.
 */
@Stable
public class MetoHaptics internal constructor(private val feedback: HapticFeedback) {

    /** A long press opened something: the message actions, a chat's delete prompt. */
    public fun longPress() {
        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /** A drag passed the point where letting go acts, e.g. swipe to reply. */
    public fun thresholdReached() {
        feedback.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }

    /** Something the user started has begun and needs their attention, e.g. voice recording. */
    public fun started() {
        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /** Something the user started was thrown away, e.g. a cancelled recording. */
    public fun discarded() {
        feedback.performHapticFeedback(HapticFeedbackType.ToggleOff)
    }

    /** A drag moved the selection onto another choice, e.g. sliding across the bottom bar. */
    public fun selectionChanged() {
        feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    /** A state was turned on or off, e.g. a reaction given or taken back. */
    public fun toggled(isOn: Boolean) {
        feedback.performHapticFeedback(if (isOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
    }

    /** An explicit action succeeded: copied, saved, friend request sent. */
    public fun success() {
        notify(HapticFeedbackType.Confirm)
    }

    /** An action failed or input was refused: error toasts and banners, invalid fields. */
    public fun error() {
        notify(HapticFeedbackType.Reject)
    }

    /**
     * Outcomes often arrive together (a form with three invalid fields and a banner): they are
     * felt once. Only touched on the main thread.
     */
    private fun notify(type: HapticFeedbackType) {
        val last = lastNotification
        if (last != null && last.elapsedNow() < NOTIFICATION_GAP) return
        lastNotification = TimeSource.Monotonic.markNow()
        feedback.performHapticFeedback(type)
    }

    private companion object {
        val NOTIFICATION_GAP = 300.milliseconds
        var lastNotification: TimeSource.Monotonic.ValueTimeMark? = null
    }
}

@Composable
public fun rememberMetoHaptics(): MetoHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { MetoHaptics(feedback) }
}

/**
 * Plays [perform] whenever [value] changes to a new non-null value while this is shown, e.g. an
 * error appearing. Not when first shown with a value, so a screen restored with an error (after
 * rotation, or when scrolled back into view) stays silent.
 */
@Composable
public fun HapticOnNewValue(value: Any?, perform: MetoHaptics.() -> Unit) {
    val haptics = rememberMetoHaptics()
    // Plain holder: what was last seen, never read by composition.
    val lastSeen = remember { arrayOf(value) }
    LaunchedEffect(value) {
        if (value != null && value != lastSeen[0]) perform(haptics)
        lastSeen[0] = value
    }
}
