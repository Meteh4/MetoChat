@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import com.metoly.metochat.feature.chat.impl.ui.component.bubble.audioFormatBadgeLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceWaveformMathTest {

    @Test
    fun waveformFractionClampsPointerToUnitRangeAndGuardsZeroWidth() {
        assertEquals(0f, waveformFractionAt(x = 50f, width = 0f))
        assertEquals(0f, waveformFractionAt(x = -12f, width = 200f))
        assertEquals(0.25f, waveformFractionAt(x = 50f, width = 200f))
        assertEquals(1f, waveformFractionAt(x = 240f, width = 200f))
    }

    @Test
    fun waveformBarIndexMapsUnitFractionAcrossAvailableBars() {
        assertEquals(0, waveformBarIndexAt(fraction = 0.5f, barCount = 0))
        assertEquals(0, waveformBarIndexAt(fraction = 0.5f, barCount = 1))
        assertEquals(0, waveformBarIndexAt(fraction = 0f, barCount = 21))
        assertEquals(10, waveformBarIndexAt(fraction = 0.5f, barCount = 21))
        assertEquals(20, waveformBarIndexAt(fraction = 1f, barCount = 21))
    }

    @Test
    fun sampleWaveformSmoothInterpolatesCosineBetweenSamples() {
        assertEquals(0f, sampleWaveformSmooth(emptyList(), slotIndex = 0, slotCount = 10))
        assertEquals(0.5f, sampleWaveformSmooth(listOf(50), slotIndex = 3, slotCount = 10))
        val start = sampleWaveformSmooth(listOf(0, 100), slotIndex = 0, slotCount = 5)
        val mid = sampleWaveformSmooth(listOf(0, 100), slotIndex = 2, slotCount = 5)
        val end = sampleWaveformSmooth(listOf(0, 100), slotIndex = 4, slotCount = 5)
        assertEquals(0f, start)
        assertTrue(mid in 0.49f..0.51f)
        assertEquals(1f, end)
    }

    @Test
    fun audioFormatBadgeExtractsExtensionOrFallsBackToMimeSubtype() {
        assertEquals("MP3", audioFormatBadgeLabel("song.mp3", "audio/mpeg"))
        assertEquals("FLAC", audioFormatBadgeLabel("studio.track.flac", null))
        assertEquals("MP3", audioFormatBadgeLabel("recording_without_ext", "audio/mpeg"))
        assertEquals("M4A", audioFormatBadgeLabel("voice_clip", "audio/mp4"))
        assertEquals("WAV", audioFormatBadgeLabel("sample", "audio/x-wav"))
        assertNull(audioFormatBadgeLabel("unknown", null))
    }
}
