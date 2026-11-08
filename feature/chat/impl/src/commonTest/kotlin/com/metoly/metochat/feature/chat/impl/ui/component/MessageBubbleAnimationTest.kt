@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import kotlin.test.Test
import kotlin.test.assertEquals

class MessageBubbleAnimationTest {

    @Test
    fun standardJumpHighlightKeepsItsTwoBeatDuration() {
        assertEquals(640, jumpPulseDurationMillis(reduceMotion = false))
    }

    @Test
    fun reducedMotionKeepsOneHalfLengthPulse() {
        assertEquals(320, jumpPulseDurationMillis(reduceMotion = true))
    }
}
