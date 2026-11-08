@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentSetOf

class ChatScreenSelectionKeysTest {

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

    private fun timeline(vararg keys: String): List<ChatItemUi> = buildList {
        keys.forEachIndexed { index, key ->
            if (index % 2 == 0) add(separator("day-$index"))
            add(message(key))
        }
    }

    @Test
    fun noSelectionDoesNotReadTheTimelineAndReturnsTheSharedEmptySet() {
        val items = CountingItems(timeline("c", "b", "a"))
        val index = ChatItemIndex(items)

        val first = selectedMessageKeysOf(items, emptySet(), index)
        val second = selectedMessageKeysOf(items, emptySet(), index)

        assertSame(persistentSetOf<String>(), first)
        assertSame(first, second)
        assertEquals(0, items.reads)
    }

    @Test
    fun onlySelectedKeysThatPointToMessageRowsSurvive() {
        val items = timeline("c", "b", "a")
        val index = ChatItemIndex(items)

        val selected = selectedMessageKeysOf(
            items = items,
            selectedKeys = setOf("b", "day-0", "missing"),
            index = index,
        )

        assertEquals(setOf("b"), selected)
    }

    @Test
    fun aRemovedMessageIsDroppedButOtherSelectedMessagesRemain() {
        val items = timeline("b", "a")
        val index = ChatItemIndex(items)

        val selected = selectedMessageKeysOf(
            items = items,
            selectedKeys = setOf("a", "b", "removed"),
            index = index,
        )

        assertEquals(setOf("a", "b"), selected)
    }

    @Test
    fun activeSelectionReadsOnlyItsRowsAfterTheSharedIndexIsWarm() {
        val original = timeline(*(1..120).map { "m-$it" }.toTypedArray())
        val index = ChatItemIndex(original)
        // The first index lookup fills the map once; ChatItemIndexCache reuses it while row keys hold.
        assertTrue(index.indexOfKey("m-1") != null)
        val current = CountingItems(original.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:01") ?: item
        })

        val selected = selectedMessageKeysOf(
            items = current,
            selectedKeys = setOf("m-1", "m-120"),
            index = index,
        )

        assertEquals(setOf("m-1", "m-120"), selected)
        assertEquals(2, current.reads)
    }

    @Test
    fun anEmptyFilteredSelectionUsesTheSharedSingleton() {
        val items = timeline("a")
        val selected = selectedMessageKeysOf(items, setOf("missing", "day-0"), ChatItemIndex(items))

        assertSame(persistentSetOf<String>(), selected)
    }

    private class CountingItems(private val delegate: List<ChatItemUi>) : AbstractList<ChatItemUi>() {
        var reads = 0
            private set
        override val size: Int get() = delegate.size
        override fun get(index: Int): ChatItemUi {
            reads++
            return delegate[index]
        }
    }
}
