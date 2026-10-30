package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Guards the cancellation contract AudioPage uses on page exit and backgrounding, without a native player. */
class AudioPagePreparationTest {
    @Test
    fun cancelledPreparationIgnoresALatePlayableUri() {
        val playback = AudioPlayback(createPlayer = { error("A departed page must not create a player") })
        playback.toggle("voice", 5_000L, onPrepare = {})
        assertEquals("voice", playback.preparingKey)

        playback.pause()
        playback.cancelPreparing("voice")
        playback.start("voice", "late-uri")

        assertNull(playback.activeKey)
        assertNull(playback.preparingKey)
        assertFalse(playback.isPlaying)
    }

    @Test
    fun returningAfterCancellationRequiresAnExplicitNewPlayRequest() {
        val playback = AudioPlayback(createPlayer = { error("Resolving a URL must not create a native player") })
        var requests = 0
        playback.toggle("audio", 5_000L, onPrepare = { requests++ })
        playback.cancelPreparing("audio")
        playback.toggle("audio", 5_000L, onPrepare = { requests++ })

        assertEquals(2, requests)
        assertEquals("audio", playback.preparingKey)
        assertFalse(playback.isPlaying)
    }
}
