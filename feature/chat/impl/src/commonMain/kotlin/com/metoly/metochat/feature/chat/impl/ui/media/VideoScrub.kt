package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The seek bar's range: the player's `sliderPos`, 0 at the start of the video and this at its end. */
internal const val SEEK_BAR_END = 1000f

/**
 * Scrubbing a video with its seek bar (ADR 0027). The bar's value is the player's `sliderPos`;
 * while a finger holds the bar the value is the finger's ([scrubTo] → `seekStart`) and the video
 * follows it **live**: once the finger has stayed for [LIVE_SEEK_DELAY_MS] — a tap never does
 * — playback pauses and the player is seeked to the bar's value at most every
 * [LIVE_SEEK_INTERVAL_MS], so the frame under the finger is the one being chosen, as precisely as
 * the finger can place it. When the finger lifts ([finish]) the player is seeked to the final value
 * and plays on if it was playing, unless the finger left it at the very end, where the video has
 * ended. The position the bar's caption shows is kept consistent with the thumb ([positionMillis])
 * — the player's own clock stops when it is paused or has ended, and never knows a finger.
 *
 * Pausing is deferred to the live loop rather than done at the first touch so that a tap seeks once,
 * on release, without a pause–play round trip; it also puts a frame between `pause()` and the first
 * live seek, which matters on iOS, where the player learns it is paused a dispatch later and would
 * otherwise resume playback on completing that seek.
 */
@Stable
internal class VideoScrub(
    private val player: VideoPlayerState,
    private val scope: CoroutineScope,
    private val isForeground: () -> Boolean,
) {

    /** Whether a finger (or a key) holds the bar: its value is the finger's, not the player's. */
    var isScrubbing: Boolean by mutableStateOf(false)
        private set

    /** Whether playback was paused for the scrub and resumes when the finger lifts. */
    var resumesOnRelease: Boolean by mutableStateOf(false)
        private set

    private var live: Job? = null

    /**
     * The position the bar stands for, in milliseconds. The player's clock, which is exact, runs
     * only while the video plays and takes a tick to catch up with a seek — right after a scrub
     * resumes playback it still reads where the finger took the bar — so it is shown only while
     * it agrees with the bar; otherwise (paused, scrubbing, ended, just resumed) the bar's own
     * value is, which is always where the thumb is.
     */
    val positionMillis: Long
        get() {
            val bar = player.sliderPos / SEEK_BAR_END * player.duration
            val clock = player.currentTime
            val agrees = abs(clock - bar) <= CLOCK_TOLERANCE * player.duration
            val seconds = if (player.isPlaying && !isScrubbing && agrees) clock else bar
            return (seconds * MILLIS_PER_SECOND).toLong()
        }

    /** The video's length in milliseconds; 0 until the player knows it. */
    val durationMillis: Long
        get() = (player.duration * MILLIS_PER_SECOND).toLong()

    /** The finger is at [value]: the bar shows it at once and the video follows it live. */
    fun scrubTo(value: Float) {
        player.seekStart(value)
        if (isScrubbing) return
        isScrubbing = true
        live = scope.launch {
            delay(LIVE_SEEK_DELAY_MS)
            if (player.isPlaying) {
                resumesOnRelease = true
                player.pause()
            }
            // Conflated: a seek is in flight for at most the latest value, never a backlog.
            snapshotFlow { player.sliderPos }.collect { position ->
                player.seekTo(position)
                delay(LIVE_SEEK_INTERVAL_MS)
            }
        }
    }

    /** The finger lifted: the video goes to the bar's value and plays on if it was playing. */
    fun finish() {
        if (!isScrubbing) return
        live?.cancel()
        live = null
        isScrubbing = false
        player.seekFinished()
        if (!resumesOnRelease) return
        resumesOnRelease = false
        // At the very end the video has ended; playing again would start it over. A touch the
        // system cancelled because the app left the foreground must not play on in the background.
        if (player.sliderPos < SEEK_BAR_END && isForeground()) player.play()
    }

    /** The play / pause button during a scrub: a video paused for the scrub stays paused after it. */
    fun togglePlayback() {
        when {
            resumesOnRelease -> resumesOnRelease = false
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    private companion object {
        /** How long a finger stays before the video follows it; a tap is over sooner. */
        const val LIVE_SEEK_DELAY_MS = 120L

        /** The least time between two live seeks: the player decodes to each from a keyframe. */
        const val LIVE_SEEK_INTERVAL_MS = 100L

        /** How far, as a share of the length, the player's clock may be from the bar and still be shown. */
        const val CLOCK_TOLERANCE = 2.0 / SEEK_BAR_END

        const val MILLIS_PER_SECOND = 1000.0
    }
}

/** The [VideoScrub] of [player]; a scrub under way when the bar leaves is finished, never left holding. */
@Composable
internal fun rememberVideoScrub(player: VideoPlayerState): VideoScrub {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scrub = remember(player, scope, lifecycle) {
        VideoScrub(player, scope, isForeground = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) })
    }
    DisposableEffect(scrub) {
        onDispose { if (scrub.isScrubbing) scrub.finish() }
    }
    return scrub
}
