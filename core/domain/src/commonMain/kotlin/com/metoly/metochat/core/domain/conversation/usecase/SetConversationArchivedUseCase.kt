@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId

/** Archives a chat for the signed-in user, or unarchives it with `false` (see [ConversationRepository.setConversationArchived]). */
public class SetConversationArchivedUseCase(private val repository: ConversationRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, archived: Boolean): EmptyResult<ConversationError> =
        repository.setConversationArchived(conversationId, archived)
}
