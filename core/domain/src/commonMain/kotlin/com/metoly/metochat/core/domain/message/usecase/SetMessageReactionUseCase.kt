@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/** Reacts to a message with [emoji]; `null` removes the user's reaction. */
public class SetMessageReactionUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(messageId: MessageId, emoji: String?): EmptyResult<MessageError> =
        repository.setReaction(messageId, emoji?.trim()?.ifEmpty { null })
}
