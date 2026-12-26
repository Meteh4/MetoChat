@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Which part of a [MetoRangeSlider] a finger currently holds. */
public enum class MetoRangeActiveThumb {
    /** The lower bound handle of the selected range. */
    Start,

    /** The upper bound handle of the selected range. */
    End,

    /** The scrub playhead inside the kept range. */
    Playhead,

    /** The kept window between the handles, panned as a single unit. */
    Window,
}

/**
 * Spring-driven motion coordinator for [MetoRangeSlider]'s start handle, end handle, and optional
 * playhead (R-COMP-25, R-COMP-26, R-COMP-51).
 */
@Stable
internal class MetoRangeSliderMotion(
    initialStart: Float,
    initialEnd: Float,
    initialPlayhead: Float,
    private val spec: AnimationSpec<Float>,
    private val scope: CoroutineScope,
) {
    private val startAnim = Animatable(initialStart.coerceIn(0f, 1f), visibilityThreshold = THUMB_SETTLE_THRESHOLD)
    private val endAnim = Animatable(initialEnd.coerceIn(0f, 1f), visibilityThreshold = THUMB_SETTLE_THRESHOLD)
    private val playheadAnim = Animatable(initialPlayhead.coerceIn(0f, 1f), visibilityThreshold = THUMB_SETTLE_THRESHOLD)

    private var activeThumb: MetoRangeActiveThumb? by mutableStateOf(null)
    private var startPoint: Float by mutableStateOf(initialStart.coerceIn(0f, 1f))
    private var endPoint: Float by mutableStateOf(initialEnd.coerceIn(0f, 1f))
    private var playheadPoint: Float by mutableStateOf(initialPlayhead.coerceIn(0f, 1f))

    private var startFlight: Job? = null
    private var endFlight: Job? = null
    private var playheadFlight: Job? = null

    val startFraction: Float
        get() = if (
            (activeThumb == MetoRangeActiveThumb.Start || activeThumb == MetoRangeActiveThumb.Window) &&
            startFlight?.isActive != true
        ) {
            startPoint
        } else {
            startAnim.value
        }

    val endFraction: Float
        get() = if (
            (activeThumb == MetoRangeActiveThumb.End || activeThumb == MetoRangeActiveThumb.Window) &&
            endFlight?.isActive != true
        ) {
            endPoint
        } else {
            endAnim.value
        }

    val playheadFraction: Float
        get() = if (activeThumb != null && playheadFlight?.isActive != true) {
            playheadPoint
        } else {
            playheadAnim.value
        }

    fun holdThumb(thumb: MetoRangeActiveThumb, startAt: Float, endAt: Float, playheadAt: Float) {
        activeThumb = thumb
        val clampedStart = startAt.coerceIn(0f, 1f)
        val clampedEnd = endAt.coerceIn(clampedStart, 1f)
        val clampedPlayhead = playheadAt.coerceIn(clampedStart, clampedEnd)
        startPoint = clampedStart
        endPoint = clampedEnd
        playheadPoint = clampedPlayhead
        if (thumb == MetoRangeActiveThumb.Start || thumb == MetoRangeActiveThumb.Window) {
            startFlight = fly(startAnim, clampedStart)
        }
        if (thumb == MetoRangeActiveThumb.End || thumb == MetoRangeActiveThumb.Window) {
            endFlight = fly(endAnim, clampedEnd)
        }
        playheadFlight = fly(playheadAnim, clampedPlayhead)
    }

    fun moveThumbTo(thumb: MetoRangeActiveThumb, startAt: Float, endAt: Float, playheadAt: Float) {
        val clampedStart = startAt.coerceIn(0f, 1f)
        val clampedEnd = endAt.coerceIn(clampedStart, 1f)
        val clampedPlayhead = playheadAt.coerceIn(clampedStart, clampedEnd)
        startPoint = clampedStart
        endPoint = clampedEnd
        playheadPoint = clampedPlayhead
        if (thumb == MetoRangeActiveThumb.Start || thumb == MetoRangeActiveThumb.Window) {
            snapOrFly(startAnim, startFlight, clampedStart) { startFlight = it }
        }
        if (thumb == MetoRangeActiveThumb.End || thumb == MetoRangeActiveThumb.Window) {
            snapOrFly(endAnim, endFlight, clampedEnd) { endFlight = it }
        }
        snapOrFly(playheadAnim, playheadFlight, clampedPlayhead) { playheadFlight = it }
    }

    fun releaseThumb(
        restStart: Float,
        restEnd: Float,
        restPlayhead: Float,
    ) {
        activeThumb = null
        settleRangeTo(restStart, restEnd)
        settlePlayheadTo(restPlayhead)
    }

    fun settleRangeTo(targetStart: Float, targetEnd: Float) {
        val clampedStart = targetStart.coerceIn(0f, 1f)
        val clampedEnd = targetEnd.coerceIn(clampedStart, 1f)
        val holdStart = activeThumb == MetoRangeActiveThumb.Start || activeThumb == MetoRangeActiveThumb.Window
        val holdEnd = activeThumb == MetoRangeActiveThumb.End || activeThumb == MetoRangeActiveThumb.Window
        if (!holdStart) startFlight = fly(startAnim, clampedStart)
        if (!holdEnd) endFlight = fly(endAnim, clampedEnd)
    }

    fun settlePlayheadTo(targetPlayhead: Float) {
        if (activeThumb != null) return
        val clamped = targetPlayhead.coerceIn(0f, 1f)
        playheadPoint = clamped
        playheadFlight = fly(playheadAnim, clamped)
    }

    private fun snapOrFly(
        anim: Animatable<Float, AnimationVector1D>,
        flight: Job?,
        target: Float,
        updateFlight: (Job?) -> Unit,
    ) {
        if (flight?.isActive == true) {
            updateFlight(fly(anim, target))
        } else {
            scope.launch { anim.snapTo(target) }
        }
    }

    private fun fly(anim: Animatable<Float, AnimationVector1D>, target: Float): Job =
        scope.launch { anim.animateTo(target, spec) }
}

@Composable
internal fun rememberMetoRangeSliderMotion(
    startFraction: Float,
    endFraction: Float,
    playheadFraction: Float,
): MetoRangeSliderMotion {
    val scheme = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val spec = remember(scheme) { thumbSpring(scheme) }
    val scope = rememberCoroutineScope()
    return remember(spec, scope) {
        MetoRangeSliderMotion(
            initialStart = startFraction,
            initialEnd = endFraction,
            initialPlayhead = playheadFraction,
            spec = spec,
            scope = scope,
        )
    }
}

/**
 * Pixel geometry of [MetoRangeSlider]: in pill mode (`!hasTrackContent`) the thumbs travel inside
 * the track like [MetoSlider]; in media-strip mode (`hasTrackContent`) the inner frame area spans
 * `[handleWidthPx, width - handleWidthPx]` and the two handles sit outside the kept range edges.
 */
@Immutable
internal class RangeSliderGeometry(
    val trackHeightPx: Float,
    val handleWidthPx: Float,
    val cornerRadiusPx: Float,
    val hasTrackContent: Boolean,
    val mirrored: Boolean,
) {
    val insetPx: Float
        get() = if (hasTrackContent) handleWidthPx else (trackHeightPx * THUMB_ASPECT) / 2f

    fun xOf(fraction: Float, width: Float): Float =
        thumbCenterX(fraction, width, insetPx, mirrored)

    fun startHandleCenterX(startFraction: Float, width: Float): Float =
        handleCenterX(startFraction, width, insetPx, handleWidthPx, isStart = true, hasTrackContent, mirrored)

    fun endHandleCenterX(endFraction: Float, width: Float): Float =
        handleCenterX(endFraction, width, insetPx, handleWidthPx, isStart = false, hasTrackContent, mirrored)

    fun fractionAt(x: Float, width: Float): Float =
        fractionAt(x, width, insetPx, mirrored)
}

@Composable
internal fun rememberRangeSliderGeometry(hasTrackContent: Boolean): RangeSliderGeometry {
    val density = LocalDensity.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val trackHeight = if (hasTrackContent) MetoSpacing.trimStripHeight else MetoSpacing.sliderTrackHeight
    val handleWidth = if (hasTrackContent) MetoSpacing.trimHandleWidth else MetoSpacing.sliderTrackHeight
    return remember(density, mirrored, hasTrackContent) {
        with(density) {
            val heightPx = trackHeight.toPx()
            val handlePx = handleWidth.toPx()
            RangeSliderGeometry(
                trackHeightPx = heightPx,
                handleWidthPx = handlePx,
                cornerRadiusPx = if (hasTrackContent) heightPx * STRIP_CORNER_FRACTION else heightPx / 2f,
                hasTrackContent = hasTrackContent,
                mirrored = mirrored,
            )
        }
    }
}

internal fun handleCenterX(
    fraction: Float,
    width: Float,
    inset: Float,
    handleWidth: Float,
    isStart: Boolean,
    hasTrackContent: Boolean,
    mirrored: Boolean,
): Float {
    val edgeX = thumbCenterX(fraction, width, inset, mirrored)
    if (!hasTrackContent) return edgeX
    val outward = if (isStart != mirrored) -handleWidth / 2f else handleWidth / 2f
    return edgeX + outward
}

/**
 * Which handle or region a pointer at [x] touches on a slider [width] px wide. In media-strip mode
 * (`geometry.hasTrackContent`), the start and end handles sit outside `[startEdgeX, endEdgeX]`, so
 * their hit zones extend outward and only slightly (`HANDLE_INWARD_HIT_FRACTION`) into the kept
 * frame window — leaving the kept frames free for playhead seeking and scrubbing.
 */
internal fun pickRangeGrip(
    x: Float,
    width: Float,
    startFraction: Float,
    endFraction: Float,
    geometry: RangeSliderGeometry,
    hasPlayhead: Boolean,
): MetoRangeActiveThumb? {
    val startCenter = geometry.startHandleCenterX(startFraction, width)
    val endCenter = geometry.endHandleCenterX(endFraction, width)
    val distStart = kotlin.math.abs(x - startCenter)
    val distEnd = kotlin.math.abs(x - endCenter)
    val nearStart = isNearRangeHandle(x, startCenter, isStart = true, geometry)
    val nearEnd = isNearRangeHandle(x, endCenter, isStart = false, geometry)
    return when {
        nearStart && nearEnd -> when {
            distStart < distEnd -> MetoRangeActiveThumb.Start
            distEnd < distStart -> MetoRangeActiveThumb.End
            startFraction >= 1f -> MetoRangeActiveThumb.Start
            else -> MetoRangeActiveThumb.End
        }
        nearStart -> MetoRangeActiveThumb.Start
        nearEnd -> MetoRangeActiveThumb.End
        !hasPlayhead -> if (distStart <= distEnd) MetoRangeActiveThumb.Start else MetoRangeActiveThumb.End
        else -> {
            val fraction = geometry.fractionAt(x, width)
            if (fraction in startFraction..endFraction) MetoRangeActiveThumb.Playhead else null
        }
    }
}

private fun isNearRangeHandle(
    x: Float,
    handleCenter: Float,
    isStart: Boolean,
    geometry: RangeSliderGeometry,
): Boolean {
    if (!geometry.hasTrackContent) {
        return kotlin.math.abs(x - handleCenter) <= geometry.handleWidthPx * HANDLE_HIT_MULTIPLIER
    }
    val delta = x - handleCenter
    val goesInward = if (isStart != geometry.mirrored) delta > 0f else delta < 0f
    val maxDist = if (goesInward) {
        geometry.handleWidthPx * HANDLE_INWARD_HIT_FRACTION
    } else {
        geometry.handleWidthPx * HANDLE_OUTWARD_HIT_FRACTION
    }
    return kotlin.math.abs(delta) <= maxDist
}

/** Clamps a desired [wantedStart] fraction against [currentEnd] and [minSpan], reporting whether it hit a bound. */
internal fun clampRangeStart(wantedStart: Float, currentEnd: Float, minSpan: Float): Pair<Float, Boolean> {
    val maxStart = (currentEnd - minSpan.coerceIn(0f, 1f)).coerceAtLeast(0f)
    val clamped = wantedStart.coerceIn(0f, maxStart)
    return clamped to (clamped != wantedStart || clamped <= 0f || clamped >= maxStart)
}

/** Clamps a desired [wantedEnd] fraction against [currentStart] and [minSpan], reporting whether it hit a bound. */
internal fun clampRangeEnd(wantedEnd: Float, currentStart: Float, minSpan: Float): Pair<Float, Boolean> {
    val minEnd = (currentStart + minSpan.coerceIn(0f, 1f)).coerceAtMost(1f)
    val clamped = wantedEnd.coerceIn(minEnd, 1f)
    return clamped to (clamped != wantedEnd || clamped <= minEnd || clamped >= 1f)
}

/** Shifts a range of length [span] so its start moves to [wantedStart], clamped to `0f..1f`. */
internal fun shiftRangeWindow(wantedStart: Float, span: Float): Pair<ClosedFloatingPointRange<Float>, Boolean> {
    val safeSpan = span.coerceIn(0f, 1f)
    val maxStart = (1f - safeSpan).coerceAtLeast(0f)
    val start = wantedStart.coerceIn(0f, maxStart)
    val end = (start + safeSpan).coerceAtMost(1f)
    val bounded = start <= 0f || end >= 1f || start != wantedStart
    return (start..end) to bounded
}

/** Keyboard step for the focused handle (`isStartThumb`) of a [MetoRangeSlider], clamped to [minSpan]. */
internal fun rangeKeyboardTarget(
    key: Key,
    startFraction: Float,
    endFraction: Float,
    minSpan: Float,
    isStartThumb: Boolean,
    mirrored: Boolean,
): ClosedFloatingPointRange<Float>? {
    val current = if (isStartThumb) startFraction else endFraction
    val target = keyboardTarget(key, current, mirrored) ?: return null
    return if (isStartThumb) {
        clampRangeStart(target, endFraction, minSpan).first..endFraction
    } else {
        startFraction..clampRangeEnd(target, startFraction, minSpan).first
    }
}

private const val HANDLE_HIT_MULTIPLIER = 1.35f
private const val HANDLE_INWARD_HIT_FRACTION = 0.72f
private const val HANDLE_OUTWARD_HIT_FRACTION = 1.5f
private const val STRIP_CORNER_FRACTION = 0.28f
