@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class VideoFramePollingTest {
    @Test
    fun pausedPlayerPollsWithoutRequestingDisplayFrames() = runTest {
        var frames = 0
        var finished = false
        backgroundScope.launch {
            awaitVideoFrameOpportunity(isPlaying = { false }, awaitDisplayFrame = { frames++ })
            finished = true
        }
        runCurrent()
        advanceTimeBy(PAUSED_FRAME_POLL_MS - 1)
        runCurrent()
        assertFalse(finished)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(finished)
        assertEquals(0, frames)
    }

    @Test
    fun startingPlaybackWakesAPausedPollWithoutWaitingForTheTimeout() = runTest {
        var playing by mutableStateOf(false)
        var finished = false
        backgroundScope.launch {
            awaitVideoFrameOpportunity(isPlaying = { playing }, awaitDisplayFrame = {})
            finished = true
        }
        runCurrent()
        advanceTimeBy(10)
        playing = true
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertTrue(finished)
    }

    @Test
    fun playingPlayerWaitsForTheDisplayFrame() = runTest {
        var finished = false
        backgroundScope.launch {
            awaitVideoFrameOpportunity(isPlaying = { true }, awaitDisplayFrame = { delay(16) })
            finished = true
        }
        runCurrent()
        advanceTimeBy(15)
        runCurrent()
        assertFalse(finished)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(finished)
    }
}
