@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId

/** Deletes a chat for the signed-in user only (see [ConversationRepository.deleteConversation]). */
public class DeleteConversationUseCase(private val repository: ConversationRepository) {
    public suspend operator fun invoke(conversationId: ConversationId): EmptyResult<ConversationError> =
        repository.deleteConversation(conversationId)
}
