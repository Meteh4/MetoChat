@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WaveformTest {

    @Test
    fun levelsAreAveragedIntoBarsScaledToTheLoudest() {
        val bars = Waveform.fromLevels(listOf(0.1f, 0.1f, 0.2f, 0.2f, 0.4f, 0.4f), bars = 3)

        assertEquals(listOf(25, 50, 100), bars)
    }

    @Test
    fun shortRecordingsHaveOneBarPerLevel() {
        assertEquals(listOf(50, 100), Waveform.fromLevels(listOf(0.25f, 0.5f)))
    }

    @Test
    fun longRecordingsHaveTheConfiguredNumberOfBars() {
        val bars = Waveform.fromLevels(List(1_000) { (it % 10) / 10f })

        assertEquals(MessageLimits.WAVEFORM_BARS, bars.size)
        assertTrue(bars.all { it in 0..100 })
        assertEquals(100, bars.max())
    }

    @Test
    fun silenceIsFlat() {
        assertEquals(listOf(0, 0, 0), Waveform.fromLevels(listOf(0f, 0f, 0f)))
    }

    @Test
    fun outOfRangeLevelsAreClamped() {
        assertEquals(listOf(100, 100), Waveform.fromLevels(listOf(3f, 1f)))
        assertEquals(listOf(0, 100), Waveform.fromLevels(listOf(-1f, 0.5f)))
    }

    @Test
    fun noLevelsNoBars() {
        assertTrue(Waveform.fromLevels(emptyList()).isEmpty())
        assertTrue(Waveform.fromLevels(listOf(0.5f), bars = 0).isEmpty())
    }
}
