@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlinx.collections.immutable.persistentListOf

class ChatUiStateEqualityTest {

    private val row = DaySeparatorUi(key = "day", label = DateLabel.Today)

    @Test
    fun identicalTimelineReferenceMakesEquivalentScreenState() {
        val items = persistentListOf<ChatItemUi>(row)
        val first = ChatUiState(items = items)
        val second = ChatUiState(items = items)

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }

    @Test
    fun indexOwnerAndRevisionParticipateInStateEquality() {
        val items = persistentListOf<ChatItemUi>(row)
        val first = ChatUiState(items = items, itemIndexOwner = "conversation-a", itemIndexRevision = 3L)

        assertNotEquals(first, first.copy(itemIndexRevision = 4L))
        assertNotEquals(first, first.copy(itemIndexOwner = "conversation-b"))
        assertNotEquals(first, first.copy(burstRevision = 1L))
    }

    @Test
    fun distinctEqualTimelineListsAreNotComparedStructurally() {
        val firstItems = persistentListOf<ChatItemUi>(row)
        val secondItems = persistentListOf<ChatItemUi>().add(row.copy())
        assertNotSame(firstItems, secondItems)
        assertEquals(firstItems, secondItems)

        val first = ChatUiState(items = firstItems)
        val second = ChatUiState(items = secondItems)

        assertNotEquals(first, second)
        // Hash collisions are valid; hashing must not walk the timeline just to match equals.
        assertEquals(first.hashCode(), second.hashCode())
        assertSame(firstItems, first.items)
    }
}
