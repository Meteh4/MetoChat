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

    /** Makes the O(k) walk observable without instrumenting production code. */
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
    fun aNullAnchorWalksNothing() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnreadSummaryCache()

        assertEquals(UnreadSummary(0, -1), cache.of(items, isScrolledUp = true, anchorKey = null))
        assertEquals(0, items.reads)
    }

    @Test
    fun oneSummaryProvidesTheBadgeCountAndDividerIndex() {
        val items = timeline("d", "c", "b", "a")

        // day | d | c | day | b | a -> two message rows precede b, whose index is 4.
        assertEquals(UnreadSummary(messageCount = 2, dividerIndex = 4), unreadSummary(items, true, "b"))
        assertEquals(UnreadSummary(messageCount = 2, dividerIndex = 4), UnreadSummaryCache().of(items, true, "b"))
        assertEquals(UnreadSummary(messageCount = 0, dividerIndex = 1), unreadSummary(items, true, "d"))
        assertEquals(UnreadSummary(0, -1), UnreadSummaryCache().of(items, true, "missing"))
    }

    @Test
    fun theSameInputsReuseTheSameSummaryWithoutReadingRowsAgain() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnreadSummaryCache()

        val first = cache.of(items, isScrolledUp = true, anchorKey = "b")
        assertEquals(UnreadSummary(2, 4), first)
        val firstReads = items.reads
        assertTrue(firstReads > 0)

        repeat(10) { assertSame(first, cache.of(items, isScrolledUp = true, anchorKey = "b")) }
        assertEquals(firstReads, items.reads, "an unchanged frame must not read a single row")
    }

    @Test
    fun aRebuiltTimelineRecomputesBothValues() {
        val backing = timeline("d", "c", "b", "a")
        val first = CountingList(backing)
        val rebuilt = CountingList(backing.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
        })
        val cache = UnreadSummaryCache()

        assertEquals(UnreadSummary(2, 4), cache.of(first, isScrolledUp = true, anchorKey = "b"))
        assertEquals(UnreadSummary(2, 4), cache.of(rebuilt, isScrolledUp = true, anchorKey = "b"))
        assertTrue(rebuilt.reads > 0)
    }

    @Test
    fun changingOnlyTheAnchorRecomputesBothValues() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnreadSummaryCache()

        assertEquals(UnreadSummary(2, 4), cache.of(items, isScrolledUp = true, anchorKey = "b"))
        val before = items.reads
        assertEquals(UnreadSummary(1, 2), cache.of(items, isScrolledUp = true, anchorKey = "c"))
        assertTrue(items.reads > before)
        assertEquals(UnreadSummary(0, 1), cache.of(items, isScrolledUp = true, anchorKey = "d"))
    }

    @Test
    fun scrollingChangesTheCountButKeepsTheDividerPosition() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnreadSummaryCache()

        assertEquals(UnreadSummary(0, 4), cache.of(items, isScrolledUp = false, anchorKey = "b"))
        val before = items.reads
        assertEquals(UnreadSummary(2, 4), cache.of(items, isScrolledUp = true, anchorKey = "b"))
        assertEquals(before, items.reads, "scrolling alone must reuse the measured summary")
        val after = items.reads
        assertEquals(UnreadSummary(0, 4), cache.of(items, isScrolledUp = false, anchorKey = "b"))
        assertEquals(after, items.reads)
    }

    @Test
    fun aMissingAnchorWalksTheWholeListThenStaysCached() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnreadSummaryCache()

        assertEquals(UnreadSummary(0, -1), cache.of(items, isScrolledUp = true, anchorKey = "gone"))
        assertEquals(items.size, items.reads)
        val before = items.reads
        assertSame(cache.of(items, isScrolledUp = true, anchorKey = "gone"), cache.of(items, true, "gone"))
        assertEquals(before, items.reads)
    }

    @Test
    fun anEmptyOrSeparatorOnlyTimelineCannotProduceACountOrDivider() {
        val cache = UnreadSummaryCache()
        assertEquals(UnreadSummary(0, -1), cache.of(emptyList(), true, "a"))
        assertEquals(UnreadSummary(0, -1), cache.of(listOf(separator("day")), true, "day"))
    }

    @Test
    fun randomizedSequencesMatchThePureSummary() {
        val cache = UnreadSummaryCache()
        var keys = listOf("m0", "m1", "m2", "m3", "m4")
        var items: List<ChatItemUi> = timeline(*keys.toTypedArray())
        var scrolling = false
        var anchor: String? = null

        repeat(2_000) { index ->
            when (index % 8) {
                0 -> scrolling = !scrolling
                1 -> anchor = if (index % 16 == 1) null else keys.getOrNull(index % keys.size)
                2 -> {
                    keys = listOf("n$index") + keys
                    items = timeline(*keys.toTypedArray())
                }
                3 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(time = "12:$index") ?: row
                }
                4 -> anchor = "gone-$index"
                5 -> items = timeline(*keys.toTypedArray())
                6 -> if (keys.size > 1) {
                    keys = keys.dropLast(1)
                    items = timeline(*keys.toTypedArray())
                }
            }
            val expected = unreadSummary(items, scrolling, anchor)
            assertEquals(expected, cache.of(items, scrolling, anchor), "frame $index")
        }
    }
}
