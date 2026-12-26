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
 * One page of the messages of a conversation whose text matches [query], newest first; the server
 * answers it (R-PAGE-8). [after] continues after the oldest match of the previous page.
 */
public class SearchMessagesUseCase(private val repository: MessageRepository) {

    public suspend operator fun invoke(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor? = null,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> =
        repository.searchMessages(conversationId, query, after)
}
