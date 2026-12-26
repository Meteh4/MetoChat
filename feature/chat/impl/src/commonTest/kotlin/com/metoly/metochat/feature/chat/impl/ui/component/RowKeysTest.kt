@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GroupEventItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RowKeysTest {

    /** `KEY_TYPING` is private to MessageList; its value is part of the arrival contract. */
    private val typingKey = "typing"

    private fun message(key: String, time: String = "12:00") = MessageItemUi(
        key = key,
        clientId = key,
        body = MessageBodyUi.Text("hello"),
        time = time,
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun separator(key: String) = DaySeparatorUi(key = key, label = DateLabel.Today)

    private fun event(key: String) = GroupEventItemUi(
        key = key,
        event = GroupMembershipEvent(
            kind = GroupMembershipEvent.Kind.MemberAdded,
            actorName = "Alex",
            memberName = "Sam",
        ),
        time = "12:00",
        isMine = false,
    )

    private fun eager(items: List<ChatItemUi>, typing: Boolean): List<String> =
        buildList {
            if (typing) add(typingKey)
            items.forEach { add(it.key) }
        }

    @Test
    fun theFirstFrameBuildsTheOrderedKeyList() {
        val items: List<ChatItemUi> = listOf(message("c"), separator("day-1"), message("b"), message("a"))

        assertEquals(listOf("c", "day-1", "b", "a"), RowKeys().of(items, isPeerTyping = false))
    }

    @Test
    fun theSameItemsInstanceReusesTheExactSameList() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("b"), message("a"))
        val first = cache.of(items, isPeerTyping = false)

        repeat(6) { assertSame(first, cache.of(items, isPeerTyping = false)) }
    }

    @Test
    fun aRebuiltTimelineWithTheSameKeysReusesTheList() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("c"), separator("day-1"), message("a"))
        val first = cache.of(items, isPeerTyping = false)

        // New objects, same keys: a reaction, read cursor or upload percentage changes the rows
        // but not a single LazyColumn key.
        val rebuilt: List<ChatItemUi> = items.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:09", isEdited = true) ?: item
        }
        assertNotSame(items, rebuilt)
        assertSame(first, cache.of(rebuilt, isPeerTyping = false))
        assertEquals(first, cache.of(rebuilt, isPeerTyping = false))
    }

    @Test
    fun unchangedOwnerAndRevisionReuseKeysForContentOnlyFrames() {
        val cache = RowKeys()
        val original: List<ChatItemUi> = listOf(message("b"), separator("day"), message("a"))
        val first = cache.of(original, isPeerTyping = false, owner = "chat-a", revision = 7L)
        val rebuilt = original.map { item ->
            (item as? MessageItemUi)?.copy(time = "12:30") ?: item
        }

        assertSame(first, cache.of(rebuilt, isPeerTyping = false, owner = "chat-a", revision = 7L))
    }

    @Test
    fun ownerChangeCannotReuseARevisionForDifferentRows() {
        val cache = RowKeys()
        cache.of(listOf(message("a"), message("b")), isPeerTyping = false, owner = "chat-a", revision = 3L)

        val next = cache.of(listOf(message("b"), message("a")), isPeerTyping = false, owner = "chat-b", revision = 3L)

        assertEquals(listOf("b", "a"), next)
    }

    @Test
    fun changedRevisionStillRebuildsWhenTheKeySequenceChanges() {
        val cache = RowKeys()
        val first = cache.of(listOf(message("a"), message("b")), isPeerTyping = false, owner = "chat-a", revision = 3L)

        val next = cache.of(listOf(message("c"), message("a")), isPeerTyping = false, owner = "chat-a", revision = 4L)

        assertNotSame(first, next)
        assertEquals(listOf("c", "a"), next)
    }

    @Test
    fun typingChangeInvalidatesKeysEvenWhenTheTimelineRevisionIsStable() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("a"))
        val idle = cache.of(items, isPeerTyping = false, owner = "chat-a", revision = 3L)

        val typing = cache.of(items, isPeerTyping = true, owner = "chat-a", revision = 3L)

        assertNotSame(idle, typing)
        assertEquals(listOf(typingKey, "a"), typing)
    }

    @Test
    fun aChangedKeyForcesAFreshList() {
        val cache = RowKeys()
        val first = cache.of(listOf(message("c"), message("b"), message("a")), isPeerTyping = false)

        val added = cache.of(listOf(message("d"), message("c"), message("b"), message("a")), isPeerTyping = false)
        assertNotSame(first, added)
        assertEquals(listOf("d", "c", "b", "a"), added)

        val removed = cache.of(listOf(message("c"), message("a")), isPeerTyping = false)
        assertNotSame(added, removed)
        assertEquals(listOf("c", "a"), removed)
    }

    @Test
    fun ownerChangeCreatesANewFrameButKeepsIdenticalTimelineKeys() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("b"), message("a"))
        val first = cache.of(items, isPeerTyping = false, owner = "chat-a", revision = 5L) as ArrivalKeyFrame

        val next = cache.of(items, isPeerTyping = false, owner = "chat-b", revision = 5L) as ArrivalKeyFrame

        assertNotSame(first, next)
        assertSame(first.rowKeys, next.rowKeys)
        assertEquals(listOf("b", "a"), next)
    }

    @Test
    fun typingToggleReusesTheUnderlyingTimelineKeys() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("b"), message("a"))
        val idle = cache.of(items, isPeerTyping = false) as ArrivalKeyFrame
        val typing = cache.of(items, isPeerTyping = true) as ArrivalKeyFrame

        assertSame(idle.rowKeys, typing.rowKeys)
        assertEquals(listOf("b", "a"), idle)
        assertEquals(listOf(typingKey, "b", "a"), typing)
    }

    @Test
    fun theTypingRowIsFirstAndTogglingItRebuilds() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(message("b"), message("a"))
        val idle = cache.of(items, isPeerTyping = false)
        val typing = cache.of(items, isPeerTyping = true)

        assertEquals(listOf("b", "a"), idle)
        assertEquals(listOf(typingKey, "b", "a"), typing)
        assertNotSame(idle, typing)
        // Returning to idle is a real change too: only the last frame is cached.
        assertNotSame(idle, cache.of(items, isPeerTyping = false))
    }

    @Test
    fun nonMessageRowsKeepTheirKeysInOrder() {
        val cache = RowKeys()
        val items: List<ChatItemUi> = listOf(separator("day-2"), event("event-1"), message("a"))

        assertEquals(listOf("day-2", "event-1", "a"), cache.of(items, isPeerTyping = true).drop(1))
    }

    @Test
    fun theDirectTimelineKeyComparisonDetectsEveryKindOfChange() {
        val items: List<ChatItemUi> = listOf(message("b"), message("a"))
        val keys = listOf("b", "a")

        assertTrue(itemsHaveSameItemKeys(items, keys))
        assertFalse(itemsHaveSameItemKeys(items, keys.drop(1)))
        assertFalse(itemsHaveSameItemKeys(items, keys + "c"))
        assertFalse(itemsHaveSameItemKeys(items, listOf("a", "b")))
        assertFalse(itemsHaveSameItemKeys(items, listOf("x", "a")))
    }

    @Test
    fun manyFieldChangeFramesReuseOneList() {
        val cache = RowKeys()
        var items: List<ChatItemUi> = (1..40).map { message("m-$it") }
        val first = cache.of(items, isPeerTyping = false)

        repeat(25) { frame ->
            items = items.map { (it as MessageItemUi).copy(time = "12:$frame") }
            assertSame(first, cache.of(items, isPeerTyping = false))
        }
        assertEquals(40, first.size)
    }

    @Test
    fun randomizedSequencesMatchAnEagerBuilder() {
        val cache = RowKeys()
        var items: List<ChatItemUi> = (1..12).map { message("m-$it") }
        var typing = false
        repeat(2_000) { index ->
            when (index % 7) {
                0 -> typing = !typing
                1 -> items = items.dropLast(1)
                2 -> items = listOf(message("new-$index")) + items
                3 -> items = items.map { row ->
                    (row as? MessageItemUi)?.copy(time = "12:$index") ?: row
                }
                4 -> items = items + separator("day-$index")
                5 -> items = items.reversed()
            }
            val expected = eager(items, typing)
            assertEquals(expected, cache.of(items, typing), "frame $index")
        }
    }
}
