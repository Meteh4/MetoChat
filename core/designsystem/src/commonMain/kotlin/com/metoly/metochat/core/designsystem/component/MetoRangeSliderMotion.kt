package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope

/**
 * Which part of a [MetoRangeSlider] the user is currently holding or moving.
 *
 * - [Start]: the lower bound handle of the selected range.
 * - [End]: the upper bound handle of the selected range.
 * - [Window]: the whole kept range, panned together after a long press while preserving its span.
 * - [Playhead]: the playback position inside the kept range.
 */
public enum class MetoRangeActiveThumb {
    Start,
    End,
    Window,
    Playhead,
}

/**
 * Motion of a [MetoRangeSlider]: the start handle, end handle and optional playhead each travel as
 * a [MetoSliderMotion] fraction (`0f..1f`) on the motion scheme's spatial spring ([thumbSpring]).
 * Every hand-over between the caller's values and a finger is synchronous (R-COMP-51), so a tap or
 * a fast drag never drops a handle, and a ticking playhead or a reset glides continuously without
 * jumping. Read fractions in draw and layout lambdas only (R-COMP-26, R-MOT-4).
 */
@Stable
internal class MetoRangeSliderMotion(
    initialStart: Float,
    initialEnd: Float,
    initialPlayhead: Float,
    spec: FiniteAnimationSpec<Float>,
    scope: CoroutineScope,
) {
    val start: MetoSliderMotion = MetoSliderMotion(initial = initialStart, spec = spec, scope = scope)
    val end: MetoSliderMotion = MetoSliderMotion(initial = initialEnd, spec = spec, scope = scope)
    val playhead: MetoSliderMotion = MetoSliderMotion(initial = initialPlayhead, spec = spec, scope = scope)

    val startFraction: Float get() = start.fraction
    val endFraction: Float get() = end.fraction.coerceAtLeast(start.fraction)
    val playheadFraction: Float get() = playhead.fraction.coerceIn(startFraction, endFraction)

    fun settleRangeTo(startTarget: Float, endTarget: Float) {
        val clampedStart = startTarget.coerceIn(0f, 1f)
        val clampedEnd = endTarget.coerceIn(clampedStart, 1f)
        start.settleTo(clampedStart)
        end.settleTo(clampedEnd)
    }

    fun settlePlayheadTo(target: Float) {
        playhead.settleTo(target.coerceIn(0f, 1f))
    }

    fun holdThumb(thumb: MetoRangeActiveThumb, startAt: Float, endAt: Float, playheadAt: Float) {
        when (thumb) {
            MetoRangeActiveThumb.Start -> start.hold(startAt)
            MetoRangeActiveThumb.End -> end.hold(endAt)
            MetoRangeActiveThumb.Window -> {
                start.hold(startAt)
                end.hold(endAt)
            }
            MetoRangeActiveThumb.Playhead -> playhead.hold(playheadAt)
        }
    }

    fun moveThumbTo(thumb: MetoRangeActiveThumb, startAt: Float, endAt: Float, playheadAt: Float) {
        when (thumb) {
            MetoRangeActiveThumb.Start -> start.moveTo(startAt)
            MetoRangeActiveThumb.End -> end.moveTo(endAt)
            MetoRangeActiveThumb.Window -> {
                start.moveTo(startAt)
                end.moveTo(endAt)
            }
            MetoRangeActiveThumb.Playhead -> playhead.moveTo(playheadAt)
        }
    }

    fun releaseThumb(
        thumb: MetoRangeActiveThumb,
        restStart: State<Float>,
        restEnd: State<Float>,
        restPlayhead: State<Float>,
    ) {
        when (thumb) {
            MetoRangeActiveThumb.Start -> start.release(restStart)
            MetoRangeActiveThumb.End -> end.release(restEnd)
            MetoRangeActiveThumb.Window -> {
                start.release(restStart)
                end.release(restEnd)
            }
            MetoRangeActiveThumb.Playhead -> playhead.release(restPlayhead)
        }
    }
}

@Composable
internal fun rememberMetoRangeSliderMotion(
    startFraction: Float,
    endFraction: Float,
    playheadFraction: Float,
): MetoRangeSliderMotion {
    val scheme = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    return remember(scheme, scope) {
        MetoRangeSliderMotion(
            initialStart = startFraction,
            initialEnd = endFraction,
            initialPlayhead = playheadFraction,
            spec = thumbSpring(scheme),
            scope = scope,
        )
    }
}

/**
 * Geometry of a [MetoRangeSlider], in pixels, for both its pill-track mode and its media-strip
 * mode (`hasTrackContent = true`). On a media strip the content runs between the two outer handle
 * widths so the handles at `0` and `1` frame the content without covering its ends.
 */
@Immutable
internal class RangeSliderGeometry(
    val trackHeightPx: Float,
    val handleWidthPx: Float,
    val cornerRadiusPx: Float,
    val hasTrackContent: Boolean,
    val mirrored: Boolean,
) {
    /** Distance from either outer edge of the slider to the `0` or `1` range boundary. */
    val inset: Float = if (hasTrackContent) {
        handleWidthPx
    } else {
        thumbInset(trackHeightPx, trackHeightPx)
    }

    /** Center x of the start handle when the start bound is at [fraction] on a slider [width] px wide. */
    fun startHandleCenterX(fraction: Float, width: Float): Float =
        handleCenterX(fraction, width, inset, handleWidthPx, isStart = true, hasTrackContent = hasTrackContent, mirrored = mirrored)

    /** Center x of the end handle when the end bound is at [fraction] on a slider [width] px wide. */
    fun endHandleCenterX(fraction: Float, width: Float): Float =
        handleCenterX(fraction, width, inset, handleWidthPx, isStart = false, hasTrackContent = hasTrackContent, mirrored = mirrored)

    /** X coordinate of a fraction along the inner range (`0..1`) on a slider [width] px wide. */
    fun xOf(fraction: Float, width: Float): Float =
        thumbCenterX(fraction, width, inset, mirrored)

    /** Fraction (`0..1`) under a pointer at [x] on a slider [width] px wide. */
    fun fractionAt(x: Float, width: Float): Float =
        fractionAt(x, width, inset, mirrored)
}

@Composable
internal fun rememberRangeSliderGeometry(hasTrackContent: Boolean): RangeSliderGeometry {
    val density = LocalDensity.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val shapeCorner = MaterialTheme.shapes.large.topStart
    return remember(density, mirrored, hasTrackContent, shapeCorner) {
        with(density) {
            val heightPx = if (hasTrackContent) {
                MetoSpacing.trimStripHeight.toPx()
            } else {
                MetoSpacing.sliderTrackHeight.toPx()
            }
            val handleWidthPx = if (hasTrackContent) {
                MetoSpacing.trimHandleWidth.toPx()
            } else {
                heightPx * THUMB_ASPECT
            }
            val cornerPx = if (hasTrackContent) heightPx * STRIP_CORNER_FRACTION else heightPx / 2f
            RangeSliderGeometry(
                trackHeightPx = heightPx,
                handleWidthPx = handleWidthPx,
                cornerRadiusPx = cornerPx,
                hasTrackContent = hasTrackContent,
                mirrored = mirrored,
            )
        }
    }
}

/**
 * Center x of a start or end handle at [fraction]: on a media strip the start handle sits outside
 * the start edge (`x - handleWidth / 2` in LTR) and the end handle sits outside the end edge
 * (`x + handleWidth / 2` in LTR); on a pill range slider both thumbs sit centered on [fraction].
 */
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
 * Which handle or region a pointer at [x] touches on a slider [width] px wide. When both handles
 * are close together, the one nearer to [x] (or the one with room to move away from a bound) wins.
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
    val hitRadius = geometry.handleWidthPx * HANDLE_HIT_MULTIPLIER
    val distStart = abs(x - startCenter)
    val distEnd = abs(x - endCenter)
    val nearStart = distStart <= hitRadius
    val nearEnd = distEnd <= hitRadius
    return when {
        nearStart && nearEnd -> when {
            distStart < distEnd -> MetoRangeActiveThumb.Start
            distEnd < distStart -> MetoRangeActiveThumb.End
            startFraction >= 1f -> MetoRangeActiveThumb.Start
            else -> MetoRangeActiveThumb.End
        }
        nearStart -> MetoRangeActiveThumb.Start
        nearEnd -> MetoRangeActiveThumb.End
        !hasPlayhead -> {
            if (distStart <= distEnd) MetoRangeActiveThumb.Start else MetoRangeActiveThumb.End
        }
        else -> {
            val fraction = geometry.fractionAt(x, width)
            if (fraction in startFraction..endFraction) MetoRangeActiveThumb.Playhead else null
        }
    }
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
private const val STRIP_CORNER_FRACTION = 0.28f
