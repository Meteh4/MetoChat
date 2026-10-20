@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.ui.unit.IntRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MessageBurstsTest {

    private val bubble = IntRect(0, 0, 240, 80)

    @Test
    fun theSameMessageAlwaysBurstsTheSameWay() {
        assertEquals(burstFragments("msg-1", bubble), burstFragments("msg-1", bubble))
    }

    @Test
    fun differentMessagesScatterDifferently() {
        assertNotEquals(burstFragments("msg-1", bubble), burstFragments("msg-2", bubble))
    }

    @Test
    fun smallBubblesBreakIntoFewerPieces() {
        assertEquals(7, burstPieceCount(IntRect(0, 0, 200, 40)))
        assertTrue(burstPieceCount(bubble) > burstPieceCount(IntRect(0, 0, 200, 40)))
        assertEquals(14, burstPieceCount(IntRect(0, 0, 2000, 2000)))
    }

    @Test
    fun theConversationOpeningBurstsNothing() {
        val bursts = MessageBursts()
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        assertTrue(bursts.active.isEmpty())
    }

    @Test
    fun aDeletedBubbleBurstsOnceAtItsBounds() {
        val bursts = MessageBursts()
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        bursts.update(emptyList())
        val burst = bursts.active.single()
        assertEquals(bubble, burst.bounds)
        assertEquals(true, burst.isMine)
        assertEquals(burstFragments("a", bubble), burst.fragments)
        // A later frame with nothing new must not pop it again.
        bursts.update(emptyList())
        assertEquals(1, bursts.active.size)
    }

    @Test
    fun stickersAndUntrackedRowsDoNotBurst() {
        val bursts = MessageBursts()
        bursts.track("sticker", bubble)
        bursts.update(
            listOf(
                BurstRow(key = "sticker", poppable = false, isMine = true),
                BurstRow(key = "untracked", poppable = true, isMine = true),
            ),
        )
        bursts.update(emptyList())
        assertTrue(bursts.active.isEmpty())
    }

    @Test
    fun deletingSeveralAtOnceStaggersTheirPops() {
        val bursts = MessageBursts()
        bursts.track("a", bubble)
        bursts.track("b", bubble)
        bursts.update(
            listOf(
                BurstRow(key = "a", poppable = true, isMine = true),
                BurstRow(key = "b", poppable = true, isMine = false),
            ),
        )
        bursts.update(emptyList())
        assertEquals(listOf(0L, 35L), bursts.active.map { it.staggerMs })
    }

    @Test
    fun retiringABurstRemovesOnlyThatOne() {
        val bursts = MessageBursts()
        bursts.track("a", bubble)
        bursts.track("b", bubble)
        bursts.update(
            listOf(
                BurstRow(key = "a", poppable = true, isMine = true),
                BurstRow(key = "b", poppable = true, isMine = true),
            ),
        )
        bursts.update(emptyList())
        bursts.retire(bursts.active.first().id)
        assertEquals(1, bursts.active.size)
    }

    @Test
    fun aPieceStartsOnItsBubbleWholeAndOpaque() {
        val fragment = fragment(delay = 0f)
        val pose = fragment.pose(0f)
        assertEquals(fragment.originX, pose.x)
        assertEquals(fragment.originY, pose.y)
        assertEquals(fragment.radius, pose.radius)
        assertEquals(1f, pose.alpha)
    }

    @Test
    fun aPieceIsGoneWhenTheBurstEnds() {
        val pose = fragment(delay = 0f).pose(1f)
        assertEquals(0f, pose.radius)
        assertEquals(0f, pose.alpha)
    }

    @Test
    fun piecesShrinkAndFadeMonotonically() {
        val pose = fragment(delay = 0f)
        val early = pose.pose(0.2f)
        val middle = pose.pose(0.5f)
        val late = pose.pose(0.8f)
        assertTrue(early.radius > middle.radius && middle.radius > late.radius)
        assertTrue(early.alpha > middle.alpha && middle.alpha > late.alpha)
    }

    @Test
    fun aDelayedPieceWaitsForItsWave() {
        val fragment = fragment(delay = 0.2f)
        val pose = fragment.pose(0.1f)
        assertEquals(fragment.originX, pose.x)
        assertEquals(fragment.originY, pose.y)
        assertEquals(1f, pose.alpha)
    }

    private fun fragment(delay: Float) = BurstFragment(
        originX = 10f,
        originY = 20f,
        travelX = 40f,
        travelY = -12f,
        radius = 6f,
        delay = delay,
        lift = 8f,
        alpha = 1f,
    )
}
