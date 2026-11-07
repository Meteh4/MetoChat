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
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet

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
    fun withoutASelectionTheTimelineIsNeverScanned() {
        val short = selectableMessageKeys(timeline("a"), hasSelection = false)
        val long = selectableMessageKeys(timeline("c", "b", "a"), hasSelection = false)

        assertTrue(short.isEmpty())
        // One shared empty instance: an unrelated state change cannot hand MessageList a new Set.
        assertSame(short, long)
    }

    @Test
    fun withASelectionOnlyMessageRowKeysAreSelectable() {
        val keys = selectableMessageKeys(timeline("c", "b", "a"), hasSelection = true)

        assertEquals(setOf("a", "b", "c"), keys.toSet())
    }

    @Test
    fun anEmptyTimelineCannotKeepASelectionAlive() {
        assertTrue(selectableMessageKeys(emptyList(), hasSelection = true).isEmpty())
        assertTrue(selectableMessageKeys(listOf(separator("day")), hasSelection = true).isEmpty())
    }

    @Test
    fun togglingSelectionChangesOnlyTheResultNotTheEmptySingleton() {
        val items = timeline("b", "a")
        val idle = selectableMessageKeys(items, hasSelection = false)
        val selecting = selectableMessageKeys(items, hasSelection = true)
        val idleAgain = selectableMessageKeys(items, hasSelection = false)

        assertEquals(setOf("a", "b"), selecting.toSet())
        assertSame(idle, idleAgain)
    }

    private fun rebuilt(items: List<ChatItemUi>): List<ChatItemUi> = items.map { item ->
        (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
    }

    @Test
    fun aRebuiltTimelineWithTheSameKeysKeepsTheSameSelectableSet() {
        val cache = SelectableKeys()
        val items = timeline("c", "b", "a")
        val first = cache.of(items, hasSelection = true)

        repeat(8) { assertSame(first, cache.of(rebuilt(items), hasSelection = true)) }
        assertEquals(setOf("a", "b", "c"), first.toSet())
    }

    @Test
    fun aChangedMessageKeyForcesAFreshSelectableSet() {
        val cache = SelectableKeys()
        val first = cache.of(timeline("c", "b", "a"), hasSelection = true)

        val added = cache.of(timeline("d", "c", "b", "a"), hasSelection = true)
        assertNotSame(first, added)
        assertEquals(setOf("a", "b", "c", "d"), added.toSet())

        val removed = cache.of(timeline("c", "a"), hasSelection = true)
        assertNotSame(added, removed)
        assertEquals(setOf("a", "c"), removed.toSet())
    }

    @Test
    fun leavingSelectionReturnsTheSharedEmptySingleton() {
        val cache = SelectableKeys()
        val items = timeline("b", "a")
        val idle = cache.of(items, hasSelection = false)
        val selecting = cache.of(items, hasSelection = true)
        val idleAgain = cache.of(rebuilt(items), hasSelection = false)

        assertEquals(setOf("a", "b"), selecting.toSet())
        assertSame(idle, idleAgain)
        assertSame(persistentSetOf<String>(), idleAgain)
        // Re-entering selection must not reuse the empty singleton.
        assertNotSame(idleAgain, cache.of(items, hasSelection = true))
    }

    @Test
    fun nonMessageRowsAreIgnoredByTheDirectKeyComparison() {
        val items: List<ChatItemUi> = listOf(separator("d2"), message("b"), separator("d1"), message("a"))
        val keys = setOf("a", "b").toImmutableSet()

        assertTrue(itemsHaveSameSelectableKeys(items, keys))
        assertTrue(itemsHaveSameSelectableKeys(listOf(separator("d")), persistentSetOf<String>()))
    }

    @Test
    fun aMissingExtraOrRepeatedKeyForcesARebuild() {
        val keys = setOf("a", "b").toImmutableSet()

        assertTrue(itemsHaveSameSelectableKeys(listOf(message("a"), message("b")), keys))
        assertFalse(itemsHaveSameSelectableKeys(listOf(message("a")), keys))
        assertFalse(itemsHaveSameSelectableKeys(listOf(message("a"), message("b"), message("c")), keys))
        assertFalse(itemsHaveSameSelectableKeys(listOf(message("a"), message("b"), message("b")), keys))
        assertFalse(itemsHaveSameSelectableKeys(listOf(message("a"), message("b")), setOf("a").toImmutableSet()))
        assertFalse(itemsHaveSameSelectableKeys(listOf(message("a")), keys))
    }

    @Test
    fun aRepeatedKeyInTheTimelineProducesTheDeDuplicatedSet() {
        val items: List<ChatItemUi> = listOf(message("a"), separator("d"), message("a"), message("b"))
        val cache = SelectableKeys()

        val keys = cache.of(items, hasSelection = true)
        assertEquals(setOf("a", "b"), keys.toSet())
        // The direct comparison cannot prove a duplicate matches, so the next frame rebuilds it.
        assertNotSame(keys, cache.of(rebuilt(items), hasSelection = true))
    }

    @Test
    fun selectableKeysSurvivesManyFieldChangeFrames() {
        val cache = SelectableKeys()
        var items = (1..40).map { message("m-$it") }
        val first = cache.of(items, hasSelection = true)
        repeat(25) { frame ->
            items = items.map { row -> (row as MessageItemUi).copy(time = "12:$frame") }
            assertSame(first, cache.of(items, hasSelection = true))
        }
        assertEquals(40, first.size)
    }

}
