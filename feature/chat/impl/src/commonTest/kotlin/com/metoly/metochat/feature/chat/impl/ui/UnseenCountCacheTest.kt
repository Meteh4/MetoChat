@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.component.UnreadSummary
import com.metoly.metochat.feature.chat.impl.ui.component.unreadSummary
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class UnreadSummaryCacheTest {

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

    /** Newest first: a separator before every other message, like a real timeline. */
    private fun timeline(vararg keys: String): List<ChatItemUi> = buildList {
        keys.forEachIndexed { index, key ->
            if (index % 2 == 0) add(separator("day-$index"))
            add(message(key))
        }
    }

    private class CountingList(private val backing: List<ChatItemUi>) : AbstractList<ChatItemUi>() {
        var reads = 0
            private set
        override val size: Int get() = backing.size
        override fun get(index: Int): ChatItemUi {
            reads++
            return backing[index]
        }
    }

    @Test
    fun nullAnchorNeedsNoIndexWalk() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val summary = UnreadSummaryCache().of(ChatItemIndex(items), true, null)
        assertEquals(UnreadSummary(0, -1), summary)
        assertEquals(0, items.reads)
    }

    @Test
    fun oneIndexedSummaryProvidesTheBadgeCountAndDividerPosition() {
        val items = timeline("d", "c", "b", "a")
        val index = ChatItemIndex(items)
        assertEquals(UnreadSummary(2, 4), index.unreadSummary("b"))
        assertEquals(UnreadSummary(2, 4), unreadSummary(items, true, "b"))
        assertEquals(UnreadSummary(0, 1), index.unreadSummary("d"))
        assertEquals(UnreadSummary(0, -1), index.unreadSummary("missing"))
        assertEquals(UnreadSummary(0, -1), ChatItemIndex(emptyList()).unreadSummary("a"))
        assertEquals(UnreadSummary(0, -1), ChatItemIndex(listOf(separator("day"))).unreadSummary("day"))
    }

    @Test
    fun repeatedAnchorsAndScrollChangesReuseTheIndexedPrefixCounts() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val index = ChatItemIndex(items)
        val cache = UnreadSummaryCache()

        val first = cache.of(index, isScrolledUp = true, anchorKey = "b")
        assertEquals(UnreadSummary(2, 4), first)
        val readsAfterIndex = items.reads
        assertTrue(readsAfterIndex > 0)
        repeat(10) { assertSame(first, cache.of(index, true, "b")) }
        assertEquals(readsAfterIndex, items.reads)
        assertEquals(UnreadSummary(0, 4), cache.of(index, false, "b"))
        assertEquals(UnreadSummary(2, 4), cache.of(index, true, "b"))
        assertEquals(readsAfterIndex, items.reads)
    }

    @Test
    fun contentOnlyTimelineRebuildKeepsTheIndexedUnreadSummary() {
        val originalRows = timeline("d", "c", "b", "a")
        val rebuiltRows = originalRows.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
        }
        val original = CountingList(originalRows)
        val rebuilt = CountingList(rebuiltRows)
        val indices = ChatItemIndexCache()
        val cache = UnreadSummaryCache()
        val index = indices.of(original)
        val first = cache.of(index, true, "b")

        val rebuiltIndex = indices.of(rebuilt)
        assertSame(index, rebuiltIndex, "row content is not part of the unread index facts")
        assertTrue(rebuilt.reads > 0, "the index cache verifies only key/type/id facts")
        // The one-per-list verification read is the documented cost of the unversioned fallback; what
        // must never happen is the cached summary re-walking a timeline. So the count is taken after
        // the swap, and the reuse is judged against it.
        val readsAfterSwap = original.reads
        assertSame(first, cache.of(rebuiltIndex, true, "b"))
        assertEquals(readsAfterSwap, original.reads)
    }

    @Test
    fun changingAnchorOrTimelineStructureUsesTheMatchingPrefixCounts() {
        val cache = UnreadSummaryCache()
        val indices = ChatItemIndexCache()
        val firstRows = timeline("d", "c", "b", "a")
        val firstIndex = indices.of(firstRows)
        assertEquals(UnreadSummary(2, 4), cache.of(firstIndex, true, "b"))
        assertEquals(UnreadSummary(1, 2), cache.of(firstIndex, true, "c"))
        assertEquals(UnreadSummary(0, 1), cache.of(firstIndex, true, "d"))

        val changedRows = timeline("new", "d", "c", "b", "a")
        val changedIndex = indices.of(changedRows)
        assertTrue(changedIndex !== firstIndex)
        assertEquals(unreadSummary(changedRows, true, "b"), cache.of(changedIndex, true, "b"))
    }

    @Test
    fun randomizedSequencesMatchThePureSummary() {
        val cache = UnreadSummaryCache()
        val indices = ChatItemIndexCache()
        var keys = listOf("m0", "m1", "m2", "m3", "m4")
        var items: List<ChatItemUi> = timeline(*keys.toTypedArray())
        var scrolling = false
        var anchor: String? = null

        repeat(2_000) { frame ->
            when (frame % 8) {
                0 -> scrolling = !scrolling
                1 -> anchor = if (frame % 16 == 1) null else keys.getOrNull(frame % keys.size)
                2 -> {
                    keys = listOf("n$frame") + keys
                    items = timeline(*keys.toTypedArray())
                }
                3 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(time = "12:$frame") ?: row
                }
                4 -> anchor = "gone-$frame"
                5 -> items = timeline(*keys.toTypedArray())
                6 -> if (keys.size > 1) {
                    keys = keys.dropLast(1)
                    items = timeline(*keys.toTypedArray())
                }
            }
            val expected = unreadSummary(items, scrolling, anchor)
            val index = indices.of(items)
            assertEquals(expected, cache.of(index, scrolling, anchor), "frame $frame")
        }
    }
}
