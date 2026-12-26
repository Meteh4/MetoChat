@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SwipeReplyProgressTest {

    @Test
    fun dragDistanceIsBoundedAndCannotMoveAgainstTheReplyDirection() {
        val progress = SwipeReplyProgress()
        progress.begin()

        assertFalse(progress.dragBy(deltaPx = -20f, thresholdPx = 56f, maxTravelPx = 128f))
        assertEquals(0f, progress.distancePx)
        assertTrue(progress.dragBy(deltaPx = 500f, thresholdPx = 56f, maxTravelPx = 128f))
        assertEquals(128f, progress.distancePx)
        assertTrue(progress.shouldReply(thresholdPx = 56f))
    }

    @Test
    fun thresholdCrossingIsReportedOnlyOncePerGesture() {
        val progress = SwipeReplyProgress()
        progress.begin()

        assertFalse(progress.dragBy(deltaPx = 20f, thresholdPx = 56f, maxTravelPx = 128f))
        assertTrue(progress.dragBy(deltaPx = 40f, thresholdPx = 56f, maxTravelPx = 128f))
        assertFalse(progress.dragBy(deltaPx = -20f, thresholdPx = 56f, maxTravelPx = 128f))
        assertFalse(progress.dragBy(deltaPx = 20f, thresholdPx = 56f, maxTravelPx = 128f))
        assertTrue(progress.shouldReply(thresholdPx = 56f))

        progress.begin()
        assertTrue(progress.dragBy(deltaPx = 56f, thresholdPx = 56f, maxTravelPx = 128f))
    }

    @Test
    fun aDragStartingAtAnOffsetCanReverseTowardRest() {
        val progress = SwipeReplyProgress()
        progress.begin(minimumDistancePx = -40f)

        assertFalse(progress.shouldReply(thresholdPx = 56f))
        assertFalse(progress.dragBy(deltaPx = -24f, thresholdPx = 56f, maxTravelPx = 128f))
        assertEquals(-24f, progress.distancePx)
        assertFalse(progress.shouldReply(thresholdPx = 56f))
        assertFalse(progress.dragBy(deltaPx = -500f, thresholdPx = 56f, maxTravelPx = 128f))
        assertEquals(-40f, progress.distancePx)
    }

    @Test
    fun dragDirectionFollowsLayoutEndInLeftToRightAndRightToLeftLayouts() {
        assertEquals(12f, towardLayoutEndDelta(deltaPx = 12f, isRtl = false))
        assertEquals(12f, towardLayoutEndDelta(deltaPx = -12f, isRtl = true))
        assertEquals(-12f, towardLayoutEndDelta(deltaPx = -12f, isRtl = false))
        assertEquals(-12f, towardLayoutEndDelta(deltaPx = 12f, isRtl = true))
    }

    @Test
    fun visualOffsetAppliesRubberBandResistanceAndRemainsBounded() {
        assertEquals(0f, resistedReplyOffset(-8f, thresholdPx = 64f, maxOffsetPx = 88f))
        assertEquals(64f, resistedReplyOffset(64f, thresholdPx = 64f, maxOffsetPx = 88f))
        assertEquals(76f, resistedReplyOffset(104f, thresholdPx = 64f, maxOffsetPx = 88f))
        assertEquals(88f, resistedReplyOffset(1_000f, thresholdPx = 64f, maxOffsetPx = 88f))
    }
}
