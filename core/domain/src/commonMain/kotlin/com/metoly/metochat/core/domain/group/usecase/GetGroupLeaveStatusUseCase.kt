package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus

/** Read-only; viewing group settings must never create a leave request. */
public class GetGroupLeaveStatusUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(conversationId: ConversationId): AppResult<GroupLeaveStatus, GroupError> =
        repository.leaveStatus(conversationId)
}
