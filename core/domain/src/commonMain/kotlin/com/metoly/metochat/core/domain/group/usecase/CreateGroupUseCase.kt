@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.user.UserId

public class CreateGroupUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(title: String, memberIds: List<UserId>): AppResult<ConversationId, GroupError> =
        repository.createGroup(title, memberIds)

    public suspend fun resume(
        conversationId: ConversationId, title: String, memberIds: List<UserId>,
    ): AppResult<ConversationId, GroupError> = repository.resumeGroupCreation(conversationId, title, memberIds)
}
