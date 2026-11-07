package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals

class ChatItemIndexTest {

    private fun message(key: String, messageId: String? = null) = MessageItemUi(
        key = key,
        clientId = key,
        messageId = messageId,
        body = MessageBodyUi.Text("hello"),
        time = "12:00",
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun separator(key: String) = DaySeparatorUi(key = key, label = DateLabel.Today)

    /** Counts element reads, so a test can prove the timeline is not walked before a lookup. */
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
    fun aKeyLookupFindsMessagesAndDaySeparators() {
        val items = listOf<ChatItemUi>(separator("day-1"), message("a"), message("b"), separator("day-2"))
        val index = ChatItemIndex(items)

        assertEquals(0, index.indexOfKey("day-1"))
        assertEquals(1, index.indexOfKey("a"))
        assertEquals(2, index.indexOfKey("b"))
        assertEquals(3, index.indexOfKey("day-2"))
        assertEquals(null, index.indexOfKey("missing"))
    }

    @Test
    fun theFirstRowWithAServerIdWins() {
        val items = listOf<ChatItemUi>(
            message("local-1", messageId = "server-1"),
            separator("day"),
            message("local-2", messageId = "server-1"),
            message("local-3", messageId = "server-3"),
        )
        val index = ChatItemIndex(items)

        assertEquals(0, index.indexOfMessageId("server-1"))
        assertEquals(3, index.indexOfMessageId("server-3"))
    }

    @Test
    fun rowsWithoutAServerIdAreNotIndexed() {
        val items = listOf<ChatItemUi>(separator("day"), message("local"), message("stored", messageId = "id"))
        val index = ChatItemIndex(items)

        assertEquals(null, index.indexOfMessageId("local"))
        assertEquals(2, index.indexOfMessageId("id"))
    }

    @Test
    fun unknownKeysAndIdsReturnNull() {
        val index = ChatItemIndex(listOf<ChatItemUi>(message("a", messageId = "id-a")))
        assertEquals(null, index.indexOfKey("b"))
        assertEquals(null, index.indexOfMessageId("id-b"))
    }

    @Test
    fun anEmptyTimelineHasNoIndexesToLookUp() {
        val index = ChatItemIndex(emptyList())
        assertEquals(null, index.indexOfKey("a"))
        assertEquals(null, index.indexOfMessageId("id"))
    }

    @Test
    fun creatingTheIndexNeverWalksTheTimeline() {
        val delegate = listOf<ChatItemUi>(separator("day"), message("a", messageId = "id-a"), message("b"))
        val items = CountingItems(delegate)
        val index = ChatItemIndex(items)

        // Construction is O(1): two HashMaps are only built on the first lookup that needs them.
        assertEquals(0, items.reads)
        assertEquals(1, index.indexOfKey("a"))
        assertEquals(delegate.size, items.reads)
        // Repeated lookups of the same kind reuse the cached map: no second walk.
        assertEquals(1, index.indexOfKey("a"))
        assertEquals(null, index.indexOfKey("missing"))
        assertEquals(delegate.size, items.reads)
        // The server-id map is independent; it costs one walk only when a quote jump asks for it.
        assertEquals(1, index.indexOfMessageId("id-a"))
        assertEquals(delegate.size * 2, items.reads)
        assertEquals(null, index.indexOfMessageId("id-b"))
        assertEquals(delegate.size * 2, items.reads)
    }

    @Test
    fun aNewTimelineGetsItsOwnIndex() {
        val first = ChatItemIndex(listOf<ChatItemUi>(message("a", messageId = "id-a")))
        val second = ChatItemIndex(listOf<ChatItemUi>(separator("day"), message("b", messageId = "id-b")))
        assertEquals(0, first.indexOfKey("a"))
        assertEquals(1, second.indexOfKey("b"))
        assertEquals(null, first.indexOfKey("b"))
        assertEquals(null, second.indexOfMessageId("id-a"))
        assertEquals(1, second.indexOfMessageId("id-b"))
    }
}
