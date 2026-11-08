package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals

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
    fun aMissingAnchorDoesNotReadAnyRows() {
        val items = CountingItems(rows("c", "b", "a"))

        assertEquals(UnreadSummary(0, -1), unreadSummary(items, isScrolledUp = true, anchorKey = null))
        assertEquals(0, items.reads)
    }

    @Test
    fun aNewestEdgeAnchorHasNoCountOrDivider() {
        assertEquals(UnreadSummary(0, -1), unreadSummary(rows("a", "b", "c"), true, "a"))
    }

    @Test
    fun oneWalkProducesTheCountAndDividerPositionAcrossSeparators() {
        val items = listOf<ChatItemUi>(message("c"), separator("day-1"), message("b"), message("a"))

        assertEquals(UnreadSummary(messageCount = 1, dividerIndex = 2), unreadSummary(items, true, "b"))
        assertEquals(UnreadSummary(messageCount = 2, dividerIndex = 3), unreadSummary(items, true, "a"))
        assertEquals(UnreadSummary(messageCount = 1, dividerIndex = 1), unreadSummary(items, true, "day-1"))
    }

    @Test
    fun hiddenBadgeRetainsTheDividerPositionWithoutCountingMessages() {
        val items = listOf<ChatItemUi>(message("new"), separator("day"), message("seen"))

        assertEquals(UnreadSummary(messageCount = 0, dividerIndex = 2), unreadSummary(items, false, "seen"))
    }

    @Test
    fun aMissingAnchorOrEmptyTimelineHasNoBoundary() {
        assertEquals(UnreadSummary(0, -1), unreadSummary(rows("c", "b", "a"), true, "gone"))
        assertEquals(UnreadSummary(0, -1), unreadSummary(emptyList(), true, "a"))
        assertEquals(UnreadSummary(0, -1), unreadSummary(listOf(separator("day")), true, "day"))
    }

    @Test
    fun aNearNewestAnchorStopsBeforeOlderHistory() {
        val items = CountingItems(rows("new-1", "new-2", "anchor", "old-1", "old-2", "old-3"))

        assertEquals(UnreadSummary(messageCount = 2, dividerIndex = 2), unreadSummary(items, true, "anchor"))
        assertEquals(3, items.reads)
    }
}
