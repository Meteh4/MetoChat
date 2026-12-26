@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        // A handful of pieces for a word, a couple of dozen for a photo, never more than that.
        val pieces = shards().size
        assertTrue(pieces >= 8 && pieces <= 30, "unexpected piece count: $pieces")
        val big = burstShards("msg-1", IntRect(0, 0, 1200, 900), corner).size
        assertTrue(big >= pieces, "a big bubble must not break into fewer pieces: $big")
    }

    @Test
    fun thePiecesTileTheBubbleTheyComeFrom() {
        // The first frame of the burst must be indistinguishable from the bubble that just left:
        // the pieces cover its rounded rectangle — corners and straight edges — not just a circle
        // around it. A piece counts with the corners it rounded off, which are painted back while
        // it is still on the bubble.
        val coverage = burstCoverage(shards(), bubble, corner)
        assertTrue(coverage > 0.98f, "the pieces cover only $coverage of the bubble")
        assertTrue(coverage <= 1.01f, "the pieces cover more than the bubble: $coverage")
        // And the same holds when the bubble is a tall photo rather than a line of text.
        val photo = IntRect(0, 0, 260, 320)
        val photoCoverage = burstCoverage(burstShards("msg-photo", photo, corner), photo, corner)
        assertTrue(photoCoverage > 0.98f, "the photo's pieces cover only $photoCoverage of it")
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
    fun onlyTheSurfaceThatWasTheBubbleKeepsAGlassRim() {
        // The edge of the bubble survives the break as a bright rim on the pieces that had it; the
        // cuts made inside the bubble stay flat, so the shards read as broken glass, not as shapes
        // outlined all around like stickers.
        val all = shards()
        assertTrue(all.any { it.rims.isNotEmpty() }, "no piece kept the bubble's edge")
        for (shard in all) {
            val onEdge = shard.points.filter { outlineDistanceOf(it, bubble, corner) > -0.75f }
            if (onEdge.isEmpty()) {
                assertTrue(shard.rims.isEmpty(), "a piece cut inside the bubble must stay flat: $shard")
            } else {
                assertTrue(shard.rims.isNotEmpty(), "a piece on the bubble's edge must keep it: $shard")
            }
            val rimmed = shard.rims.flatten()
            assertEquals(onEdge.size, rimmed.size, "a rim is the piece's own edge, not a copy of it")
            for (point in rimmed) {
                assertTrue(outlineDistanceOf(point, bubble, corner) > -0.75f, "a rim point is off the bubble: $point")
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
    fun aLoosePieceIsRoundAndTheBubbleATRestIsNot() {
        val all = shards()
        // At rest every piece still carries the corners rounding took away, so the pieces together
        // are the bubble: no cracks before the bubble actually pops.
        for (shard in all) {
            assertEquals(1f, shard.pose(0f).corners, "a piece at rest must still have the bubble's corners")
        }
        assertTrue(all.any { it.corners.isNotEmpty() }, "no corner was rounded off at all")
        // Once a piece is off the bubble, the corners are gone and what is left is round.
        for (shard in all) {
            assertEquals(0f, shard.pose(0.5f).corners, 0.001f, "a loose piece must be round")
            val inner = innermost(shard.points)
            assertTrue(inner > 1.5f, "no room to round anything on a piece: $inner")
        }
        // And the corners it lost are part of the bubble it came from.
        val framed = burstCoverage(all, bubble, corner)
        assertTrue(framed > 0.98f, "with its corners a piece is the bubble: $framed")
    }

    @Test
    fun aCornerIsThePieceThatTheRoundingTookAway() {
        // A rounded corner can only stay inside the piece it belongs to: the wedge it cut off is
        // never bigger than the piece around it.
        for (shard in shards()) {
            val piece = area(shard.points)
            for (corner in shard.corners) {
                assertTrue(area(corner) < piece, "a corner is bigger than its piece")
            }
        }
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
            gravity = 300f,
            drag = 6f,
            delay = 0.12f,
            tint = 0f,
            rims = emptyList(),
            corners = emptyList(),
        )
        val waiting = delayed.pose(0.05f)
        assertEquals(delayed.points, waiting.pointsOf(delayed))
        assertEquals(1f, waiting.alpha)
        assertNotEquals(delayed.pose(0.3f).pointsOf(delayed), delayed.points)
    }

    @Test
    fun thePiecesAreThrownOutAndThenFall() {
        val shard = shards().first()
        // Thrown: the piece leaves its place, and the throw is spent rather than accelerating.
        val early = shard.pose(0.2f)
        val middle = shard.pose(0.5f)
        val late = shard.pose(0.9f)
        val earlyStep = abs(middle.translateX - early.translateX) + abs(middle.translateY - early.translateY)
        val lateStep = abs(late.translateX - middle.translateX) + abs(late.translateY - middle.translateY)
        assertTrue(earlyStep > 0f, "the piece must leave the bubble")
        assertTrue(lateStep < earlyStep, "the throw must be spent: $earlyStep then $lateStep")
    }

    @Test
    fun gravityPullsEveryPieceDown() {
        // Take gravity out of a piece and the difference is exactly the fall: downwards, and growing
        // with time, whatever direction the piece was thrown in.
        val shard = shards().first()
        val weightless = BurstShard(
            points = shard.points,
            pivot = shard.pivot,
            travelX = shard.travelX,
            travelY = shard.travelY,
            spin = shard.spin,
            gravity = 0f,
            drag = shard.drag,
            delay = shard.delay,
            tint = shard.tint,
            rims = shard.rims,
            corners = shard.corners,
        )
        var previous = 0f
        for (progress in listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f)) {
            val fall = shard.pose(progress).translateY - weightless.pose(progress).translateY
            assertTrue(fall >= previous, "the fall went backwards at $progress: $fall < $previous")
            previous = fall
        }
        assertTrue(previous > 0f, "nothing ever fell")
    }

    @Test
    fun theBubbleFlashesBeforeItBreaks() {
        // Nothing lights up at the very first frame — that frame is still the row the list drew.
        assertEquals(0f, flashPose(0f).flash, 0.001f)
        val rising = flashPose(0.06f)
        assertTrue(rising.flash > 0f, "the bubble must light up before it breaks")
        assertTrue(flashPose(0.09f).flash >= rising.flash, "the flash has to reach its peak")
        assertEquals(0f, flashPose(0.2f).flash, 0.001f)
        // And the light is on the pieces, which is the only surface the layer draws.
        assertEquals(rising.flash, shards().first().pose(0.06f).flash, 0.001f)
    }

    @Test
    fun theRingStartsInvisibleAndExpandsAway() {
        assertEquals(0f, shockwavePose(0.02f).alpha, 0.001f)
        // It starts after the bubble has swelled and is gone before the pieces are.
        assertEquals(1f, shockwavePose(0.1f).expansion)
        val early = shockwavePose(0.18f)
        val late = shockwavePose(0.36f)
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
    fun aConfirmedDeleteBurstsOnceAtTheBubbleBounds() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        val request = MessageDeletionAnimationUi(id = 1L, key = "a", isCommitted = true)

        val consumed = bursts.update(emptyList(), listOf(request))

        val burst = bursts.active.single()
        assertEquals(listOf(request.id), consumed)
        assertEquals(bubble, burst.bounds)
        assertEquals(corner, burst.cornerRadius)
        assertTrue(burst.isMine)
        assertEquals(shards("a"), burst.shards)
        assertEquals(burstDrops("a", bubble), burst.drops)
        assertEquals(burstSpecks("a", bubble), burst.specks)
        // A later frame with nothing new must not pop it again.
        bursts.update(emptyList())
        assertEquals(1, bursts.active.size)
        // Geometry is retired as soon as the one-shot deletion is consumed.
        assertEquals(null, bursts.boundsOf("a"))
    }

    @Test
    fun aCommittedRequestWaitsUntilTheRowActuallyLeaves() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        val row = BurstRow(key = "a", poppable = true, isMine = true)
        val request = MessageDeletionAnimationUi(id = 2L, key = "a", isCommitted = true)
        bursts.track("a", bubble)
        bursts.update(listOf(row))

        assertTrue(bursts.update(listOf(row), listOf(request)).isEmpty())
        assertTrue(bursts.active.isEmpty())

        assertEquals(listOf(request.id), bursts.update(emptyList(), listOf(request)))
        assertEquals(bubble, bursts.active.single().bounds)
    }

    @Test
    fun aBubbleThatBecomesATombstoneStillPops() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        // Deleting for everyone keeps the row in the list and swaps its body for an explicit
        // tombstone; the bubble it used to be still pops, where it used to be.
        bursts.update(listOf(BurstRow(key = "a", poppable = false, isMine = true, isDeleted = true)))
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
    fun changingABubbleToAStickerIsNotATombstoneDeletion() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))

        bursts.update(listOf(BurstRow(key = "a", poppable = false, isMine = true)))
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
        bursts.update(
            emptyList(),
            listOf(
                MessageDeletionAnimationUi(id = 1L, key = "a", isCommitted = true),
                MessageDeletionAnimationUi(id = 2L, key = "b", isCommitted = true),
            ),
        )
        assertEquals(listOf(0L, 35L), bursts.active.map { it.staggerMs })
    }

    @Test
    fun aRowTooSmallToBurstIsSkipped() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("tiny", IntRect(0, 0, 0, 0))
        bursts.update(listOf(BurstRow(key = "tiny", poppable = true, isMine = true)))
        bursts.update(
            emptyList(),
            listOf(MessageDeletionAnimationUi(id = 1L, key = "tiny", isCommitted = true)),
        )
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
        bursts.update(
            emptyList(),
            listOf(
                MessageDeletionAnimationUi(id = 1L, key = "a", isCommitted = true),
                MessageDeletionAnimationUi(id = 2L, key = "b", isCommitted = true),
            ),
        )
        bursts.retire(bursts.active.first().id)
        assertEquals(1, bursts.active.size)
    }

    @Test
    fun theReducedBurstStartsAsTheBubbleAndFadesOut() {
        // Reduce motion replaces the pop with a dissolve, and the dissolve has the same first
        // frame as the pop: the bubble the row drew, at full strength (R-MOT-7, R-MOT-8).
        assertEquals(1f, burstDissolveAlpha(0f))
        assertTrue(burstDissolveAlpha(0.5f) < 0.6f && burstDissolveAlpha(0.5f) > 0.4f)
        assertEquals(0f, burstDissolveAlpha(1f))
        // Nothing overshoots, so the bubble never gets brighter or comes back.
        assertEquals(0f, burstDissolveAlpha(1.4f))
        assertEquals(1f, burstDissolveAlpha(-0.4f))
    }

    @Test
    fun aCancelledSendGoesBackInsteadOfPopping() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true, sending = true)))
        // The user cancels the upload: the row leaves while the message is still on its way out,
        // which is a return, not a death (P7).
        bursts.update(emptyList())
        assertTrue(bursts.active.isEmpty())
        val recall = bursts.recalls.single()
        assertEquals(bubble, recall.bounds)
        bursts.retireRecall(recall.id)
        assertTrue(bursts.recalls.isEmpty())
    }

    @Test
    fun aSentMessageBurstsOnlyAfterAnExplicitCommittedDelete() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))

        // A key disappearing on its own is ambiguous (refresh, paging, or list reset).
        bursts.update(emptyList())
        assertTrue(bursts.active.isEmpty())
        assertTrue(bursts.recalls.isEmpty())
        assertEquals(bubble, bursts.boundsOf("a"))

        // A successful local deletion supplies the missing cause, even if the row already left.
        val consumed = bursts.update(
            emptyList(),
            listOf(MessageDeletionAnimationUi(id = 1L, key = "a", isCommitted = true)),
        )
        assertEquals(listOf(1L), consumed)
        assertTrue(bursts.recalls.isEmpty())
        assertEquals(bubble, bursts.active.single().bounds)
    }

    @Test
    fun anUnconfirmedDeleteRequestNeverStartsTheBurst() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.update(listOf(BurstRow(key = "a", poppable = true, isMine = true)))
        val pending = MessageDeletionAnimationUi(id = 7L, key = "a", isCommitted = false)

        assertTrue(bursts.update(emptyList(), listOf(pending)).isEmpty())
        assertTrue(bursts.active.isEmpty())
        assertEquals(bubble, bursts.boundsOf("a"))

        val consumed = bursts.update(emptyList(), listOf(pending.copy(isCommitted = true)))
        assertEquals(listOf(pending.id), consumed)
        assertEquals(bubble, bursts.active.single().bounds)
    }

    @Test
    fun aSendingToSentUpdateWithTheSameKeyDoesNotAnimateAnExit() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("me:client-1", bubble)
        bursts.update(listOf(BurstRow(key = "me:client-1", poppable = true, isMine = true, sending = true)))

        // The outbox row and stored row share a client key; only delivery state changes.
        bursts.update(listOf(BurstRow(key = "me:client-1", poppable = true, isMine = true, sending = false)))

        assertTrue(bursts.active.isEmpty())
        assertTrue(bursts.recalls.isEmpty())
    }

    @Test
    fun clearingTheConversationDoesNotBurstOrRecallRows() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("a", bubble)
        bursts.track("b", bubble)
        bursts.update(
            listOf(
                BurstRow(key = "a", poppable = true, isMine = true, sending = true),
                BurstRow(key = "b", poppable = true, isMine = true),
            ),
        )
        // A whole-list reset has no user-delete cause: it must not recall one row or burst both.
        bursts.update(emptyList())
        assertTrue(bursts.recalls.isEmpty())
        assertTrue(bursts.active.isEmpty())
    }

    /** The radius of the largest circle that fits in a convex polygon. */
    private fun innermost(points: List<Offset>): Float {
        val center = Offset(
            x = points.sumOf { it.x.toDouble() }.toFloat() / points.size,
            y = points.sumOf { it.y.toDouble() }.toFloat() / points.size,
        )
        var best = Float.MAX_VALUE
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            val edgeX = b.x - a.x
            val edgeY = b.y - a.y
            val length = sqrt(edgeX * edgeX + edgeY * edgeY)
            if (length < 0.001f) continue
            best = min(best, abs(edgeX * (center.y - a.y) - edgeY * (center.x - a.x)) / length)
        }
        return if (best == Float.MAX_VALUE) 0f else best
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

    @Test
    fun anUntrackedBubbleAlwaysNeedsItsFirstRectangle() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        assertTrue(bursts.needsBoundsRefresh("never-seen", bubble))
        bursts.track("never-seen", bubble)
        assertFalse(bursts.needsBoundsRefresh("never-seen", bubble))
        assertEquals(bubble, bursts.boundsOf("never-seen"))
    }

    @Test
    fun aMovedBubbleRefreshesItsRectangleAndBurstsThere() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        val moved = IntRect(10, 20, 250, 100)
        bursts.track("a", bubble)
        assertTrue(bursts.needsBoundsRefresh("a", moved))
        bursts.track("a", moved)
        assertFalse(bursts.needsBoundsRefresh("a", moved))
        assertEquals(moved, bursts.boundsOf("a"))

        bursts.update(listOf(BurstRow("a", poppable = true, isMine = true)))
        val request = MessageDeletionAnimationUi(id = 3L, key = "a", isCommitted = true)
        bursts.update(emptyList(), listOf(request))
        assertEquals(moved, bursts.active.single().bounds)
    }

    @Test
    fun repeatedIdenticalPlacementsStillRefreshTheGeometryLru() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        bursts.track("anchor", bubble)
        // 128 newer keys must not evict a bubble that is still being placed on every frame.
        for (index in 0 until 128) {
            bursts.touch("anchor")
            bursts.track("k$index", bubble)
        }
        assertEquals(bubble, bursts.boundsOf("anchor"))
    }

    @Test
    fun unchangedPlacementsStillBurstAfterTheRowFactsChange() {
        val bursts = MessageBursts(cornerRadiusPx = corner)
        val sending = BurstRow("a", poppable = true, isMine = true, sending = true)
        val sent = BurstRow("a", poppable = true, isMine = true)
        bursts.track("a", bubble, sending)
        bursts.update(listOf(sending))
        assertFalse(bursts.needsBoundsRefresh("a", bubble))
        bursts.touch("a")
        bursts.touch("a")
        assertEquals(bubble, bursts.boundsOf("a"))

        // A status change is a real facts change: update() refreshes the row, and an explicit
        // delete still bursts at the last known rectangle.
        bursts.update(listOf(sent))
        val request = MessageDeletionAnimationUi(id = 7L, key = "a", isCommitted = true)
        assertEquals(listOf(request.id), bursts.update(emptyList(), listOf(request)))
        assertEquals(bubble, bursts.active.single().bounds)
        assertTrue(bursts.active.single().isMine)
    }

    @Test
    fun twoRowsAreTheSameOnlyWhenAllFiveFactsAgree() {
        val row = BurstRow("k", poppable = true, isMine = true)
        assertTrue(sameBurstRow(row, row))
        assertTrue(sameBurstRow(row, BurstRow("k", poppable = true, isMine = true)))
        assertTrue(sameBurstRow(null, null))
        assertFalse(sameBurstRow(row, BurstRow("k", poppable = true, isMine = false)))
        assertFalse(sameBurstRow(row, BurstRow("k", poppable = false, isMine = true)))
        assertFalse(sameBurstRow(row, BurstRow("k", poppable = true, isMine = true, sending = true)))
        assertFalse(sameBurstRow(row, BurstRow("k", poppable = true, isMine = true, isDeleted = true)))
        assertFalse(sameBurstRow(row, BurstRow("other", poppable = true, isMine = true)))
        assertFalse(sameBurstRow(row, null))
        assertFalse(sameBurstRow(null, row))
    }

}
