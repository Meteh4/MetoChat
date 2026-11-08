@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlinx.collections.immutable.persistentListOf

class MessagesStateEqualityTest {

    private val row = DaySeparatorUi(key = "day", label = DateLabel.Today)

    @Test
    fun unchangedListReferencesReuseTheSameMessageFrame() {
        val items = persistentListOf<ChatItemUi>(row)
        val searchable = persistentListOf<com.metoly.metochat.core.model.message.Message>()
        val first = MessagesState(isLoaded = true, items = items, viewerId = "me", searchableMessages = searchable)
        val second = MessagesState(isLoaded = true, items = items, viewerId = "me", searchableMessages = searchable)

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }

    @Test
    fun equalButRebuiltTimelineListsAreNotDeepComparedByTheMessageState() {
        val firstItems = persistentListOf<ChatItemUi>(row)
        val rebuiltItems = persistentListOf<ChatItemUi>().add(row.copy())
        assertNotSame(firstItems, rebuiltItems)
        assertEquals(firstItems, rebuiltItems)

        val first = MessagesState(items = firstItems)
        val rebuilt = MessagesState(items = rebuiltItems)

        assertNotEquals(first, rebuilt)
        // The small scalar hash may collide; calculating it stays independent of timeline length.
        assertEquals(first.hashCode(), rebuilt.hashCode())
    }

    @Test
    fun scalarPagingAndIdentityChangesStillProduceDifferentFrames() {
        val items = persistentListOf<ChatItemUi>(row)
        val loaded = MessagesState(isLoaded = true, items = items, canLoadOlder = false)
        val canLoadOlder = loaded.copy(canLoadOlder = true)
        val differentViewer = loaded.copy(viewerId = "me")

        assertNotEquals(loaded, canLoadOlder)
        assertNotEquals(loaded, differentViewer)
        assertNotEquals(loaded, loaded.copy(burstRevision = 1L))
    }
}
