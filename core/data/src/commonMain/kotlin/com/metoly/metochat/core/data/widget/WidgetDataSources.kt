@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * The two Room queries the widget publisher needs (ADR 0049 §2). A narrow port instead of the whole
 * DAOs keeps the publisher's state machine testable without Room and documents that the device
 * database is the only source of its data (R-OFF-1).
 */
internal interface WidgetDataSources {

    fun conversations(): Flow<List<ConversationEntity>>

    /** Newest incoming messages, at most [perChat] per conversation, [limit] in total. */
    fun recentMessages(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>>
}

internal class RoomWidgetDataSources(
    private val conversations: ConversationDao,
    private val messages: MessageDao,
) : WidgetDataSources {

    override fun conversations(): Flow<List<ConversationEntity>> = conversations.observeWidgetConversations()

    override fun recentMessages(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>> =
        messages.observeRecentIncomingBalanced(viewerId, perChat, limit)
}
