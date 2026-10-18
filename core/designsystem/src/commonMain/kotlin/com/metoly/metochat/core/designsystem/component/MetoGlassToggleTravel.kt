@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Motion of a [MetoGlassToggle]'s indicator: **one** travel fraction, 0 at the unchecked rest and 1
 * at the checked one. The motion scheme's spatial spring carries it between the rests when the
 * state changes or a drag lets go — a new target retargets the spring under way, so rapid taps never
 * fight — and while a finger drags it, it follows the finger. [value] and [velocity] are read only
 * in draw and layer lambdas, so moving the indicator never recomposes the toggle (R-MOT-4).
 */
@Stable
internal class MetoToggleTravel(
    initial: Float,
    private val settleSpec: FiniteAnimationSpec<Float>,
    private val scope: CoroutineScope,
) {
    private val settle = Animatable(initial)
    private val dragValue = mutableFloatStateOf(initial)
    private val dragVelocity = mutableFloatStateOf(0f)
    private val dragging = mutableStateOf(false)

    /** The travel fraction: from the finger while dragging, else from the spring. */
    val value: Float get() = if (dragging.value) dragValue.floatValue else settle.value

    /** Travel fractions per second, continuous across the release of a drag. */
    val velocity: Float get() = if (dragging.value) dragVelocity.floatValue else settle.velocity

    /**
     * Springs the indicator to [target] from wherever it is, starting at [initialVelocity] (by
     * default the velocity it already has), interrupting any settle under way. Suspends until it
     * arrives or is interrupted by a newer settle.
     */
    suspend fun settleTo(target: Float, initialVelocity: Float = settle.velocity) {
        settle.animateTo(target, settleSpec, initialVelocity)
    }

    /** A finger took hold of the indicator wherever it is now, spring or rest. */
    fun beginDrag() {
        dragValue.floatValue = settle.value
        dragVelocity.floatValue = 0f
        dragging.value = true
    }

    /** Moves the indicator to [travel] with the finger, at [velocity] travel fractions per second. */
    fun dragTo(travel: Float, velocity: Float) {
        dragValue.floatValue = travel.coerceIn(TOGGLE_OFF_END, TOGGLE_ON_END)
        dragVelocity.floatValue = velocity
    }

    /**
     * The finger lifted. The indicator is handed back to the spring exactly where the finger left
     * it, so it never jumps, and springs onto the end the release chose ([settleTarget] with
     * [flingThreshold] in travel fractions per second), carrying its release velocity. That end is
     * reported through [onCheckedChange] when it is not the current state; the state stays the
     * caller's, so should the caller keep its state (or not have answered when the settle ends), the
     * indicator springs back to the end the state is at. A caller that answers later retargets the
     * spring through the toggle's own sync to `checked`.
     */
    fun release(checked: State<Boolean>, onCheckedChange: State<(Boolean) -> Unit>, flingThreshold: Float) {
        if (!dragging.value) return
        // UNDISPATCHED: the hand-over to the spring happens in this frame, so a tap right after the
        // release cannot find the indicator still held by a finger that has gone.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val releaseVelocity = dragVelocity.floatValue
            settle.snapTo(dragValue.floatValue)
            dragging.value = false
            val target = settleTarget(settle.value, releaseVelocity, flingThreshold)
            if (target != checked.value) onCheckedChange.value(target)
            settleTo(target.travelEnd(), releaseVelocity)
            if (checked.value != target) settleTo(checked.value.travelEnd())
        }
    }
}

/** Remembers the [MetoToggleTravel] of a toggle that is [checked] now, resting at that end. */
@Composable
internal fun rememberMetoToggleTravel(checked: Boolean): MetoToggleTravel {
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    return remember(settleSpec, scope) {
        MetoToggleTravel(initial = checked.travelEnd(), settleSpec = settleSpec, scope = scope)
    }
}

/** The travel fraction a state rests at: the end for checked, the start for unchecked. */
internal fun Boolean.travelEnd(): Float = if (this) TOGGLE_ON_END else TOGGLE_OFF_END

/**
 * Where a drag let go of the indicator lands it: a flick of at least [flingThreshold] travel
 * fractions per second goes the way it was thrown; a slower release settles on the nearer rest.
 * Pure, so the rule can be tested without a pointer.
 */
internal fun settleTarget(travel: Float, velocity: Float, flingThreshold: Float): Boolean =
    if (abs(velocity) >= flingThreshold) velocity > 0f else travel >= TOGGLE_MIDPOINT

/**
 * The track of a [MetoGlassToggle] as a drag sees it, in pixels: its size, from which the distance
 * the indicator's centre moves between its rests follows ([indicatorTravelRange], so the indicator
 * moves 1:1 with the finger), the release speed from which a drag is a flick, and whether the track
 * reads right to left, so the finger moves left to carry the indicator towards the end.
 */
@Immutable
internal class ToggleTrackGeometry(
    val trackWidthPx: Float,
    val trackHeightPx: Float,
    val flingThresholdPx: Float,
    val mirrored: Boolean,
) {
    val rangePx: Float get() = indicatorTravelRange(trackWidthPx, trackHeightPx)
    val direction: Float get() = if (mirrored) -1f else 1f
}

/** The [ToggleTrackGeometry] of the standard track in the current density and layout direction. */
@Composable
internal fun rememberToggleTrackGeometry(): ToggleTrackGeometry {
    val density = LocalDensity.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(density, mirrored) {
        with(density) {
            ToggleTrackGeometry(
                trackWidthPx = MetoSpacing.glassToggleTrackWidth.toPx(),
                trackHeightPx = MetoSpacing.glassToggleTrackHeight.toPx(),
                flingThresholdPx = ToggleFlingThreshold.toPx(),
                mirrored = mirrored,
            )
        }
    }
}

/**
 * A drag of the indicator along the track, the second way to change the state after the tap of
 * `toggleable`: the indicator follows the finger — and lights up or goes out with it — and on
 * release springs onto the end it was let go towards, which [MetoToggleTravel.release] reports as
 * the new state. The glass is pressed for the length of the drag, so it swells and lights under the
 * finger as it does for a tap (R-COMP-17). A drag that passes the midpoint, where letting go acts,
 * is felt once (R-FB-2). Taps are untouched: a finger that does not cross the touch slop never
 * starts a drag.
 */
internal fun Modifier.metoToggleDrag(
    travel: MetoToggleTravel,
    enabled: Boolean,
    checked: State<Boolean>,
    onCheckedChange: State<(Boolean) -> Unit>,
    geometry: ToggleTrackGeometry,
    interactionSource: MutableInteractionSource,
    haptics: MetoHaptics,
): Modifier = pointerInput(travel, enabled, geometry, interactionSource, haptics) {
    val rangePx = geometry.rangePx
    if (!enabled || rangePx <= 0f) return@pointerInput
    val flingThreshold = geometry.flingThresholdPx / rangePx
    val tracker = VelocityTracker()
    var press: PressInteraction.Press? = null
    // Whether this gesture holds the indicator; letting go is done once, whichever path gets there.
    var held = false
    var pastMidpoint = false

    fun letGo() {
        press?.let { interactionSource.tryEmit(PressInteraction.Release(it)) }
        press = null
        if (!held) return
        held = false
        travel.release(checked, onCheckedChange, flingThreshold)
    }

    try {
        detectHorizontalDragGestures(
            onDragStart = { position ->
                // The glass is the track, centred in this box: press it where the finger is.
                val origin = Offset(
                    (size.width - geometry.trackWidthPx) / 2f,
                    (size.height - geometry.trackHeightPx) / 2f,
                )
                val pressed = PressInteraction.Press(position - origin)
                press = pressed
                interactionSource.tryEmit(pressed)
            },
            onDragEnd = ::letGo,
            onDragCancel = ::letGo,
            onHorizontalDrag = { change, dragAmount ->
                // The hold begins with the first drag amount (the slop), whichever side of
                // onDragStart Compose delivers it on.
                if (!held) {
                    held = true
                    tracker.resetTracking()
                    travel.beginDrag()
                    pastMidpoint = travel.value >= TOGGLE_MIDPOINT
                }
                tracker.addPosition(change.uptimeMillis, change.position)
                val next = travel.value + geometry.direction * dragAmount / rangePx
                travel.dragTo(next, geometry.direction * tracker.calculateVelocity().x / rangePx)
                val nowPastMidpoint = travel.value >= TOGGLE_MIDPOINT
                if (nowPastMidpoint != pastMidpoint) {
                    pastMidpoint = nowPastMidpoint
                    haptics.thresholdReached()
                }
            },
        )
    } finally {
        // Disabled, re-keyed or removed mid-drag: let go, so the indicator is never left in a finger's hold.
        letGo()
    }
}

/** Travel ends: 0 is the unchecked rest (indicator at the start), 1 the checked one (at the end). */
internal const val TOGGLE_OFF_END = 0f
internal const val TOGGLE_ON_END = 1f

/** The travel past which letting go of a dragged indicator checks the toggle. */
private const val TOGGLE_MIDPOINT = 0.5f

/** A release faster than this is a flick that decides the direction (Material's switch threshold). */
private val ToggleFlingThreshold: Dp = 125.dp
