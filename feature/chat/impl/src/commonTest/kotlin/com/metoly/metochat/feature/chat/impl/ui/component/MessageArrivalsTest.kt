@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessageArrivalsTest {

    private fun message(key: String, isMine: Boolean = false) = MessageItemUi(
        key = key,
        clientId = key,
        body = MessageBodyUi.Text("hello"),
        time = "12:00",
        isMine = isMine,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun rows(vararg keys: String): List<ChatItemUi> = keys.map { message(it) }

    private class CountingKeys(private val keys: List<String>) : AbstractList<String>() {
        var reads = 0
        override val size: Int get() = keys.size
        override fun get(index: Int): String {
            reads++
            return keys[index]
        }
    }

    @Test
    fun atTheNewestEdgeNothingIsUnseen() {
        assertEquals(0, unseenMessageCount(rows("a", "b"), isScrolledUp = false, anchorKey = "a"))
    }

    @Test
    fun everyMessageNewerThanTheAnchorCounts() {
        // The anchor is the newest row the reader had at the bottom; the list is newest-first, so
        // everything above it arrived while they were away.
        assertEquals(2, unseenMessageCount(rows("c", "b", "a", "z"), isScrolledUp = true, anchorKey = "a"))
    }

    @Test
    fun aMissingAnchorReportsNothingRatherThanTheWholeList() {
        // The anchor was deleted: there is no boundary left, and counting everything would call
        // the history "new".
        assertEquals(0, unseenMessageCount(rows("c", "b", "a"), isScrolledUp = true, anchorKey = "gone"))
        assertEquals(0, unseenMessageCount(rows("c", "b", "a"), isScrolledUp = true, anchorKey = null))
    }

    @Test
    fun aMessageSentFromAnotherDeviceCountsToo() {
        val items = listOf(message("b", isMine = true), message("a"))
        assertEquals(1, unseenMessageCount(items, isScrolledUp = true, anchorKey = "a"))
    }

    @Test
    fun theNewestRowItselfIsNotUnseen() {
        assertEquals(0, unseenMessageCount(rows("a", "b", "c"), isScrolledUp = true, anchorKey = "a"))
    }

    @Test
    fun whenTheConversationFirstOpensNothingArrives() {
        val arriving = arrivingKeys(previousKeys = emptySet(), previousCount = 0, keys = listOf("b", "a"))
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun aNewMessageAtTheNewestEdgeArrives() {
        val arriving = arrivingKeys(previousKeys = setOf("b", "a"), previousCount = 2, keys = listOf("c", "b", "a"))
        assertEquals(setOf("c"), arriving)
    }

    @Test
    fun severalMessagesSentAtOnceAllArrive() {
        val arriving = arrivingKeys(previousKeys = setOf("a"), previousCount = 1, keys = listOf("d", "c", "b", "a"))
        assertEquals(setOf("d", "c", "b"), arriving)
    }

    @Test
    fun historyPagesAppendedAtTheTailStaySilent() {
        val arriving = arrivingKeys(previousKeys = setOf("c", "b"), previousCount = 2, keys = listOf("c", "b", "a", "0"))
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun aMessageArrivingWhileHistoryLoadsArrivesAlone() {
        // "c" is new inside the previous count (a live message); "y" is appended past it (history).
        val arriving = arrivingKeys(previousKeys = setOf("b", "a", "z"), previousCount = 3, keys = listOf("c", "b", "a", "z", "y"))
        assertEquals(setOf("c"), arriving)
    }

    @Test
    fun theTypingIndicatorArrivesAndLeavesSilently() {
        val arrived = arrivingKeys(previousKeys = setOf("b", "a"), previousCount = 2, keys = listOf("typing", "b", "a"))
        assertEquals(setOf("typing"), arrived)
        val left = arrivingKeys(previousKeys = setOf("typing", "b", "a"), previousCount = 3, keys = listOf("b", "a"))
        assertEquals(emptySet(), left)
    }

    @Test
    fun aRowInsertedAmongOlderRowsArrives() {
        // A day separator can appear between older rows; it is live content, not a history tail.
        val arriving = arrivingKeys(previousKeys = setOf("c", "a"), previousCount = 2, keys = listOf("c", "sep", "a"))
        assertEquals(setOf("sep"), arriving)
    }

    @Test
    fun rowsThatOnlyChangedDoNotArriveAgain() {
        val arriving = arrivingKeys(previousKeys = setOf("c", "b", "a"), previousCount = 3, keys = listOf("c", "b", "a"))
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun repeatedPlacementsOfTheSameFrameKeepTheirArrivalState() {
        val arrivals = MessageArrivals()
        val first = listOf("b", "a")
        arrivals.publish(keys = first)
        arrivals.retire()
        // A keyboard, inset or another layout pass places the list again with no new rows.
        arrivals.retire()
        arrivals.publish(keys = first)
        arrivals.retire()
        assertFalse(arrivals.isArriving("b"))

        // A genuinely new frame must still arm its arrival exactly once.
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
        arrivals.retire()
        assertFalse(arrivals.isArriving("c"))
    }

    @Test
    fun arrivalsAreRetiredAfterTheirFrame() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertEquals(true, arrivals.isArriving("c"))
        // Once the frame is applied, a row that scrolls away and back must not animate again.
        arrivals.retire()
        assertEquals(false, arrivals.isArriving("c"))
    }

    @Test
    fun aMessageThatReturnsAfterAListGapDoesNotArriveAgain() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()

        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
        arrivals.retire()

        // A short outbox-to-stored gap (or a refresh) should not start the same message twice.
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = listOf("c", "b", "a"))

        assertFalse(arrivals.isArriving("c"))
    }

    @Test
    fun typingOnlyFramesUpdateArrivalBookkeepingWithoutReadingTimelineKeys() {
        val arrivals = MessageArrivals()
        val repeatable = setOf("typing")
        val rowKeys = CountingKeys(listOf("b", "a"))
        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-a", hasTypingRow = false, typingKey = "typing"), repeatable)
        arrivals.retire()
        rowKeys.reads = 0

        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-a", hasTypingRow = true, typingKey = "typing"), repeatable)
        assertTrue(arrivals.isArriving("typing"))
        arrivals.retire()
        assertFalse(arrivals.isArriving("typing"))
        assertEquals(0, rowKeys.reads)

        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-a", hasTypingRow = false, typingKey = "typing"), repeatable)
        arrivals.retire()
        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-a", hasTypingRow = true, typingKey = "typing"), repeatable)

        assertTrue(arrivals.isArriving("typing"))
        assertEquals(0, rowKeys.reads)
    }

    @Test
    fun aDifferentOwnerDoesNotUseTheTypingOnlyFastPath() {
        val arrivals = MessageArrivals()
        val repeatable = setOf("typing")
        val rowKeys = CountingKeys(listOf("b", "a"))
        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-a", hasTypingRow = false, typingKey = "typing"), repeatable)
        arrivals.retire()
        rowKeys.reads = 0

        arrivals.publish(ArrivalKeyFrame(rowKeys, "chat-b", hasTypingRow = true, typingKey = "typing"), repeatable)

        assertTrue(rowKeys.reads > 0)
        assertTrue(arrivals.isArriving("typing"))
    }

    @Test
    fun theTypingIndicatorCanArriveAgainAfterItLeaves() {
        val arrivals = MessageArrivals()
        val repeatable = setOf("typing")
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()

        arrivals.publish(keys = listOf("typing", "b", "a"), repeatableKeys = repeatable)
        assertTrue(arrivals.isArriving("typing"))
        arrivals.retire()
        arrivals.publish(keys = listOf("b", "a"), repeatableKeys = repeatable)
        arrivals.retire()

        arrivals.publish(keys = listOf("typing", "b", "a"), repeatableKeys = repeatable)
        assertTrue(arrivals.isArriving("typing"))
    }

    @Test
    fun anEmptyFrameAfterRowsWereLoadedArrivesNothing() {
        val arriving = arrivingKeys(previousKeys = setOf("b", "a"), previousCount = 2, keys = emptyList())
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun aFrameWithNoSurvivingRowIsARefreshNotAnArrival() {
        val arriving = arrivingKeys(previousKeys = setOf("b", "a"), previousCount = 2, keys = listOf("z", "y", "x"))
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun aSurvivorOnlyAtTheNewestEdgeCannotAnchorAnyArrival() {
        // The last survivor sits at index 0: every other row is older history, not a new edge.
        val arriving = arrivingKeys(previousKeys = setOf("a"), previousCount = 1, keys = listOf("a", "0", "1"))
        assertEquals(emptySet(), arriving)
    }

    @Test
    fun anArrivalInterleavedWithTheLastSurvivorStillArrives() {
        // "c" is new, "b" survives, "sep" is new, "a" is the last survivor, then history.
        val arriving = arrivingKeys(
            previousKeys = setOf("b", "a"),
            previousCount = 2,
            keys = listOf("c", "b", "sep", "a", "0", "1"),
        )
        assertEquals(setOf("c", "sep"), arriving)
    }

    @Test
    fun aLongHistoryTailDoesNotChangeTheArrivals() {
        val previous = (0 until 60).map { "old-$it" }.toSet()
        val keys = listOf("new-1", "new-2", "old-0") + (0 until 40).map { "history-$it" }
        assertEquals(setOf("new-1", "new-2"), arrivingKeys(previous, previous.size, keys))
    }


    /** A new list instance with the same keys, as a reaction / read / upload tick produces. */
    private fun rebuiltCopyOf(keys: List<String>): List<String> = buildList { addAll(keys) }

    @Test
    fun aRebuiltKeyListKeepsThePreviousBoundary() {
        val arrivals = MessageArrivals()
        val base = listOf("b", "a")
        arrivals.publish(keys = base)
        arrivals.retire()

        // Every field change rebuilds this list; skipping the set rewrite must not lose the fact
        // that "b" and "a" were already laid out.
        repeat(5) {
            arrivals.publish(keys = rebuiltCopyOf(base))
            arrivals.retire()
        }

        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
        assertFalse(arrivals.isArriving("b"))
        assertFalse(arrivals.isArriving("a"))
    }

    @Test
    fun equalRepublishesKeepTheHandoffGuard() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("c", "b", "a"))
        arrivals.retire()

        // A key briefly disappears (outbox-to-stored gap) and then returns with the same key list
        // rebuilt several times. The laid-out-key cache must survive those skipped frames.
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        repeat(3) {
            arrivals.publish(keys = rebuiltCopyOf(listOf("b", "a")))
            arrivals.retire()
        }
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertFalse(arrivals.isArriving("c"))
    }

    @Test
    fun aChangedRepeatablePolicyStillRetiresTheFrame() {
        val arrivals = MessageArrivals()
        val base = listOf("b", "a")
        arrivals.publish(keys = base)
        arrivals.retire()

        // The policy can change even when the row keys do not; that is a real bookkeeping change.
        arrivals.publish(keys = rebuiltCopyOf(base), repeatableKeys = setOf("typing"))
        arrivals.retire()
        arrivals.publish(keys = listOf("typing", "b", "a"), repeatableKeys = setOf("typing"))
        assertTrue(arrivals.isArriving("typing"))
        arrivals.retire()
        arrivals.publish(keys = listOf("b", "a"), repeatableKeys = setOf("typing"))
        arrivals.retire()
        arrivals.publish(keys = listOf("typing", "b", "a"), repeatableKeys = setOf("typing"))
        assertTrue(arrivals.isArriving("typing"))
    }

    @Test
    fun aClearedListStillResetsTheBoundary() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = emptyList())
        arrivals.retire()
        // Opening again is not an arrival, even though a previous frame had rows.
        arrivals.publish(keys = listOf("d", "c", "b", "a"))
        assertFalse(arrivals.isArriving("d"))
        assertFalse(arrivals.isArriving("c"))
    }

    @Test
    fun equalRepublishesStillClearTheArrivalFlags() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
        arrivals.retire()

        arrivals.publish(keys = rebuiltCopyOf(listOf("c", "b", "a")))
        arrivals.retire()
        assertFalse(arrivals.isArriving("c"))
    }


    private fun separator(key: String): ChatItemUi = DaySeparatorUi(key = key, label = DateLabel.Today)

    @Test
    fun nonMessageRowsAboveTheAnchorDoNotCount() {
        val items: List<ChatItemUi> = listOf(
            separator("day-2"),
            message("c"),
            separator("day-1"),
            message("b", isMine = true),
            message("a"),
            separator("day-0"),
        )
        assertEquals(2, unseenMessageCount(items, isScrolledUp = true, anchorKey = "a"))
    }

    @Test
    fun theCountStopsAtTheAnchorEvenWithALongHistoryBelowIt() {
        val items: List<ChatItemUi> = listOf(message("n1"), message("n2"), message("anchor")) +
            (0 until 200).map { message("old-$it") }
        assertEquals(2, unseenMessageCount(items, isScrolledUp = true, anchorKey = "anchor"))
    }

    @Test
    fun aMissingAnchorInALongTimelineIsStillZero() {
        val items: List<ChatItemUi> = (0 until 200).map { message("m-$it") }
        assertEquals(0, unseenMessageCount(items, isScrolledUp = true, anchorKey = "gone"))
    }

    @Test
    fun aRepeatedAnchorKeyUsesTheFirstOccurrence() {
        val items: List<ChatItemUi> = listOf(message("x"), message("a"), message("y"), message("a"))
        assertEquals(1, unseenMessageCount(items, isScrolledUp = true, anchorKey = "a"))
    }

    @Test
    fun publishKeepsEveryEligibleArrivalWithoutAnIntermediateList() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = listOf("e", "d", "c", "b", "a"))

        for (key in listOf("c", "d", "e")) assertTrue(arrivals.isArriving(key))
        assertFalse(arrivals.isArriving("b"))
        assertFalse(arrivals.isArriving("a"))
    }


    @Test
    fun anEqualKeyListDoesNotReArmOrClearArrivalsBeforeRetirement() {
        val arrivals = MessageArrivals()
        arrivals.publish(keys = listOf("b", "a"))
        arrivals.retire()
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))

        // A field change rebuilds a new key list with the same keys; the armed arrival survives.
        arrivals.publish(keys = rebuiltCopyOf(listOf("c", "b", "a")))
        assertTrue(arrivals.isArriving("c"))
        arrivals.retire()
        assertFalse(arrivals.isArriving("c"))
    }

    @Test
    fun manyEqualRebuildsDoNotHideARealArrival() {
        val arrivals = MessageArrivals()
        val base = listOf("b", "a")
        arrivals.publish(keys = base)
        arrivals.retire()
        repeat(10) {
            arrivals.publish(keys = rebuiltCopyOf(base))
            arrivals.retire()
        }

        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
        assertFalse(arrivals.isArriving("b"))
    }

    @Test
    fun aRepeatablePolicyChangeWithEqualKeysIsStillPublished() {
        val arrivals = MessageArrivals()
        val plain = listOf("b", "a")
        val typingFrame = listOf("typing", "b", "a")
        arrivals.publish(keys = rebuiltCopyOf(plain))
        arrivals.publish(keys = rebuiltCopyOf(typingFrame))
        arrivals.retire()
        arrivals.publish(keys = rebuiltCopyOf(plain))
        arrivals.retire()
        // The typing row is a new edge key again, but the default policy suppresses it because it
        // was laid out before.
        arrivals.publish(keys = rebuiltCopyOf(typingFrame))
        // Equal keys, different repeatable policy: this frame must be published, not skipped.
        // Otherwise the typing row keeps the old policy and never becomes repeatable.
        arrivals.publish(keys = rebuiltCopyOf(typingFrame), repeatableKeys = setOf("typing"))
        assertTrue(arrivals.isArriving("typing"))
    }

    @Test
    fun theSameListInstanceStillSkipsPublishing() {
        val arrivals = MessageArrivals()
        val frame = listOf("b", "a")
        arrivals.publish(keys = frame)
        arrivals.retire()
        arrivals.publish(keys = frame)
        assertFalse(arrivals.isArriving("b"))
        arrivals.publish(keys = listOf("c", "b", "a"))
        assertTrue(arrivals.isArriving("c"))
    }

}
