@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId

/** Pins a chat for the signed-in user, or unpins it with `false` (see [ConversationRepository.setConversationPinned]). */
public class SetConversationPinnedUseCase(private val repository: ConversationRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, pinned: Boolean): EmptyResult<ConversationError> =
        repository.setConversationPinned(conversationId, pinned)
}
