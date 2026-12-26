@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.SearchPage

/**
 * One page of the chats matching a search term, in the list's own order (R-PAGE-8). The server
 * answers it; while it cannot be reached the search falls back to the stored pages, which the
 * screen does because they are the list it already reads.
 */
public class SearchConversationsUseCase(private val repository: ConversationRepository) {

    /** [list] searches the Archive instead of the chat list, like the list on screen (ADR 0033). */
    public suspend operator fun invoke(
        query: String,
        after: ConversationCursor? = null,
        list: ConversationList = ConversationList.Chats,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> =
        repository.searchConversations(query, after, list)
}
