@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import kotlinx.coroutines.flow.Flow

public class ObserveConversationsUseCase(private val repository: ConversationRepository) {
    public operator fun invoke(): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> =
        repository.observeConversations()
}
