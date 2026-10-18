@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.user.UserId

/** Reports a user to the moderators; [conversationId] names the chat the report is made from. */
public class ReportUserUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(
        userId: UserId,
        reason: ReportReason,
        details: String? = null,
        conversationId: ConversationId? = null,
    ): EmptyResult<FriendError> = repository.reportUser(userId, reason, details, conversationId)
}
