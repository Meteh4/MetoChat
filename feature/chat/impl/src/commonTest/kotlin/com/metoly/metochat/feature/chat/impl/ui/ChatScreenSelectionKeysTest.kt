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

    /** Counts element reads, so a test can prove the identity fast path walks nothing. */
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
    fun theSameTimelineInstanceIsAnO1CacheHit() {
        val counting = CountingItems(timeline("c", "b", "a"))
        val cache = SelectableKeys()
        val first = cache.of(counting, hasSelection = true)
        val afterBuild = counting.reads

        assertTrue(afterBuild > 0)
        repeat(8) { assertSame(first, cache.of(counting, hasSelection = true)) }
        assertEquals(afterBuild, counting.reads, "an identical frame must not read a single row")
    }

    @Test
    fun aFieldChangeFrameComparesOnlyTheNewTimeline() {
        val cache = SelectableKeys()
        val original = CountingItems(timeline("c", "b", "a"))
        val first = cache.of(original, hasSelection = true)
        val fieldChanged = CountingItems(rebuilt(original))
        val before = fieldChanged.reads

        assertEquals(0, before)
        assertSame(first, cache.of(fieldChanged, hasSelection = true))
        assertTrue(fieldChanged.reads > before, "the cheap key comparison walked the new rows")
        assertEquals(setOf("a", "b", "c"), first.toSet())
    }

    @Test
    fun directCallsWithoutAnOuterRememberKeepOneInstance() {
        val cache = SelectableKeys()
        val items = timeline("c", "b", "a")
        val first = cache.of(items, hasSelection = true)

        // The screen recomposes for typing, presence, toasts and insets; none of those changes the
        // selectable keys, so the set handed to MessageList and LaunchedEffect stays the same one.
        repeat(12) { frame ->
            val frameItems = if (frame % 3 == 0) items else rebuilt(items)
            assertSame(first, cache.of(frameItems, hasSelection = true))
        }
        assertSame(persistentSetOf<String>(), cache.of(items, hasSelection = false))
        // Re-entering selection must not reuse the empty singleton.
        assertNotSame(first, cache.of(items, hasSelection = true))
    }

    @Test
    fun theIdentityPathDoesNotHideAChangedKey() {
        val cache = SelectableKeys()
        val first = cache.of(timeline("c", "b", "a"), hasSelection = true)

        val more = cache.of(timeline("d", "c", "b", "a"), hasSelection = true)
        assertNotSame(first, more)
        assertEquals(setOf("a", "b", "c", "d"), more.toSet())
        assertSame(more, cache.of(rebuilt(timeline("d", "c", "b", "a")), hasSelection = true))
    }

    @Test
    fun randomizedDirectCallsMatchTheEagerBuilder() {
        val cache = SelectableKeys()
        var items: List<ChatItemUi> = (1..12).map { message("m-$it") }
        var selecting = false

        repeat(2_000) { index ->
            when (index % 8) {
                0 -> selecting = !selecting
                1 -> items = listOf(message("n$index")) + items
                2 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(time = "12:$index") ?: row
                }
                3 -> if (items.size > 1) items = items.dropLast(1)
                4 -> items = items + separator("day-$index")
                5 -> items = items.reversed()
                6 -> items = items.map { row -> row }   // a new, deeply equal list
            }
            val expected = selectableMessageKeys(items, hasSelection = selecting)
            assertEquals(expected, cache.of(items, hasSelection = selecting), "frame $index")
        }
    }

}
