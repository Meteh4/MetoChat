package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnreadAnchorIndexTest {

    private fun message(key: String) = MessageItemUi(
        key = key,
        clientId = key,
        body = MessageBodyUi.Text("hello"),
        time = "12:00",
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun separator(key: String) = DaySeparatorUi(key = key, label = DateLabel.Today)

    private fun rows(vararg keys: String): List<ChatItemUi> = keys.map(::message)

    /** Counts element reads so a test can prove that a null anchor walks nothing. */
    private class CountingItems(private val delegate: List<ChatItemUi>) : AbstractList<ChatItemUi>() {
        var reads = 0
            private set
        override val size: Int get() = delegate.size
        override fun get(index: Int): ChatItemUi {
            reads++
            return delegate[index]
        }
    }

    @Test
    fun aFrameWithoutAnAnchorNeverWalksTheTimeline() {
        val items = CountingItems(rows("c", "b", "a"))
        assertEquals(-1, unreadAnchorIndex(items, null))
        assertEquals(0, items.reads)
    }

    @Test
    fun anAnchorAtTheNewestEdgeHasNoUnreadRows() {
        assertEquals(-1, unreadAnchorIndex(rows("a", "b", "c"), "a"))
    }

    @Test
    fun newerRowsAboveTheAnchorPlaceTheDividerAtItsIndex() {
        assertEquals(2, unreadAnchorIndex(rows("c", "b", "a", "z"), "a"))
        assertEquals(1, unreadAnchorIndex(rows("c", "b", "a"), "b"))
    }

    @Test
    fun separatorsAndEventsAreRowsToo() {
        val items = listOf<ChatItemUi>(message("c"), separator("day-1"), message("b"), message("a"))
        assertEquals(2, unreadAnchorIndex(items, "b"))
        assertEquals(3, unreadAnchorIndex(items, "a"))
        assertEquals(1, unreadAnchorIndex(items, "day-1"))
    }

    @Test
    fun aMissingAnchorOrEmptyTimelineHidesTheDivider() {
        assertEquals(-1, unreadAnchorIndex(rows("c", "b", "a"), "gone"))
        assertEquals(-1, unreadAnchorIndex(emptyList(), "a"))
        assertEquals(-1, unreadAnchorIndex(listOf<ChatItemUi>(message("only")), "only"))
    }

    @Test
    fun aNearNewestAnchorDoesNotReadOlderHistory() {
        val items = CountingItems(rows("new-1", "new-2", "anchor", "old-1", "old-2", "old-3"))

        assertEquals(2, unreadAnchorIndex(items, "anchor"))
        assertEquals(3, items.reads)
    }

    @Test
    fun aCacheHitDoesNotWalkTheTimelineAgain() {
        val items = CountingItems(rows("c", "b", "a"))
        val cache = UnreadAnchorIndexCache()

        assertEquals(1, cache.of(items, "b"))
        val firstReads = items.reads
        assertTrue(firstReads > 0)
        assertEquals(1, cache.of(items, "b"))
        assertEquals(firstReads, items.reads)
    }

    @Test
    fun aNullAnchorIsCachedWithoutReadingRows() {
        val items = CountingItems(rows("c", "b", "a"))
        val cache = UnreadAnchorIndexCache()

        assertEquals(-1, cache.of(items, null))
        assertEquals(-1, cache.of(items, null))
        assertEquals(0, items.reads)
    }

    @Test
    fun aNewTimelineInstanceRecomputesTheAnchorPosition() {
        val cache = UnreadAnchorIndexCache()
        assertEquals(1, cache.of(rows("c", "b", "a"), "b"))
        assertEquals(2, cache.of(rows("x", "c", "b", "a"), "b"))
    }

    @Test
    fun aDifferentAnchorRecomputesWithinTheSameTimeline() {
        val cache = UnreadAnchorIndexCache()
        val items = rows("c", "b", "a")

        assertEquals(2, cache.of(items, "a"))
        assertEquals(1, cache.of(items, "b"))
    }

    @Test
    fun anAnchorWalksTheListAtMostOnceAndStopsWhenFound() {
        val items = CountingItems(rows("c", "b", "a"))
        assertEquals(1, unreadAnchorIndex(items, "b"))
        assertTrue(items.reads >= 1)
        assertTrue(items.reads <= items.size)
    }
}
