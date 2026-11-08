@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class AudioSeekBarTest {

    @Test
    fun accessibilitySeekStepsMoveTheCurrentPositionByTenPercent() {
        assertEquals(0.35f, audioSeekTarget(progress = 0.25f, delta = 0.1f), 0.000001f)
        assertEquals(0.15f, audioSeekTarget(progress = 0.25f, delta = -0.1f), 0.000001f)
    }

    @Test
    fun accessibilitySeekStepsClampAtBothEndsOfTheTrack() {
        assertEquals(0f, audioSeekTarget(progress = 0.04f, delta = -0.1f))
        assertEquals(1f, audioSeekTarget(progress = 0.96f, delta = 0.1f))
    }

    @Test
    fun zeroDeltaKeepsTheCurrentPosition() {
        assertEquals(0.63f, audioSeekTarget(progress = 0.63f, delta = 0f))
    }
}
