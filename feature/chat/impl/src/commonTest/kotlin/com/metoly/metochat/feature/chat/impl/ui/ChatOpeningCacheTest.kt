@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChatOpeningCacheTest {

    private val conversationId = ConversationId("conversation")
    private var userId: String? = "me"
    private val cache = ChatOpeningCache(currentUserId = { userId })

    @Test
    fun aWarmOpeningGetsTheLastRenderableState() {
        val messages = MessagesState(isLoaded = true, viewerId = "me")
        cache.put(conversationId, messages)

        assertSame(messages, cache.initialMessages(conversationId))
    }

    @Test
    fun anAccountSwitchDropsThePreviousUsersSnapshots() {
        cache.put(conversationId, MessagesState(isLoaded = true, viewerId = "me"))

        userId = "other"
        assertNull(cache.initialMessages(conversationId))

        // Switching back does not resurrect data already dropped by the other account's read.
        userId = "me"
        assertNull(cache.initialMessages(conversationId))
    }

    @Test
    fun signingOutDropsTheSnapshots() {
        cache.put(conversationId, MessagesState(isLoaded = true, viewerId = "me"))

        userId = null

        assertNull(cache.initialMessages(conversationId))
        userId = "me"
        assertNull(cache.initialMessages(conversationId))
    }
}
