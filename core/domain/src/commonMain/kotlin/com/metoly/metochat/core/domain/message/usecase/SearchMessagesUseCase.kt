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
 *
 * A conversation whose messages are sealed has nothing the server could match — its rows carry
 * ciphertext only — so the screen searches what this device has already opened
 * ([isLocalOnly]). Asking the server there would answer "no results" for a chat full of messages.
 */
public class SearchMessagesUseCase(private val repository: MessageRepository) {

    /**
     * Whether [conversationId] can only be searched on this device. In the QR-only release,
     * user-authored messages are always encrypted; the server cannot search their content.
     */
    public suspend fun isLocalOnly(conversationId: ConversationId): Boolean =
        repository.requiresSealedSend(conversationId)

    public suspend operator fun invoke(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor? = null,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> =
        repository.searchMessages(conversationId, query, after)
}
