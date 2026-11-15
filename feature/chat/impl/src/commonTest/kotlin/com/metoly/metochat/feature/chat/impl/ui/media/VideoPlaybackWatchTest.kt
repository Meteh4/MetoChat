@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import io.github.kdroidfilter.composemediaplayer.InitialPlayerState
import io.github.kdroidfilter.composemediaplayer.SubtitleTrack
import io.github.kdroidfilter.composemediaplayer.VideoMetadata
import io.github.kdroidfilter.composemediaplayer.VideoPlayerError
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import io.github.vinceglb.filekit.PlatformFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class VideoPlaybackWatchTest {
    @Test
    fun pausedSeekStopsPollingWithoutTreatingTheOldClockAsTheTarget() = runTest {
        val player = FakeVideoPlayer()
        val playback = VideoPlayback(player, backgroundScope, isForeground = { true })
        var frames = 0L
        val frameClock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                frames++
                return onFrame(frames * 16_000_000L)
            }
        }
        backgroundScope.launch(frameClock) { playback.follow() }
        playback.jumpTo(0.5f)
        runCurrent()
        assertTrue(playback.awaitsClock)
        advanceTimeBy(2_100)
        runCurrent()
        assertFalse(playback.awaitsClock)
        assertEquals(0.5f, playback.fraction, 0.001f)
        val stoppedAt = frames
        advanceTimeBy(500)
        runCurrent()
        assertEquals(stoppedAt, frames)

        // If the platform lands later, the next play picks up its actual reported clock.
        player.currentTime = 48.0
        player.play()
        // The follow loop is parked in `snapshotFlow { player.isPlaying || awaitsClock }`, and a state
        // write only reaches it once the snapshot system sends its apply notifications — the same nudge
        // `VideoFramePollingTest` gives. Without it the loop waits for a frame the virtual clock never
        // drives, and the test measures its own harness rather than the watchdog.
        Snapshot.sendApplyNotifications()
        advanceTimeBy(50)
        runCurrent()
        assertEquals(0.48f, playback.fraction, 0.001f)
    }

    @Test
    fun scrubAfterASeekIsNotOverwrittenByItsWatchdog() = runTest {
        val playback = VideoPlayback(FakeVideoPlayer(), backgroundScope, isForeground = { true })
        playback.jumpTo(0.2f)
        runCurrent()
        advanceTimeBy(1_000)
        playback.scrubTo(0.7f)
        runCurrent()
        advanceTimeBy(1_500)
        runCurrent()
        assertFalse(playback.awaitsClock)
        assertEquals(0.7f, playback.fraction, 0.001f)
    }

    @Test
    fun pausedTrimLoopAlsoStopsWatchingAStalledClock() = runTest {
        val player = FakeVideoPlayer()
        val playback = VideoPlayback(player, backgroundScope, isForeground = { true })
        val frameClock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        }
        playback.window = PlaybackWindow(20_000, 40_000)
        player.currentTime = 41.0
        player.play()
        backgroundScope.launch(frameClock) { playback.follow() }
        advanceTimeBy(50)
        runCurrent()
        assertTrue(playback.awaitsClock)
        assertEquals(0.2f, playback.fraction, 0.001f)
        player.pause()
        advanceTimeBy(2_100)
        runCurrent()
        assertFalse(playback.awaitsClock)
        assertEquals(0.2f, playback.fraction, 0.001f)
    }

    @Test
    fun anOlderTimeoutCannotStopWatchingANewerSeek() = runTest {
        val playback = VideoPlayback(FakeVideoPlayer(), backgroundScope, isForeground = { true })
        playback.jumpTo(0.2f)
        runCurrent()
        advanceTimeBy(1_000)
        playback.jumpTo(0.8f)
        runCurrent()
        advanceTimeBy(1_100)
        runCurrent()
        assertTrue(playback.awaitsClock)
        assertEquals(0.8f, playback.fraction, 0.001f)
        advanceTimeBy(1_000)
        runCurrent()
        assertFalse(playback.awaitsClock)
        assertEquals(0.8f, playback.fraction, 0.001f)
    }
}

/** Reports a clock that does not move on seek, as a paused platform player can. */
private class FakeVideoPlayer : VideoPlayerState {
    override val hasMedia: Boolean = true
    override var isPlaying: Boolean by mutableStateOf(false)
    override val isLoading: Boolean = false
    override var volume: Float = 1f
    override var sliderPos: Float = 0f
    override var userDragging: Boolean = false
    override var loop: Boolean = false
    override var playbackSpeed: Float = 1f
    override var onPlaybackEnded: (() -> Unit)? = null
    override var onRestart: (() -> Unit)? = null
    override val positionText: String = ""
    override val durationText: String = ""
    override var currentTime: Double by mutableStateOf(0.0)
    override val duration: Double = 100.0
    override var isFullscreen: Boolean = false
    override val aspectRatio: Float = 1f
    override val error: VideoPlayerError? = null
    override val metadata = VideoMetadata()
    override var subtitlesEnabled: Boolean = false
    override var currentSubtitleTrack: SubtitleTrack? = null
    override val availableSubtitleTracks: MutableList<SubtitleTrack> = mutableListOf()
    override var subtitleTextStyle: TextStyle = TextStyle.Default
    override var subtitleBackgroundColor: Color = Color.Transparent
    override fun play() { isPlaying = true }
    override fun pause() { isPlaying = false }
    override fun stop() { isPlaying = false }
    override fun seekTo(value: Float) = Unit
    override fun toggleFullscreen() = Unit
    override fun openUri(uri: String, initializeplayerState: InitialPlayerState) = Unit
    override fun openFile(file: PlatformFile, initializeplayerState: InitialPlayerState) = Unit
    override fun clearError() = Unit
    override fun selectSubtitleTrack(track: SubtitleTrack?) = Unit
    override fun disableSubtitles() = Unit
    override fun dispose() = Unit
}
