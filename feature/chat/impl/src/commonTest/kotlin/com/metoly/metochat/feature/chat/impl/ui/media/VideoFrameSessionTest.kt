package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoFrameSessionTest {
    @Test
    fun sourceReplacementAndBothRetryPathsProduceNewSessionKeys() {
        val original = VideoFrameSessionKey("video", revision = 0, localRetry = 0)
        assertNotEquals(original, original.copy(uri = "other"))
        assertNotEquals(original, original.copy(revision = 1))
        assertNotEquals(original, original.copy(localRetry = 1))
        assertEquals(original, VideoFrameSessionKey("video", revision = 0, localRetry = 0))
    }

    @Test
    fun oldSessionCallbacksCannotMarkTheReplacementReady() {
        val old = VideoFrameSession()
        val replacement = VideoFrameSession()
        old.report(true, Size(1920f, 1080f))
        assertTrue(old.hasFrame)
        assertFalse(replacement.hasFrame)
        assertNull(replacement.size)
        replacement.report(true, Size(1080f, 1920f))
        assertEquals(Size(1080f, 1920f), replacement.size)
        replacement.reset()
        assertFalse(replacement.hasFrame)
        assertNull(replacement.size)
    }
}
