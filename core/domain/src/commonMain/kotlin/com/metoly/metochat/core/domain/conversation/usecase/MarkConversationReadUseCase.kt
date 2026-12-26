@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId

public class MarkConversationReadUseCase(private val repository: ConversationRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> =
        repository.markAsRead(conversationId, lastMessageId)
}
