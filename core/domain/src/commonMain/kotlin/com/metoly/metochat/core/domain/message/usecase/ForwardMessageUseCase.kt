@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/**
 * Forwards a stored message into another conversation.
 *
 * The UX is "Forward" (ADR 0005 §8): the user picks a message and a target chat; the message's
 * content is copied into the target with a fresh `client_id`. Media keeps the same Storage bytes
 * (server `forward_message` reuses the path; fallback is download → re-upload via Draft).
 *
 * Policy is mirrored here for instant UI feedback; the server re-validates and may still refuse
 * with [MessageError.ActionNotAllowed] / [MessageError.MessageNotFound].
 */
public class ForwardMessageUseCase(
    private val repository: MessageRepository,
) {

    /**
     * Forwards [source] into [targetConversationId]. Fails fast if the message cannot be forwarded.
     *
     * @param source the stored message to forward; must have an id and be forwardable.
     */
    public suspend operator fun invoke(
        source: Message,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError> {
        if (!MessageActionPolicy.canForward(source)) return AppResult.Failure(MessageError.ActionNotAllowed)
        return repository.forwardMessage(source.id, targetConversationId)
    }

    /** Convenience when only ids are known (the repository will load the source if needed). */
    public suspend operator fun invoke(
        sourceId: MessageId,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError> = repository.forwardMessage(sourceId, targetConversationId)
}
