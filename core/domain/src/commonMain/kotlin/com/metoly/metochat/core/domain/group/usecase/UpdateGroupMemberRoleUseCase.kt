@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.user.UserId

public class UpdateGroupMemberRoleUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(
        conversationId: ConversationId,
        memberId: UserId,
        role: ConversationRole,
    ): EmptyResult<GroupError> = repository.updateMemberRole(conversationId, memberId, role)
}
