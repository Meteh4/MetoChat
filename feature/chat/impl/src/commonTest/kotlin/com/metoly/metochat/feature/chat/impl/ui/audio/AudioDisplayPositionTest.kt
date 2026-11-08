@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class AudioDisplayPositionTest {

    @Test
    fun textPositionChangesOnlyAtWholeSecondBoundaries() {
        assertEquals(0L, audioDisplayPositionMillis(0L))
        assertEquals(0L, audioDisplayPositionMillis(999L))
        assertEquals(1_000L, audioDisplayPositionMillis(1_000L))
        assertEquals(1_000L, audioDisplayPositionMillis(1_999L))
        assertEquals(2_000L, audioDisplayPositionMillis(2_000L))
    }

    @Test
    fun negativePositionsUseTheSameZeroFloorAsDurationFormatting() {
        assertEquals(0L, audioDisplayPositionMillis(-1L))
        assertEquals(0L, audioDisplayPositionMillis(Long.MIN_VALUE))
    }

    @Test
    fun hourBoundariesKeepTheWholeSecondValue() {
        assertEquals(3_600_000L, audioDisplayPositionMillis(3_600_999L))
        assertEquals(3_601_000L, audioDisplayPositionMillis(3_601_000L))
    }
}
