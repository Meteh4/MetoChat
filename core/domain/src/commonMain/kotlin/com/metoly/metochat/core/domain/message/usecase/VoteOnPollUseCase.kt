@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/** Votes on a poll: the signed-in user's choices replace the earlier ones. */
public class VoteOnPollUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> = repository.voteOnPoll(conversationId, messageId, optionIds)
}
