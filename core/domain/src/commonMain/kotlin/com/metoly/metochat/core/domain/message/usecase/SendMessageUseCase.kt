package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError

/**
 * Sends a text message: trims it, validates it and hands it to the repository, which shows it
 * immediately and delivers it in the background. Fails only for invalid text.
 */
public class SendMessageUseCase(private val repository: MessageRepository) {
    public operator fun invoke(conversationId: ConversationId, text: String): EmptyResult<MessageError> {
        val body = MessageValidator.normalize(text)
        MessageValidator.validate(body)?.let { error -> return AppResult.Failure(error) }
        repository.sendMessage(conversationId, MessageContent.Text(body))
        return AppResult.Success(Unit)
    }
}
