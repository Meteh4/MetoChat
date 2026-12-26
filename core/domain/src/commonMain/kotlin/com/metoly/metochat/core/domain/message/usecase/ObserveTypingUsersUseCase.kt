@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

public class ObserveTypingUsersUseCase(private val repository: TypingRepository) {
    public operator fun invoke(conversationId: ConversationId): Flow<Set<UserId>> =
        repository.observeTypingUserIds(conversationId)
}
