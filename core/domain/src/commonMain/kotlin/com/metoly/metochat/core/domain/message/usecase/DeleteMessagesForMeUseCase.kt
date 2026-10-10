package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

public class DeleteMessagesForMeUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, messageIds: List<MessageId>): EmptyResult<MessageError> =
        if (messageIds.isEmpty()) AppResult.Success(Unit) else repository.deleteMessagesForMe(conversationId, messageIds.distinct())
}
