@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.component.unseenMessageCount
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnseenCountCacheTest {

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
    private class CountingList(
        private val backing: List<ChatItemUi>,
    ) : List<ChatItemUi> by backing {
        var reads = 0
            private set

        override fun get(index: Int): ChatItemUi {
            reads++
            return backing[index]
        }
    }

    @Test
    fun aHiddenBadgeWalksNothing() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnseenCountCache()

        assertEquals(0, cache.of(items, isScrolledUp = false, anchorKey = "b"))
        assertEquals(0, cache.of(items, isScrolledUp = true, anchorKey = null))
        assertEquals(0, items.reads)
    }

    @Test
    fun theAnchorCountsOnlyTheNewerMessageRows() {
        val items = timeline("d", "c", "b", "a")

        // d | day | c | b | day | a -> only "d" and "c" precede the anchor "b".
        assertEquals(2, unseenMessageCount(items, isScrolledUp = true, anchorKey = "b"))
        assertEquals(2, UnseenCountCache().of(items, isScrolledUp = true, anchorKey = "b"))
        assertEquals(0, unseenMessageCount(items, isScrolledUp = true, anchorKey = "d"))
        assertEquals(0, UnseenCountCache().of(items, isScrolledUp = true, anchorKey = "missing"))
    }

    @Test
    fun theSameInputsSkipTheWalkEntirely() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnseenCountCache()

        assertEquals(2, cache.of(items, isScrolledUp = true, anchorKey = "b"))
        val afterFirst = items.reads
        assertTrue(afterFirst > 0)

        repeat(10) {
            assertEquals(2, cache.of(items, isScrolledUp = true, anchorKey = "b"))
        }
        assertEquals(afterFirst, items.reads, "an unchanged frame must not read a single row")
    }

    @Test
    fun aRebuiltTimelineRecomputesWithoutChangingTheCount() {
        val backing = timeline("d", "c", "b", "a")
        val first = CountingList(backing)
        val rebuilt = CountingList(backing.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
        })
        val cache = UnseenCountCache()

        assertEquals(2, cache.of(first, isScrolledUp = true, anchorKey = "b"))
        assertEquals(2, cache.of(rebuilt, isScrolledUp = true, anchorKey = "b"))
        assertTrue(rebuilt.reads > 0)
        assertEquals(unseenMessageCount(rebuilt, true, "b"), 2)
    }

    @Test
    fun changingOnlyTheAnchorRecomputes() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnseenCountCache()

        assertEquals(2, cache.of(items, isScrolledUp = true, anchorKey = "b"))
        val before = items.reads
        assertEquals(1, cache.of(items, isScrolledUp = true, anchorKey = "c"))
        assertTrue(items.reads > before)
        assertEquals(0, cache.of(items, isScrolledUp = true, anchorKey = "d"))
    }

    @Test
    fun togglingTheScrollFlagRecomputes() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnseenCountCache()

        assertEquals(0, cache.of(items, isScrolledUp = false, anchorKey = "b"))
        assertEquals(0, items.reads)
        assertEquals(2, cache.of(items, isScrolledUp = true, anchorKey = "b"))
        assertTrue(items.reads > 0)
        val before = items.reads
        assertEquals(0, cache.of(items, isScrolledUp = false, anchorKey = "b"))
        assertEquals(before, items.reads)
    }

    @Test
    fun aMissingAnchorWalksTheWholeListAndStaysZero() {
        val items = CountingList(timeline("d", "c", "b", "a"))
        val cache = UnseenCountCache()

        assertEquals(0, cache.of(items, isScrolledUp = true, anchorKey = "gone"))
        assertEquals(items.size, items.reads)
        val before = items.reads
        assertEquals(0, cache.of(items, isScrolledUp = true, anchorKey = "gone"))
        assertEquals(before, items.reads)
    }

    @Test
    fun anEmptyOrSeparatorOnlyTimelineCannotProduceACount() {
        val cache = UnseenCountCache()
        assertEquals(0, cache.of(emptyList(), isScrolledUp = true, anchorKey = "a"))
        assertEquals(0, cache.of(listOf(separator("day")), isScrolledUp = true, anchorKey = "day"))
    }

    @Test
    fun randomizedSequencesMatchThePureReference() {
        val cache = UnseenCountCache()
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
                5 -> items = timeline(*keys.toTypedArray())   // a rebuilt but equal timeline
                6 -> if (keys.size > 1) {
                    keys = keys.dropLast(1)
                    items = timeline(*keys.toTypedArray())
                }
            }
            val expected = unseenMessageCount(items, scrolling, anchor)
            assertEquals(expected, cache.of(items, scrolling, anchor), "frame $index")
        }
    }
}
