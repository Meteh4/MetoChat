@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId

public class RetryMessageUseCase(private val repository: MessageRepository) {
    public operator fun invoke(conversationId: ConversationId, clientId: ClientMessageId) {
        repository.retryMessage(conversationId, clientId)
    }
}
