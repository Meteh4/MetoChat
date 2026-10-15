package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import kotlin.math.roundToLong

/**
 * The trim being chosen for a video of [durationMillis] (ADR 0028): where the kept part starts
 * and ends, in milliseconds of the whole video. The two never come closer than
 * [MessageLimits.MIN_VIDEO_DURATION] (or the whole of a shorter video), so what is sent plays.
 */
@Stable
internal class VideoTrimState(val durationMillis: Long, initial: VideoEditsUi) {

    private val initialStart = initial.trimStartMillis.coerceIn(0L, durationMillis)
    private val initialEnd = (initial.trimEndMillis ?: durationMillis).coerceIn(initialStart, durationMillis)

    var startMillis: Long by mutableLongStateOf(initialStart)
        private set

    var endMillis: Long by mutableLongStateOf(initialEnd)
        private set

    /** The least the kept part may be. */
    val minSpanMillis: Long = MessageLimits.MIN_VIDEO_DURATION.inWholeMilliseconds.coerceAtMost(durationMillis)

    val startFraction: Float get() = fractionOf(startMillis)
    val endFraction: Float get() = fractionOf(endMillis)
    val keptMillis: Long get() = endMillis - startMillis

    /** The handles are elsewhere than when the editor opened. */
    val hasChanges: Boolean get() = startMillis != initialStart || endMillis != initialEnd

    /** The whole video is kept. */
    val isWhole: Boolean get() = startMillis == 0L && endMillis == durationMillis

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

    /** Keeps the whole video again. */
    fun reset() {
        startMillis = 0L
        endMillis = durationMillis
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
