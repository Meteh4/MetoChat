@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import kotlin.math.roundToLong

/**
 * The trim being chosen for a video of [durationMillis] (ADR 0028): where the kept part starts
 * and ends, in milliseconds of the whole video. The two never come closer than
 * [MessageLimits.MIN_VIDEO_DURATION] (or the whole of a shorter video), so what is sent plays.
 *
 * Supports moving either bound, panning the kept window as a unit, and stepping backward or
 * forward through committed trim snapshots ([commit], [undo], [redo]).
 */
@Stable
internal class VideoTrimState(val durationMillis: Long, initial: VideoEditsUi) {

    private val initialStart = initial.trimStartMillis.coerceIn(0L, durationMillis)
    private val initialEnd = (initial.trimEndMillis ?: durationMillis).coerceIn(initialStart, durationMillis)

    private val history = mutableStateListOf(initialStart to initialEnd)
    private var historyIndex by mutableIntStateOf(0)

    var startMillis: Long by mutableLongStateOf(initialStart)
        private set

    var endMillis: Long by mutableLongStateOf(initialEnd)
        private set

    /** The least the kept part may be. */
    val minSpanMillis: Long = MessageLimits.MIN_VIDEO_DURATION.inWholeMilliseconds.coerceAtMost(durationMillis)

    val startFraction: Float get() = fractionOf(startMillis)
    val endFraction: Float get() = fractionOf(endMillis)
    val minSpanFraction: Float get() = fractionOf(minSpanMillis)
    val keptMillis: Long get() = endMillis - startMillis

    /** The handles are elsewhere than when the editor opened. */
    val hasChanges: Boolean get() = startMillis != initialStart || endMillis != initialEnd

    /** The whole video is kept. */
    val isWhole: Boolean get() = startMillis == 0L && endMillis == durationMillis

    /** A prior committed trim exists on the undo stack. */
    val canUndo: Boolean get() = historyIndex > 0

    /** A later committed trim exists on the redo stack. */
    val canRedo: Boolean get() = historyIndex < history.lastIndex

    /**
     * Moves the start to [fraction] of the video, no further than the end allows; `true` when
     * it stopped at a bound (the start of the video or the least span), for a haptic.
     */
    fun moveStart(fraction: Float): Boolean {
        val wanted = millisOf(fraction)
        val bounded = wanted.coerceIn(0L, (endMillis - minSpanMillis).coerceAtLeast(0L))
        startMillis = bounded
        return bounded != wanted
    }

    /** Moves the end to [fraction] of the video, no further than the start allows (see [moveStart]). */
    fun moveEnd(fraction: Float): Boolean {
        val wanted = millisOf(fraction)
        val bounded = wanted.coerceIn((startMillis + minSpanMillis).coerceAtMost(durationMillis), durationMillis)
        endMillis = bounded
        return bounded != wanted
    }

    /**
     * Moves the kept window so its start lands at [wantedStartFraction] while preserving its
     * current span (`keptMillis`). Returns `true` when clamped against either end of the video.
     */
    fun moveWindowToStart(wantedStartFraction: Float): Boolean {
        val span = keptMillis.coerceAtLeast(minSpanMillis).coerceAtMost(durationMillis)
        val maxStart = (durationMillis - span).coerceAtLeast(0L)
        val wantedStart = millisOf(wantedStartFraction)
        val boundedStart = wantedStart.coerceIn(0L, maxStart)
        startMillis = boundedStart
        endMillis = (boundedStart + span).coerceAtMost(durationMillis)
        return boundedStart != wantedStart
    }

    /**
     * Applies a normalized `0f..1f` [range] from `MetoRangeSlider`, supporting single-handle
     * moves and whole-window pans alike.
     */
    fun moveRange(range: ClosedFloatingPointRange<Float>): Boolean {
        val wantedStart = millisOf(range.start)
        val wantedEnd = millisOf(range.endInclusive)
        val startChanged = wantedStart != startMillis
        val endChanged = wantedEnd != endMillis
        return when {
            startChanged && endChanged -> {
                val span = (wantedEnd - wantedStart).coerceIn(minSpanMillis, durationMillis)
                val maxStart = (durationMillis - span).coerceAtLeast(0L)
                val boundedStart = wantedStart.coerceIn(0L, maxStart)
                startMillis = boundedStart
                endMillis = (boundedStart + span).coerceAtMost(durationMillis)
                boundedStart != wantedStart
            }
            startChanged -> moveStart(range.start)
            endChanged -> moveEnd(range.endInclusive)
            else -> false
        }
    }

    /** Records the current `startMillis..endMillis` snapshot on the undo history when changed. */
    fun commit() {
        val current = startMillis to endMillis
        if (history[historyIndex] == current) return
        while (history.lastIndex > historyIndex) {
            history.removeAt(history.lastIndex)
        }
        history.add(current)
        historyIndex = history.lastIndex
    }

    /** Steps back to the previous committed trim snapshot, if any. */
    fun undo(): Boolean {
        if (!canUndo) return false
        commit()
        if (historyIndex > 0) {
            historyIndex--
            val (prevStart, prevEnd) = history[historyIndex]
            startMillis = prevStart
            endMillis = prevEnd
            return true
        }
        return false
    }

    /** Steps forward to the next committed trim snapshot, if any. */
    fun redo(): Boolean {
        if (!canRedo) return false
        historyIndex++
        val (nextStart, nextEnd) = history[historyIndex]
        startMillis = nextStart
        endMillis = nextEnd
        return true
    }

    /** Keeps the whole video again and commits the reset to the undo history. */
    fun reset() {
        startMillis = 0L
        endMillis = durationMillis
        commit()
    }

    /** The trim as edits, with [muted] carried over; a whole video has no end. */
    fun edits(muted: Boolean): VideoEditsUi = VideoEditsUi(
        trimStartMillis = startMillis,
        trimEndMillis = endMillis.takeIf { it < durationMillis },
        muted = muted,
    )

    fun fractionOf(millis: Long): Float =
        if (durationMillis > 0) (millis.toFloat() / durationMillis).coerceIn(0f, 1f) else 0f

    private fun millisOf(fraction: Float): Long = (fraction.coerceIn(0f, 1f) * durationMillis).roundToLong()
}

/** The trim state of one video, kept while the editor is open; a new video or length starts over. */
@Composable
internal fun rememberVideoTrimState(key: String, durationMillis: Long, initial: VideoEditsUi): VideoTrimState =
    remember(key, durationMillis) { VideoTrimState(durationMillis, initial) }
