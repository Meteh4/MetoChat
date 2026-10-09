package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import com.metoly.metochat.feature.chat.impl.platform.playableUri
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayer
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayerState
import io.github.kdroidfilter.composemediaplayer.audio.ErrorListener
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
    private var hasStarted = false
    private var waitingTicks = 0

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
        progress = 0f
        positionMillis = 0L
        activeDurationMillis = knownDurationMillis
        hasStarted = false
        waitingTicks = 0
        isPlaying = true
        player.play(playableUri(uri))
    }

    /** Preparing message [key] failed. */
    fun cancelPreparing(key: String) {
        if (preparingKey == key) preparingKey = null
    }

    /** Jumps to [fraction] (0..1) of the active message. */
    fun seek(key: String, fraction: Float) {
        if (key != activeKey) return
        val duration = currentDuration()
        if (duration <= 0) return
        val target = (duration * fraction.coerceIn(0f, 1f)).toLong()
        player.seekTo(target)
        positionMillis = target
        progress = fraction.coerceIn(0f, 1f)
    }

    fun pause() {
        if (!isPlaying) return
        playerOrNull?.pause()
        isPlaying = false
    }

    fun stop() {
        if (activeKey != null) playerOrNull?.stop()
        activeKey = null
        isPlaying = false
        progress = 0f
        positionMillis = 0L
        activeDurationMillis = 0L
    }

    private fun resume() {
        player.play()
        isPlaying = true
    }

    private fun currentDuration(): Long = player.currentDuration()?.takeIf { it > 0 } ?: knownDurationMillis

    /** Mirrors the player's position while playing; resets when the message ends or fails. */
    suspend fun track() {
        while (true) {
            delay(TICK_MILLIS)
            if (activeKey == null || !isPlaying) continue
            val state = player.currentPlayerState()
            val playing = state == AudioPlayerState.PLAYING || state == AudioPlayerState.BUFFERING
            if (playing) {
                hasStarted = true
                val duration = currentDuration()
                if (duration != activeDurationMillis) activeDurationMillis = duration
                val position = player.currentPosition() ?: 0L
                positionMillis = position
                progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            } else if (hasStarted) {
                // Not paused by the user, so the message has ended.
                stop()
            } else if (++waitingTicks > START_TIMEOUT_TICKS) {
                Logger.withTag(TAG).w { "Audio playback did not start" }
                stop()
            }
        }
    }

    /** Frees the native player; the instance cannot be used afterwards. */
    fun release() {
        stop()
        playerOrNull?.release()
        playerOrNull = null
    }

    private companion object {
        const val TICK_MILLIS = 100L
        const val START_TIMEOUT_TICKS = 150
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
