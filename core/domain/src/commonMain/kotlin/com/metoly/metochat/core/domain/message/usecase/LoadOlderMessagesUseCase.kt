@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError

public class LoadOlderMessagesUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(conversationId: ConversationId): EmptyResult<MessageError> =
        repository.loadOlderMessages(conversationId)
}
