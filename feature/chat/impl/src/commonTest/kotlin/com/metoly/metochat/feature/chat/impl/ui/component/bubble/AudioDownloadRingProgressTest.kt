package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioDownloadRingProgressTest {
    @Test
    fun waitingForFirstByteRemainsIndeterminate() {
        assertNull(audioDownloadRingProgress(null))
        assertNull(audioDownloadRingProgress(0f))
    }

    @Test
    fun receivedBytesShowRealProgress() {
        assertEquals(0.001f, audioDownloadRingProgress(0.001f))
        assertEquals(0.5f, audioDownloadRingProgress(0.5f))
        assertEquals(0.999f, audioDownloadRingProgress(0.999f))
    }

    @Test
    fun finishingAndInvalidProgressDoNotClaimCompletion() {
        assertNull(audioDownloadRingProgress(1f))
        assertNull(audioDownloadRingProgress(-1f))
        assertNull(audioDownloadRingProgress(2f))
        assertNull(audioDownloadRingProgress(Float.NaN))
        assertNull(audioDownloadRingProgress(Float.POSITIVE_INFINITY))
    }
}
