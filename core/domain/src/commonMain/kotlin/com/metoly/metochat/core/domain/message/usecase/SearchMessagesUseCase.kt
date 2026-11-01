@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.paging.SearchPage

/**
 * One page of matching messages, newest first. Plaintext chats ask the server (R-PAGE-8).
 * MLS chats search the protected native history on this device, including unopened pages; other
 * encrypted chats search only the already-opened timeline. No encrypted query goes to the server.
 */
public class SearchMessagesUseCase(private val repository: MessageRepository) {

    /**
     * Whether [conversationId] can only be searched on this device: an E2EE chat or a group the
     * server has switched on (ADR 0048, ADR 0057).
     */
    public suspend fun isLocalOnly(conversationId: ConversationId): Boolean =
        repository.requiresSealedSend(conversationId)

    /** MLS's native history can scan older pages without making a server search request. */
    public suspend fun supportsFullLocalSearch(conversationId: ConversationId): Boolean =
        repository.supportsFullLocalSearch(conversationId)

    public suspend operator fun invoke(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor? = null,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> =
        repository.searchMessages(conversationId, query, after)
}
