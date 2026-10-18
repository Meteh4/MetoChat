@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.paging.PagedList
import kotlinx.coroutines.flow.Flow

public class ObserveGroupsUseCase(private val repository: GroupRepository) {
    public operator fun invoke(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>> = repository.observeGroups()
}
