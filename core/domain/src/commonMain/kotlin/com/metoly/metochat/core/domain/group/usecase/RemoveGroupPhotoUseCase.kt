@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.group.GroupError

/** Takes a group's photo away again; the group shows its placeholder afterward. Administrators only. */
public class RemoveGroupPhotoUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(conversationId: ConversationId): EmptyResult<GroupError> =
        repository.removeGroupPhoto(conversationId)
}
