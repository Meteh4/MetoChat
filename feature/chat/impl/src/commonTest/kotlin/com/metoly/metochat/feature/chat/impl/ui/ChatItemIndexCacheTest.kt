@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChatItemIndexCacheTest {

    private fun message(key: String, messageId: String? = null, time: String = "12:00") = MessageItemUi(
        key = key,
        clientId = key,
        messageId = messageId,
        body = MessageBodyUi.Text("hello"),
        time = time,
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun separator(key: String) = DaySeparatorUi(key = key, label = DateLabel.Today)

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
    fun theFirstFrameBuildsAUsableIndex() {
        val items: List<ChatItemUi> = listOf(separator("day"), message("a", "id-a"), message("b"))
        val index = ChatItemIndexCache().of(items)

        assertEquals(1, index.indexOfKey("a"))
        assertEquals(1, index.indexOfMessageId("id-a"))
        assertEquals(null, index.indexOfKey("missing"))
    }

    @Test
    fun theSameTimelineInstanceReusesTheIndex() {
        val cache = ChatItemIndexCache()
        val items: List<ChatItemUi> = listOf(message("b", "id-b"), message("a", "id-a"))
        val first = cache.of(items)

        repeat(6) { assertSame(first, cache.of(items)) }
    }

    @Test
    fun aRebuiltTimelineWithTheSameFactsReusesTheIndex() {
        val cache = ChatItemIndexCache()
        val items: List<ChatItemUi> = listOf(separator("day"), message("a", "id-a"))
        val first = cache.of(items)

        // A reaction / read cursor / upload tick: same keys and server ids, different content.
        val rebuilt: List<ChatItemUi> = items.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
        }
        assertSame(first, cache.of(rebuilt))
        assertEquals(1, first.indexOfKey("a"))
        assertEquals(1, first.indexOfMessageId("id-a"))
    }

    @Test
    fun anUnchangedRevisionReusesIndexesWithoutReadingARebuiltTimeline() {
        val cache = ChatItemIndexCache()
        val original: List<ChatItemUi> = listOf(separator("day"), message("a", "id-a"))
        val first = cache.of(original, owner = "conversation-a", itemIndexRevision = 4L)
        assertEquals(1, first.indexOfKey("a"))
        assertEquals(1, first.indexOfMessageId("id-a"))

        val rebuilt = CountingItems(original.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:59") ?: item
        })
        assertSame(first, cache.of(rebuilt, owner = "conversation-a", itemIndexRevision = 4L))
        assertEquals(0, rebuilt.reads)
    }

    @Test
    fun aSameRevisionRefreshesTheBackingListBeforeALazyIdIndexBuild() {
        val cache = ChatItemIndexCache()
        val rows = listOf<ChatItemUi>(separator("day"), message("a", "id-a"))
        val original = CountingItems(rows)
        val index = cache.of(original, owner = "conversation-a", itemIndexRevision = 7L)
        assertEquals(1, index.indexOfKey("a"))
        val oldReads = original.reads

        val rebuilt = CountingItems(rows.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:30") ?: item
        })
        assertSame(index, cache.of(rebuilt, owner = "conversation-a", itemIndexRevision = 7L))

        assertEquals(1, index.indexOfMessageId("id-a"))
        assertEquals(rebuilt.size, rebuilt.reads)
        assertEquals(oldReads, original.reads)
    }

    @Test
    fun sameListOwnerChangeCanReuseMapsAndAdoptsTheNewOwnerToken() {
        val cache = ChatItemIndexCache()
        val original: List<ChatItemUi> = listOf(message("a", "id-a"))
        val index = cache.of(original, owner = "conversation-a", itemIndexRevision = 9L)

        assertSame(index, cache.of(original, owner = "conversation-b", itemIndexRevision = 9L))
        val rebuilt = CountingItems(listOf(message("a", "id-a", time = "12:40")))
        assertSame(index, cache.of(rebuilt, owner = "conversation-b", itemIndexRevision = 9L))
        assertEquals(0, rebuilt.reads)
    }

    @Test
    fun theUnversionedStructuralFallbackAlsoRefreshesItsBackingList() {
        val cache = ChatItemIndexCache()
        val original = CountingItems(listOf<ChatItemUi>(message("a", "id-a")))
        val index = cache.of(original)
        index.indexOfKey("a")
        val oldReads = original.reads

        val rebuilt = CountingItems(listOf(message("a", "id-a", time = "12:55")))
        val newReadsBefore = rebuilt.reads
        assertSame(index, cache.of(rebuilt))
        // The fallback has no revision token to trust, so it compares the two lists' index facts: one
        // read per row on each side, and nothing else. `ChatItemIndex.updateItems` swaps the backing
        // reference instead of copying, so the new list is not read a second time by the swap itself.
        assertEquals(1, rebuilt.reads - newReadsBefore)
        assertEquals(oldReads + 1, original.reads)
        // The refreshed list is the one a lazily built map now walks. The id map had never been asked
        // for, and building it must read `rebuilt` — never the list the cache replaced.
        assertEquals(0, index.indexOfMessageId("id-a"))
        assertEquals(2, rebuilt.reads - newReadsBefore)
        assertEquals(oldReads + 1, original.reads)
    }

    @Test
    fun anOwnerOrRevisionChangeBuildsFreshIndexes() {
        val cache = ChatItemIndexCache()
        val first = cache.of(
            listOf<ChatItemUi>(message("a", "id-a")),
            owner = "conversation-a",
            itemIndexRevision = 1L,
        )
        val changedRevision = cache.of(
            listOf<ChatItemUi>(message("a", "id-b")),
            owner = "conversation-a",
            itemIndexRevision = 2L,
        )
        assertNotSame(first, changedRevision)
        assertEquals(0, changedRevision.indexOfMessageId("id-b"))

        val changedOwner = cache.of(
            listOf<ChatItemUi>(message("b", "id-b")),
            owner = "conversation-b",
            itemIndexRevision = 2L,
        )
        assertNotSame(changedRevision, changedOwner)
        assertEquals(0, changedOwner.indexOfKey("b"))
        assertEquals(null, changedOwner.indexOfKey("a"))
    }

    @Test
    fun aStoredMessageIdInvalidatesTheIndex() {
        val cache = ChatItemIndexCache()
        val optimistic: List<ChatItemUi> = listOf(message("local-1"))
        val first = cache.of(optimistic)
        assertEquals(null, first.indexOfMessageId("server-1"))

        // Same key, same position: only the server id appeared. A quote jump must now find it.
        val stored: List<ChatItemUi> = listOf(message("local-1", messageId = "server-1"))
        val next = cache.of(stored)
        assertNotSame(first, next)
        assertEquals(0, next.indexOfMessageId("server-1"))
        assertEquals(0, next.indexOfKey("local-1"))
    }

    @Test
    fun aChangedKeyOrderOrCountInvalidatesTheIndex() {
        val cache = ChatItemIndexCache()
        val first = cache.of(listOf<ChatItemUi>(message("c"), message("b"), message("a")))

        assertNotSame(first, cache.of(listOf<ChatItemUi>(message("d"), message("c"), message("b"), message("a"))))
        assertNotSame(first, cache.of(listOf<ChatItemUi>(message("c"), message("a"))))
        val reordered = cache.of(listOf<ChatItemUi>(message("a"), message("c"), message("b")))
        assertEquals(0, reordered.indexOfKey("a"))
    }

    @Test
    fun aTypeChangeWithTheSameKeyInvalidatesTheIndex() {
        val cache = ChatItemIndexCache()
        val first = cache.of(listOf<ChatItemUi>(message("row", messageId = "id")))

        // A message row and a separator can share a key in malformed data; the server-id map differs.
        val changed: List<ChatItemUi> = listOf(separator("row"))
        assertNotSame(first, cache.of(changed))
        assertEquals(null, cache.of(changed).indexOfMessageId("id"))
    }

    @Test
    fun filledMapsSurviveAFieldChangeFrameWithoutAnotherWalk() {
        val cache = ChatItemIndexCache()
        val counting = CountingItems(listOf<ChatItemUi>(separator("day"), message("a", "id-a"), message("b")))
        val first = cache.of(counting)
        assertEquals(1, first.indexOfKey("a"))
        assertEquals(1, first.indexOfMessageId("id-a"))
        assertEquals(counting.size * 2, counting.reads)

        val rebuilt: List<ChatItemUi> = counting.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09") ?: item
        }
        assertSame(first, cache.of(rebuilt))
        val afterComparison = counting.reads
        // Both HashMaps are still the cached ones: repeated lookups never walk the timeline again.
        repeat(5) {
            assertEquals(1, first.indexOfKey("a"))
            assertEquals(1, first.indexOfMessageId("id-a"))
        }
        assertEquals(afterComparison, counting.reads)
    }

    @Test
    fun theDirectFactsComparisonDetectsEveryRelevantChange() {
        val items: List<ChatItemUi> = listOf(separator("day"), message("a", "id-a"), message("b"))

        assertTrue(itemsHaveSameIndexFacts(items, items.map { it }))
        assertFalse(itemsHaveSameIndexFacts(items, items.dropLast(1)))
        assertFalse(itemsHaveSameIndexFacts(items, items + message("c")))
        assertFalse(itemsHaveSameIndexFacts(items, items.reversed()))
        assertFalse(itemsHaveSameIndexFacts(
            items,
            items.map { if (it is MessageItemUi && it.key == "a") it.copy(messageId = "other") else it },
        ))
        assertFalse(itemsHaveSameIndexFacts(
            items,
            items.map { if (it.key == "b") separator("b") else it },
        ))
        // Field-only edits are exactly what the cache is allowed to ignore.
        assertTrue(itemsHaveSameIndexFacts(
            items,
            items.map { (it as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: it },
        ))
    }

    @Test
    fun randomizedSequencesMatchAFreshIndex() {
        val cache = ChatItemIndexCache()
        var items: List<ChatItemUi> = (1..14).map { message("m-$it", messageId = "id-$it") }

        repeat(2_000) { index ->
            when (index % 9) {
                0 -> items = listOf(message("new-$index")) + items
                1 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(time = "12:$index", isEdited = true) ?: row
                }
                2 -> items = items.map { row ->
                    val marked = (row as? MessageItemUi)
                        ?.takeIf { it.messageId == null }
                        ?.copy(messageId = "late-$index")
                    marked ?: row
                }
                3 -> if (items.size > 2) items = items.dropLast(1)
                4 -> items = items.reversed()
                5 -> items = items + separator("day-$index")
                6 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(messageId = null) ?: row
                }
            }
            val cached = cache.of(items)
            val fresh = ChatItemIndex(items)
            for (key in listOf("m-1", "m-7", "new-$index", "missing", "day-$index")) {
                assertEquals(fresh.indexOfKey(key), cached.indexOfKey(key), "key $key at frame $index")
            }
            for (id in listOf("id-1", "id-9", "late-$index", "missing")) {
                assertEquals(fresh.indexOfMessageId(id), cached.indexOfMessageId(id), "id $id at frame $index")
            }
        }
    }
}
