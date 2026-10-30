@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MessageBurstsTest {

    private val bubble = IntRect(0, 0, 240, 80)
    private val corner = 24f

    private fun shards(key: String = "msg-1", bounds: IntRect = bubble) =
        burstShards(key, bounds, corner)

    @Test
    fun theSameMessageAlwaysBurstsTheSameWay() {
        assertEquals(shards("msg-1"), shards("msg-1"))
    }

    @Test
    fun differentMessagesScatterDifferently() {
        assertNotEquals(shards("msg-1"), shards("msg-2"))
    }

    @Test
    fun smallBubblesComeApartIntoFewerPieces() {
        assertTrue(burstPieceCount(IntRect(0, 0, 200, 40)) < burstPieceCount(bubble))
        assertTrue(burstPieceCount(IntRect(0, 0, 2000, 2000)) >= burstPieceCount(bubble))
        // Two pieces per sector, and the sector count stays inside the declared bounds.
        val pieces = shards().size
        assertTrue(pieces >= 16 && pieces <= 28, "unexpected piece count: $pieces")
    }

    @Test
    fun thePiecesTileTheBubbleTheyComeFrom() {
        // The first frame of the burst must be indistinguishable from the bubble that just left:
        // the pieces cover its rounded rectangle, not just a circle around it.
        // The fan's chords cut the four rounded corners a little, so a few percent is expected;
        // everything else — every straight edge — is covered exactly.
        val coverage = burstCoverage(shards(), bubble, corner)
        assertTrue(coverage > 0.95f, "the pieces cover only $coverage of the bubble")
        assertTrue(coverage <= 1.01f, "the pieces cover more than the bubble: $coverage")
    }

    @Test
    fun noPieceStartsOutsideTheBubble() {
        for (shard in shards()) {
            for (point in shard.points) {
                assertTrue(
                    point.x >= bubble.left - 1f && point.x <= bubble.right + 1f &&
                        point.y >= bubble.top - 1f && point.y <= bubble.bottom + 1f,
                    "a piece starts at $point, outside $bubble",
                )
            }
        }
    }

    @Test
    fun theBubbleKeepsItsOwnLightOnEveryPiece() {
        // Pieces above and left of the centre are lit, pieces below and right are shaded; a burst
        // of identically coloured pieces reads as confetti, not as the bubble coming apart.
        val top = shards().filter { it.pivot.y < bubble.height / 2f }
        val bottom = shards().filter { it.pivot.y > bubble.height / 2f }
        assertTrue(top.isNotEmpty() && bottom.isNotEmpty())
        assertTrue(top.map { it.tint }.average() > bottom.map { it.tint }.average())
    }

    @Test
    fun aPieceStartsWholeAndOpaque() {
        val shard = shards().first()
        val pose = shard.pose(0f)
        assertEquals(shard.points, pose.pointsOf(shard))
        assertEquals(0f, pose.translateX)
        assertEquals(0f, pose.translateY)
        assertEquals(0f, pose.rotation)
        assertEquals(1f, pose.scale)
        assertEquals(1f, pose.alpha)
        assertEquals(0f, pose.loose)
    }

    @Test
    fun aPieceIsGoneWhenTheBurstEnds() {
        val pose = shards().first().pose(1f)
        assertEquals(0f, pose.alpha)
        assertTrue(pose.loose == 1f)
    }

    @Test
    fun piecesShrinkAndFadeAsTheyFly() {
        val shard = shards().first()
        val early = shard.pose(0.25f)
        val middle = shard.pose(0.55f)
        val late = shard.pose(0.85f)
        assertTrue(early.alpha > middle.alpha && middle.alpha > late.alpha)
        assertTrue(early.scale > middle.scale && middle.scale > late.scale)
        val earlyArea = area(early.pointsOf(shard))
        val middleArea = area(middle.pointsOf(shard))
        val lateArea = area(late.pointsOf(shard))
        assertTrue(earlyArea > middleArea && middleArea > lateArea)
    }

    @Test
    fun aDelayedPieceWaitsForItsWave() {
        val shard = shards().first()
        val delayed = BurstShard(
            points = shard.points,
            pivot = shard.pivot,
            travelX = 40f,
            travelY = -12f,
            spin = 0.8f,
            gravity = 20f,
            delay = 0.12f,
            tint = 0f,
            isShell = true,
        )
        val waiting = delayed.pose(0.05f)
        assertEquals(delayed.points, waiting.pointsOf(delayed))
        assertEquals(1f, waiting.alpha)
        assertNotEquals(delayed.pose(0.3f).pointsOf(delayed), delayed.points)
    }

    @Test
    fun theBubbleSwellsAndFlashesBeforeItBreaks() {
        val start = ghostPose(0f)
        assertEquals(1f, start.scale)
        assertEquals(1f, start.alpha)
        assertEquals(0f, start.flash)

        val swelling = ghostPose(0.06f)
        assertTrue(swelling.scale > start.scale, "the bubble must swell before it pops")
        assertTrue(swelling.flash > 0f, "the pop must flash")

        val broken = ghostPose(0.2f)
        assertEquals(0f, broken.alpha, 0.001f)
    }

    @Test
    fun theRingStartsInvisibleAndExpandsAway() {
        assertEquals(0f, shockwavePose(0.02f).alpha, 0.001f)
        val early = shockwavePose(0.15f)
        val late = shockwavePose(0.45f)
        assertTrue(late.expansion > early.expansion)
        assertTrue(shockwavePose(1f).expansion > late.expansion)
        assertTrue(late.alpha < early.alpha)
        assertEquals(0f, shockwavePose(0.6f).alpha, 0.001f)
    }

    @Test
    fun dropletsAndDustDoNotShowInsideTheWholeBubble() {
        for (drop in burstDrops("msg-1", bubble)) {
            assertEquals(0f, drop.pose(0f).alpha, 0.001f)
            assertTrue(drop.pose(0.4f).alpha > 0f)
        }
        for (speck in burstSpecks("msg-1", bubble)) {
            assertEquals(0f, speck.pose(0f).alpha, 0.001f)
        }
    }

    @Test
    fun theConversationOpeningBurstsNothing() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        assertTrue(bursts.active.isEmpty())
    }

    @Test
    fun aDeletedBubbleBurstsOnceAtItsBounds() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        bursts.update(emptyList())
        val burst = bursts.active.single()
        assertEquals(bubble, burst.bounds)
        assertEquals(corner, burst.cornerRadius)
        assertTrue(burst.isMine)
        assertEquals(shards("a"), burst.shards)
        assertEquals(burstDrops("a", bubble), burst.drops)
        assertEquals(burstSpecks("a", bubble), burst.specks)
        // A later frame with nothing new must not pop it again.
        bursts.update(emptyList())
        assertEquals(1, bursts.active.size)
        // Its bounds are forgotten once it is gone.
        assertEquals(null, bursts.boundsOf("a"))
    }

    @Test
    fun aBubbleThatBecomesATombstoneStillPops() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        // Deleting for everyone keeps the row in the list and swaps its body for a tombstone; the
        // bubble it used to be still pops, where it used to be.
        bursts.update(listOf(BurstRow(key = "a", poppable = false, isMine = true)))
        assertEquals(bubble, bursts.active.single().bounds)
        // The tombstone has nothing left to pop.
        bursts.update(emptyList())
        assertEquals(1, bursts.active.size)
    }

    @Test
    fun stickersAndUntrackedRowsDoNotBurst() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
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
        val bursts = MessageBursts(cornerRadiusPx = corner)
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
    fun aRowTooSmallToBurstIsSkipped() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("tiny", IntRect(0, 0, 0, 0))
        bursts.update(listOf(BurstRow(key = "tiny", poppable = true, isMine = true)))
        bursts.update(emptyList())
        assertTrue(bursts.active.isEmpty())
    }

    @Test
    fun retiringABurstRemovesOnlyThatOne() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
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

    /** The shoelace area of a polygon, used to prove that a piece really shrinks. */
    private fun area(points: List<Offset>): Float {
        if (points.size < 3) return 0f
        var sum = 0.0
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            sum += a.x.toDouble() * b.y - b.x.toDouble() * a.y
        }
        return (abs(sum) / 2.0).toFloat()
    }
}
