package com.metoly.metochat.feature.chat.impl.ui.media

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

class AudioRetryResolutionTest {
    private val original = MediaContentUi.Audio(
        isVoice = false,
        fileName = "song.mp3",
        durationMillis = 1_000L,
        details = "",
        waveform = persistentListOf(),
        playableUri = "https://storage.test/signed",
        playbackRevision = 4L,
    )

    @Test
    fun oldUrlAndIntermediateLoadingCannotCompleteAPlayerRetry() {
        assertFalse(audioRetryFinished(null, original))
        assertFalse(audioRetryFinished(4L, original))
        assertFalse(audioRetryFinished(4L, original.copy(playableUri = null, playbackRevision = 0)))
        assertFalse(audioRetryFinished(4L, original.copy(playableUri = null, isUnavailable = true)))
    }

    @Test
    fun newerResolutionOrAnExplicitFailureCompletesRetry() {
        assertTrue(audioRetryFinished(4L, original.copy(playbackRevision = 5L)))
        assertTrue(audioRetryFinished(4L, original.copy(playableUri = null, isUnavailable = true, playbackRevision = 5L)))
        assertFalse(audioRetryFinished(4L, original.copy(playableUri = null, playbackRevision = 5L)))
    }
}
