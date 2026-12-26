@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.group.GroupError

public class LoadMoreGroupsUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(): EmptyResult<GroupError> = repository.loadMoreGroups()
}
