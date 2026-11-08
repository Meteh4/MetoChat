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
 * the media viewer). The active bubble reads smooth [progress] for its waveform and
 * [displayPositionMillis] for its once-per-second label; [positionMillis] retains full resolution.
 * Other bubbles do not recompose while playback advances.
 */
internal fun audioDisplayPositionMillis(positionMillis: Long): Long =
    positionMillis.coerceAtLeast(0L) / 1_000L * 1_000L

@Stable
internal class AudioPlayback(private val createPlayer: () -> AudioPlayer) {

    // Created on first use: screens that never play a voice message hold no native player.
    private var playerOrNull: AudioPlayer? = null
    private val player: AudioPlayer
        get() = playerOrNull ?: createPlayer().also { created ->
            created.setOnErrorListener(
                object : ErrorListener {
                    override fun onError(message: String?) {
                        // Player messages may contain a signed URL; never log them.
                        Logger.withTag(TAG).w { "Audio playback failed" }
                        activeKey?.let(::reportFailure)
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

    /** Last item whose native playback failed, distinct from URL-resolution failure. */
    var failedKey: String? by mutableStateOf(null)
        private set

    fun clearFailure(key: String) {
        if (failedKey == key) failedKey = null
    }

    internal fun reportFailure(key: String) {
        if (key != activeKey && key != preparingKey) return
        stop()
        failedKey = key
    }

    /** 0..1 of the active message. */
    var progress: Float by mutableFloatStateOf(0f)
        private set

    /** Full-resolution clock position used to derive playback progress; the UI does not observe it. */
    private var positionMillis: Long = 0L

    /** Whole-second position for text labels; the waveform continues to use smooth [progress]. */
    var displayPositionMillis: Long by mutableLongStateOf(0L)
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

    /** The smooth position: the players' own clocks are too coarse or too jumpy to show (ADR 0031). */
    private val clock = AudioProgressClock()
    private val tickSource = TimeSource.Monotonic.markNow()
    private fun nowMillis(): Long = tickSource.elapsedNow().inWholeMilliseconds

    /** Whether message [key] has been started at least once during this session. */
    fun hasBeenPlayed(key: String): Boolean = playedKeys[key] == true

    /**
     * A tap on the play button of message [key] (of [durationMillis], 0 when unknown): pauses,
     * resumes, or asks for its URL via [onPrepare] and plays it once [start] is called.
     */
    fun toggle(key: String, durationMillis: Long, onPrepare: () -> Unit) {
        clearFailure(key)
        when (key) {
            activeKey -> if (isPlaying) pause() else resume()
            preparingKey -> Unit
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
        activeDurationMillis = knownDurationMillis
        hasStarted = false
        waitingTicks = 0
        clock.reset(positionMillis = (knownDurationMillis * initialFraction).toLong(), nowMillis = nowMillis())
        updatePosition(clock.positionMillis)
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
            clock.reset(positionMillis = (knownDurationMillis * clamped).toLong(), nowMillis = nowMillis())
            updatePosition(clock.positionMillis)
            return
        }
        if (key != activeKey) return
        val duration = currentDuration()
        if (duration <= 0) {
            pendingSeekFraction = clamped
            progress = clamped
            clock.reset(positionMillis = (knownDurationMillis * clamped).toLong(), nowMillis = nowMillis())
            updatePosition(clock.positionMillis)
            return
        }
        val target = (duration * clamped).toLong()
        player.seekTo(target)
        clock.seekTo(targetMillis = target, nowMillis = nowMillis())
        updatePosition(clock.positionMillis)
        progress = clamped
    }

    /**
     * Seeks message [key] to [fraction] if it is already active, or starts playing it from
     * [fraction] when it is ready on this device but not yet active.
     */
    fun seekOrStart(key: String, fraction: Float, durationMillis: Long, onPrepare: () -> Unit) {
        clearFailure(key)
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
        clock.hold(nowMillis())
    }

    fun stop() {
        val hadActivePlayer = activeKey != null
        activeKey = null
        preparingKey = null
        if (hadActivePlayer) playerOrNull?.stop()
        isPlaying = false
        progress = 0f
        activeDurationMillis = 0L
        pendingSeekFraction = null
        clock.reset(positionMillis = 0L, nowMillis = nowMillis())
        updatePosition(clock.positionMillis)
    }

    private fun resume() {
        clock.hold(nowMillis())
        player.play()
        isPlaying = true
    }

    private fun updatePosition(positionMillis: Long) {
        this.positionMillis = positionMillis
        val displayPosition = audioDisplayPositionMillis(positionMillis)
        if (displayPositionMillis != displayPosition) displayPositionMillis = displayPosition
    }

    private fun currentDuration(): Long = player.currentDuration()?.takeIf { it > 0 } ?: knownDurationMillis

    /**
     * Mirrors the player at ~60fps while playing: the position runs smoothly at 1x through
     * [AudioProgressClock] (the players' own clocks are whole seconds on iOS and lag behind a
     * seek on every platform), bounded by the player's samples.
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
                    clock.seekTo(targetMillis = target, nowMillis = nowMillis())
                } else {
                    clock.tick(
                        nowMillis = nowMillis(),
                        sampleMillis = player.currentPosition(),
                        isAdvancing = isActivelyPlaying,
                        durationMillis = duration,
                    )
                }
                updatePosition(clock.positionMillis)
                progress = if (duration > 0) (positionMillis.toFloat() / duration).coerceIn(0f, 1f) else 0f
            } else if (hasStarted) {
                stop()
            } else if (++waitingTicks > START_TIMEOUT_TICKS) {
                Logger.withTag(TAG).w { "Audio playback did not start" }
                activeKey?.let(::reportFailure)
            }
        }
    }

    /** Frees the native player; the instance cannot be used afterward. */
    fun release() {
        stop()
        playerOrNull?.release()
        playerOrNull = null
    }

    private companion object {
        const val TICK_MILLIS = 16L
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
