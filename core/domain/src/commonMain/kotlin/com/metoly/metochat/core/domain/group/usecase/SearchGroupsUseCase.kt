@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.paging.SearchPage

/** Searches group titles on the server in list order. */
public class SearchGroupsUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(
        query: String,
        after: ConversationCursor? = null,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, GroupError> = repository.searchGroups(query, after)
}
