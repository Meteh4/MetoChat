@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import kotlinx.coroutines.flow.Flow

public class ObserveMessagesUseCase(private val repository: MessageRepository) {
    public operator fun invoke(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> =
        repository.observeMessages(conversationId)
}
