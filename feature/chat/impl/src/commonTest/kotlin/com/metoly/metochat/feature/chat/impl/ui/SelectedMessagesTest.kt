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

class SelectedMessagesTest {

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

    /** Newest first, with separators between messages, like a real timeline. */
    private fun timeline(size: Int): List<ChatItemUi> = buildList {
        repeat(size) { index ->
            if (index % 2 == 0) add(separator("day-$index"))
            add(message("m-$index"))
        }
    }

    /** The exact chain that ran before this optimisation. */
    private fun reference(items: List<ChatItemUi>, keys: Set<String>, index: ChatItemIndex) =
        keys.mapNotNull { key -> index.indexOfKey(key) }
            .sorted()
            .mapNotNull { position -> items[position] as? MessageItemUi }

    @Test
    fun withoutASelectionItReturnsTheSharedEmptySingleton() {
        val items = timeline(8)
        val first = selectedMessagesOf(items, emptySet(), ChatItemIndex(items))
        val second = selectedMessagesOf(timeline(12), emptySet(), ChatItemIndex(timeline(12)))

        assertTrue(first.isEmpty())
        assertSame(emptyList<MessageItemUi>(), first)
        assertSame(first, second)
    }

    @Test
    fun selectedRowsComeBackInTimelineOrder() {
        val items = timeline(6)
        val keys = setOf("m-5", "m-0", "m-3")

        assertEquals(listOf("m-0", "m-3", "m-5"), selectedMessagesOf(items, keys, ChatItemIndex(items)).map { it.key })
    }

    @Test
    fun separatorsAndUnknownKeysAreDropped() {
        val items = timeline(4)
        val index = ChatItemIndex(items)
        val result = selectedMessagesOf(items, setOf("day-2", "missing", "m-1"), index)

        assertEquals(listOf("m-1"), result.map { it.key })
    }

    @Test
    fun aSingleSelectionReturnsExactlyOneRow() {
        val items = timeline(5)
        val result = selectedMessagesOf(items, setOf("m-2"), ChatItemIndex(items))

        assertEquals(1, result.size)
        assertEquals("m-2", result.single().key)
    }

    @Test
    fun stableIndexReadsUpdatedSelectedRowsFromTheLatestTimeline() {
        val previousItems = timeline(4)
        val index = ChatItemIndex(previousItems)
        val updatedSelectedRow = (previousItems.filterIsInstance<MessageItemUi>().first { it.key == "m-2" })
            .copy(isStarred = true)
        val latestItems = previousItems.map { row ->
            if (row is MessageItemUi && row.key == "m-2") updatedSelectedRow else row
        }

        val result = selectedMessagesOf(latestItems, setOf("m-2"), index)

        assertEquals(1, result.size)
        assertSame(updatedSelectedRow, result.single())
        assertTrue(result.single().isStarred)
    }

    @Test
    fun selectingEveryMessageKeepsTheTimelineOrder() {
        val items = timeline(7)
        val keys = items.filterIsInstance<MessageItemUi>().map { it.key }.toSet()

        assertEquals(
            items.filterIsInstance<MessageItemUi>().map { it.key },
            selectedMessagesOf(items, keys, ChatItemIndex(items)).map { it.key },
        )
    }

    @Test
    fun theResultDoesNotDependOnSelectionIterationOrder() {
        val items = timeline(9)
        val index = ChatItemIndex(items)
        val forward = linkedSetOf("m-1", "m-4", "m-7")
        val backward = linkedSetOf("m-7", "m-4", "m-1")

        assertEquals(
            selectedMessagesOf(items, forward, index).map { it.key },
            selectedMessagesOf(items, backward, index).map { it.key },
        )
    }

    @Test
    fun anEmptyTimelineCannotProduceSelectedRows() {
        assertTrue(selectedMessagesOf(emptyList(), setOf("m-0"), ChatItemIndex(emptyList())).isEmpty())
        val separatorOnly = listOf<ChatItemUi>(separator("day"))
        assertTrue(selectedMessagesOf(separatorOnly, setOf("day"), ChatItemIndex(separatorOnly)).isEmpty())
    }

    @Test
    fun anIndexFromAShorterTimelineIsNotRequiredWhenNothingIsSelected() {
        val items = timeline(3)
        // No selection short-circuits before a single index lookup or row read.
        assertSame(emptyList<MessageItemUi>(), selectedMessagesOf(items, emptySet(), ChatItemIndex(emptyList())))
    }

    @Test
    fun randomizedSequencesMatchTheOriginalChain() {
        var items = timeline(14)
        var keys: Set<String> = emptySet()

        repeat(2_000) { step ->
            when (step % 7) {
                0 -> keys = emptySet()
                1 -> keys = setOf("m-${step % items.size}")
                2 -> {
                    val messages = items.filterIsInstance<MessageItemUi>()
                    keys = (0 until 1 + step % 5)
                        .map { j -> messages[(j * 7 + step) % messages.size].key }
                        .toSet()
                }
                3 -> keys = setOf("day-${step % items.size}", "missing-$step", "m-3")
                4 -> items = timeline(3 + step % 18)
                5 -> keys = items.map { it.key }.toSet()
            }
            val index = ChatItemIndex(items)
            assertEquals(reference(items, keys, index), selectedMessagesOf(items, keys, index), "frame $step")
        }
    }
}
