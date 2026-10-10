package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/** Stars or unstars a message for the signed-in user only. */
public class SetMessageStarUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, messageId: MessageId, starred: Boolean): EmptyResult<MessageError> =
        repository.setStarred(conversationId, messageId, starred)
}
