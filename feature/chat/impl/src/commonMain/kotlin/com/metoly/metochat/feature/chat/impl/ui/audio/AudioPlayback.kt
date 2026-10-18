@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import com.metoly.metochat.feature.chat.impl.platform.playableUri
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayer
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayerState
import io.github.kdroidfilter.composemediaplayer.audio.ErrorListener
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/**
 * Plays voice messages and audio files, one at a time, for one screen (the chat, or one page of
 * the media viewer). The bubble of the playing message ([activeKey]) reads [progress],
 * [positionMillis] and [activeDurationMillis]; other bubbles do not recompose while it plays.
 */
@Stable
internal class AudioPlayback(private val createPlayer: () -> AudioPlayer) {

    // Created on first use: screens that never play a voice message hold no native player.
    private var playerOrNull: AudioPlayer? = null
    private val player: AudioPlayer
        get() = playerOrNull ?: createPlayer().also { created ->
            created.setOnErrorListener(
                object : ErrorListener {
                    override fun onError(message: String?) {
                        Logger.withTag(TAG).w { "Audio playback failed: $message" }
                        stop()
                    }
                },
            )
            playerOrNull = created
        }

    private val playedKeys = mutableStateMapOf<String, Boolean>()

    /** The message being played or paused, `null` when nothing is. */
    var activeKey: String? by mutableStateOf(null)
        private set

    /** The message whose URL is being fetched before it can play. */
    var preparingKey: String? by mutableStateOf(null)
        private set

    var isPlaying: Boolean by mutableStateOf(false)
        private set

    /** 0..1 of the active message. */
    var progress: Float by mutableFloatStateOf(0f)
        private set

    var positionMillis: Long by mutableLongStateOf(0L)
        private set

    /**
     * Length of the active message: the player's once it knows it, before that the one given to
     * [toggle] (0 when unknown, e.g. an audio file whose length could not be read when sent).
     */
    var activeDurationMillis: Long by mutableLongStateOf(0L)
        private set

    private var knownDurationMillis = 0L
    private var pendingSeekFraction: Float? = null
    private var hasStarted = false
    private var waitingTicks = 0
    private var lastRawPositionMillis = -1L
    private var lastRawPositionMark: TimeSource.Monotonic.ValueTimeMark? = null

    /** Whether message [key] has been started at least once during this session. */
    fun hasBeenPlayed(key: String): Boolean = playedKeys[key] == true

    /**
     * A tap on the play button of message [key] (of [durationMillis], 0 when unknown): pauses,
     * resumes, or asks for its URL via [onPrepare] and plays it once [start] is called.
     */
    fun toggle(key: String, durationMillis: Long, onPrepare: () -> Unit) {
        when {
            key == activeKey && isPlaying -> pause()
            key == activeKey -> resume()
            key == preparingKey -> Unit
            else -> {
                stop()
                preparingKey = key
                knownDurationMillis = durationMillis
                onPrepare()
            }
        }
    }

    /** The URL of message [key] is ready. Ignored when the user has moved on to another message. */
    fun start(key: String, uri: String) {
        if (preparingKey != key) return
        preparingKey = null
        activeKey = key
        playedKeys[key] = true
        val initialFraction = pendingSeekFraction?.coerceIn(0f, 1f) ?: 0f
        progress = initialFraction
        positionMillis = (knownDurationMillis * initialFraction).toLong()
        activeDurationMillis = knownDurationMillis
        hasStarted = false
        waitingTicks = 0
        lastRawPositionMillis = positionMillis
        lastRawPositionMark = TimeSource.Monotonic.markNow()
        isPlaying = true
        player.play(playableUri(uri))
    }

    /** Preparing message [key] failed. */
    fun cancelPreparing(key: String) {
        if (preparingKey == key) {
            preparingKey = null
            pendingSeekFraction = null
        }
    }

    /** Jumps to [fraction] (0..1) of the active message. */
    fun seek(key: String, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (key == preparingKey) {
            pendingSeekFraction = clamped
            progress = clamped
            positionMillis = (knownDurationMillis * clamped).toLong()
            return
        }
        if (key != activeKey) return
        val duration = currentDuration()
        if (duration <= 0) {
            pendingSeekFraction = clamped
            progress = clamped
            return
        }
        val target = (duration * clamped).toLong()
        player.seekTo(target)
        positionMillis = target
        lastRawPositionMillis = target
        lastRawPositionMark = TimeSource.Monotonic.markNow()
        progress = clamped
    }

    /**
     * Seeks message [key] to [fraction] if it is already active, or starts playing it from
     * [fraction] when it is ready on this device but not yet active.
     */
    fun seekOrStart(key: String, fraction: Float, durationMillis: Long, onPrepare: () -> Unit) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (key == activeKey || key == preparingKey) {
            seek(key, clamped)
        } else {
            stop()
            pendingSeekFraction = clamped
            preparingKey = key
            knownDurationMillis = durationMillis
            onPrepare()
        }
    }

    fun pause() {
        if (!isPlaying) return
        playerOrNull?.pause()
        isPlaying = false
        lastRawPositionMark = null
    }

    fun stop() {
        if (activeKey != null) playerOrNull?.stop()
        activeKey = null
        isPlaying = false
        progress = 0f
        positionMillis = 0L
        activeDurationMillis = 0L
        pendingSeekFraction = null
        lastRawPositionMillis = -1L
        lastRawPositionMark = null
    }

    private fun resume() {
        lastRawPositionMillis = positionMillis
        lastRawPositionMark = TimeSource.Monotonic.markNow()
        player.play()
        isPlaying = true
    }

    private fun currentDuration(): Long = player.currentDuration()?.takeIf { it > 0 } ?: knownDurationMillis

    /**
     * Mirrors the player's position at ~60fps while playing; extrapolates smoothly with the
     * monotonic clock between coarse native player position updates so waveforms glide continuously.
     */
    suspend fun track() {
        while (true) {
            delay(TICK_MILLIS.milliseconds)
            if (activeKey == null || !isPlaying) continue
            val state = player.currentPlayerState()
            val isBuffering = state == AudioPlayerState.BUFFERING
            val isActivelyPlaying = state == AudioPlayerState.PLAYING
            if (isActivelyPlaying || isBuffering) {
                hasStarted = true
                val duration = currentDuration()
                if (duration != activeDurationMillis) activeDurationMillis = duration
                val queuedSeek = pendingSeekFraction
                if (queuedSeek != null && duration > 0) {
                    pendingSeekFraction = null
                    val target = (duration * queuedSeek).toLong()
                    player.seekTo(target)
                    positionMillis = target
                    lastRawPositionMillis = target
                    lastRawPositionMark = TimeSource.Monotonic.markNow()
                    progress = queuedSeek
                    continue
                }
                val rawPosition = player.currentPosition() ?: 0L
                val smoothPosition = interpolatePosition(rawPosition, duration, isActivelyPlaying)
                positionMillis = smoothPosition
                progress = if (duration > 0) (smoothPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
            } else if (hasStarted) {
                stop()
            } else if (++waitingTicks > START_TIMEOUT_TICKS) {
                Logger.withTag(TAG).w { "Audio playback did not start" }
                stop()
            }
        }
    }

    private fun interpolatePosition(rawPosition: Long, duration: Long, isActivelyPlaying: Boolean): Long {
        if (rawPosition != lastRawPositionMillis) {
            lastRawPositionMillis = rawPosition
            lastRawPositionMark = TimeSource.Monotonic.markNow()
            return if (duration > 0) rawPosition.coerceIn(0L, duration) else rawPosition.coerceAtLeast(0L)
        }
        if (!isActivelyPlaying) {
            lastRawPositionMark = TimeSource.Monotonic.markNow()
            return positionMillis
        }
        val elapsedMillis = lastRawPositionMark?.elapsedNow()?.inWholeMilliseconds?.coerceAtMost(MAX_EXTRAPOLATION_MILLIS) ?: 0L
        val candidate = (lastRawPositionMillis.coerceAtLeast(0L) + elapsedMillis).coerceAtLeast(positionMillis)
        return if (duration > 0) candidate.coerceIn(0L, duration) else candidate
    }

    /** Frees the native player; the instance cannot be used afterward. */
    fun release() {
        stop()
        playerOrNull?.release()
        playerOrNull = null
    }

    private companion object {
        const val TICK_MILLIS = 16L
        const val MAX_EXTRAPOLATION_MILLIS = 250L
        const val START_TIMEOUT_TICKS = 900
        const val TAG = "AudioPlayback"
    }
}

/** An [AudioPlayback] for this screen; released when it leaves composition. */
@Composable
internal fun rememberAudioPlayback(): AudioPlayback {
    val playback = remember { AudioPlayback(createPlayer = ::AudioPlayer) }
    LaunchedEffect(playback) { playback.track() }
    DisposableEffect(playback) {
        onDispose { playback.release() }
    }
    return playback
}
