package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A video's playback as the viewer shows it: the seek bar's position, who it belongs to, and
 * scrubbing (ADR 0027). The bar's position is the app's, **never the player's own slider state**:
 * the players keep theirs in ways that leave it stale, frozen or a tick behind — on Android it
 * stops with the clock when the video is paused or has ended, on iOS it is not written while a
 * seek loads and the flag that says so can stay set — so [fraction] is computed here from the
 * only facts both players keep honestly: the clock (`currentTime`, written while the video
 * plays and, on iOS, when a seek lands), the length, whether the video plays, and the end.
 *
 * The position has an owner. While a finger holds the bar it is the **finger's**, and the video
 * follows it live: once the finger has stayed for [LIVE_SEEK_DELAY_MS] — a tap never does —
 * playback pauses and the player is seeked to the bar at most every [LIVE_SEEK_INTERVAL_MS], so
 * the frame under the finger is the one being chosen. When the finger lifts the player is seeked
 * to the final value and the position is **pending**: it keeps the finger's value until the
 * player's clock has moved on from what it read before the seek — the clock never changes except
 * by playing or by a seek landing, so the first change is the seek's or playback resumed from it,
 * and nothing the player still reports from before the seek can reach the bar. Then the position
 * is the **player's**, read from its clock every frame while it plays, or the end once it has
 * ended. A paused player whose clock never moves leaves the position pending, which is exactly
 * where the thumb is; no timeout ever hands the bar to a clock that did not move.
 */
@Stable
internal class VideoPlayback(
    val player: VideoPlayerState,
    private val scope: CoroutineScope,
    private val isForeground: () -> Boolean,
) {
    /** The seek bar's position: 0 at the start of the video, 1 at its end. */
    var fraction: Float by mutableFloatStateOf(0f)
        private set

    /** Whether playback was paused for the scrub and resumes when the finger lifts. */
    var resumesOnRelease: Boolean by mutableStateOf(false)
        private set

    private var owner: Owner by mutableStateOf<Owner>(Owner.Player)
    private var ended = false
    private var live: Job? = null

    /** Whether the video plays — a video paused for a scrub still does: it plays on when the finger lifts. */
    val isPlaying: Boolean
        get() = player.isPlaying || resumesOnRelease

    /** The position in milliseconds: always the bar's, so the caption and the thumb agree. */
    val positionMillis: Long
        get() = (fraction * player.duration * MILLIS_PER_SECOND).toLong()

    /** The video's length in milliseconds; 0 until the player knows it. */
    val durationMillis: Long
        get() = (player.duration * MILLIS_PER_SECOND).toLong()

    /** The finger is at [value]: the bar shows it at once and the video follows it live. */
    fun scrubTo(value: Float) {
        fraction = value
        ended = false
        if (owner === Owner.Finger) return
        owner = Owner.Finger
        live = scope.launch { followLive() }
    }

    private suspend fun followLive() {
        delay(LIVE_SEEK_DELAY_MS)
        if (player.isPlaying) {
            resumesOnRelease = true
            player.pause()
            // A seek made before the player knows it is paused plays on when it completes (iOS).
            withTimeoutOrNull(PAUSE_TIMEOUT_MS) { snapshotFlow { player.isPlaying }.first { !it } }
        }
        // Conflated: a seek is in flight for at most the latest value, never a backlog.
        snapshotFlow { fraction }.collect { value ->
            player.seekTo(value * SEEK_RANGE)
            delay(LIVE_SEEK_INTERVAL_MS)
        }
    }

    /** The finger lifted: the video goes to the bar's value and plays on if it was playing. */
    fun finish() {
        if (owner !== Owner.Finger) return
        live?.cancel()
        live = null
        ended = false
        val target = fraction
        owner = Owner.Pending(clockBefore = player.currentTime)
        player.seekTo(target * SEEK_RANGE)
        if (!resumesOnRelease) return
        resumesOnRelease = false
        // At the end the video has ended and playing would start it over (both players do, iOS
        // already from a frame before the end); a touch the system cancelled because the app left
        // the foreground must not play on in the background.
        val remaining = (1f - target) * player.duration
        if (remaining > END_GUARD_SECONDS && isForeground()) player.play()
    }

    /** The play / pause button during a scrub: a video paused for the scrub stays paused after it. */
    fun togglePlayback() {
        when {
            resumesOnRelease -> resumesOnRelease = false
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    /**
     * Keeps [fraction] at the player's clock: every frame while the video plays or a seek is
     * pending, otherwise not at all — a paused video's clock does not move. Runs for the life of
     * the player ([rememberVideoPlayback]).
     */
    suspend fun follow() {
        player.onPlaybackEnded = {
            ended = true
            if (owner !== Owner.Finger) {
                owner = Owner.Player
                fraction = 1f
            }
        }
        try {
            while (true) {
                if (player.isPlaying || owner is Owner.Pending) {
                    withFrameMillis { }
                    sample()
                } else {
                    snapshotFlow { player.isPlaying || owner is Owner.Pending }.first { it }
                }
            }
        } finally {
            player.onPlaybackEnded = null
            live?.cancel()
        }
    }

    private fun sample() {
        val clock = player.currentTime
        val length = player.duration
        if (player.isPlaying) ended = false
        when (val now = owner) {
            Owner.Finger -> return
            is Owner.Pending -> {
                // Still what the player read before the seek: it has not landed, nothing has played.
                if (clock.isNaN() || clock == now.clockBefore) return
                owner = Owner.Player
            }
            Owner.Player -> Unit
        }
        fraction = when {
            ended -> 1f
            length > 0 && !clock.isNaN() -> (clock / length).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }
    }

    private sealed interface Owner {
        data object Finger : Owner

        /** Seeked, not yet seen there: [clockBefore] is the clock as it read before the seek. */
        data class Pending(val clockBefore: Double) : Owner

        data object Player : Owner
    }

    private companion object {
        /** The player's seek range: `seekTo` takes 0 at the start of the video and this at its end. */
        const val SEEK_RANGE = 1000f

        /** With less than this left to play the finger has left the video at its end. */
        const val END_GUARD_SECONDS = 0.1

        /** How long a finger stays before the video follows it; a tap is over sooner. */
        const val LIVE_SEEK_DELAY_MS = 120L

        /** The least time between two live seeks: the player decodes to each from a keyframe. */
        const val LIVE_SEEK_INTERVAL_MS = 100L

        /** The most the first live seek waits for the player to know it is paused. */
        const val PAUSE_TIMEOUT_MS = 300L

        const val MILLIS_PER_SECOND = 1000.0
    }
}

/** The [VideoPlayback] of [player], following its clock for as long as the player lives. */
@Composable
internal fun rememberVideoPlayback(player: VideoPlayerState): VideoPlayback {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val playback = remember(player, scope, lifecycle) {
        VideoPlayback(player, scope, isForeground = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) })
    }
    LaunchedEffect(playback) { playback.follow() }
    return playback
}
