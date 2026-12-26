@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId

public class CreateDirectConversationUseCase(private val repository: ConversationRepository) {
    public suspend operator fun invoke(friendId: UserId): AppResult<ConversationId, ConversationError> =
        repository.createDirectConversation(friendId)
}
