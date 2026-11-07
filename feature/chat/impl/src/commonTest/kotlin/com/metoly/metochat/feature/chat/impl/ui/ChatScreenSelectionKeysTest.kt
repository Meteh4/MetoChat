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
}
