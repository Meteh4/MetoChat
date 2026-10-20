@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError

public class LoadMoreConversationsUseCase(private val repository: ConversationRepository) {

    /** [archived] grows the Archive instead of the chat list (ADR 0033). */
    public suspend operator fun invoke(archived: Boolean = false): EmptyResult<ConversationError> =
        repository.loadMoreConversations(archived)
}
