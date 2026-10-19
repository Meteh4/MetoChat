@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import kotlinx.coroutines.flow.Flow

public class ObserveConversationUseCase(private val repository: ConversationRepository) {
    public operator fun invoke(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        repository.observeConversation(id)
}
