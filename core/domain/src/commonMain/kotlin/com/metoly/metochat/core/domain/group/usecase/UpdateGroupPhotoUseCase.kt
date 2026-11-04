@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.media.LocalFile

public class UpdateGroupPhotoUseCase(private val repository: GroupRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, photo: LocalFile): EmptyResult<GroupError> =
        repository.updateGroupPhoto(conversationId, photo)

    /** The chosen photo belongs to an already-created group; never allocate another MLS event
     * ID when an uncertain response is retried. */
    public suspend fun retryCreationPhoto(
        conversationId: ConversationId, photo: LocalFile, clientId: String,
    ): EmptyResult<GroupError> = repository.updateGroupCreationPhoto(conversationId, photo, clientId)
}
