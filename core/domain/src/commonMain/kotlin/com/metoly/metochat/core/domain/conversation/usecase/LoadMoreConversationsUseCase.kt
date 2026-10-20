@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationList

public class LoadMoreConversationsUseCase(private val repository: ConversationRepository) {

    /** [list] grows the Archive instead of the chat list (ADR 0033). */
    public suspend operator fun invoke(list: ConversationList = ConversationList.Chats): EmptyResult<ConversationError> =
        repository.loadMoreConversations(list)
}
