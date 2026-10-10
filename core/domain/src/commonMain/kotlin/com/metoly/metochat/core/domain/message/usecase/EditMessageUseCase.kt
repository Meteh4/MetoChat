package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/**
 * Changes the text of an own message, or the caption of an own media message. The text is
 * normalized like a new message; an empty caption removes it, an empty text is refused.
 */
public class EditMessageUseCase(private val repository: MessageRepository) {

    public suspend operator fun invoke(
        conversationId: ConversationId,
        messageId: MessageId,
        text: String,
        isCaption: Boolean,
    ): EmptyResult<MessageError> {
        val normalized = MessageValidator.normalize(text)
        if (isCaption && normalized.isEmpty()) return repository.editMessage(conversationId, messageId, null)
        MessageValidator.validate(normalized)?.let { error -> return AppResult.Failure(error) }
        return repository.editMessage(conversationId, messageId, normalized)
    }
}
