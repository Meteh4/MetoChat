@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

public class SetMessageReactionUseCase(
    private val repository: MessageRepository,
) {
    public suspend operator fun invoke(messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
        val canonical = emoji
            ?.let(MessageActionPolicy::canonicalizeReactionEmoji)
            ?.takeIf { it.isNotEmpty() }
        if (canonical != null) {
            if (MessageActionPolicy.codePointCount(canonical) > MessageActionPolicy.MAX_REACTION_CODE_POINTS) {
                return AppResult.Failure(MessageError.TooLong(MessageActionPolicy.MAX_REACTION_CODE_POINTS))
            }
            if (!MessageActionPolicy.isValidReactionEmoji(canonical)) {
                return AppResult.Failure(MessageError.ActionNotAllowed)
            }
        }
        return repository.setReaction(messageId, canonical)
    }
}
