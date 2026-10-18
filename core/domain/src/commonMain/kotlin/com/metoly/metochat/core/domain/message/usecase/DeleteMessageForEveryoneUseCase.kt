@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

public class DeleteMessageForEveryoneUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(messageId: MessageId): EmptyResult<MessageError> =
        repository.deleteMessageForEveryone(messageId)
}
