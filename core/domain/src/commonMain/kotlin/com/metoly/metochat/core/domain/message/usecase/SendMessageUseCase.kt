@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.ReplyPreview

/**
 * Sends a message of any kind: normalizes and validates the draft and hands it to the repository,
 * which shows it immediately and delivers it in the background. Validation or a lost signed-in
 * owner can refuse the request before queuing; later delivery failures appear in the timeline.
 */
public class SendMessageUseCase(private val repository: MessageRepository) {

    /** Sends [draft]; with [replyTo], as a reply quoting that message. */
    public operator fun invoke(
        conversationId: ConversationId,
        draft: MessageDraft,
        replyTo: ReplyPreview? = null,
    ): EmptyResult<MessageError> {
        val normalized = MessageDraftValidator.normalize(draft)
        MessageDraftValidator.validate(normalized)?.let { error -> return AppResult.Failure(error) }
        if (!repository.sendMessage(conversationId, normalized, replyTo)) {
            return AppResult.Failure(MessageError.SessionExpired)
        }
        return AppResult.Success(Unit)
    }

    /** Sends a text message. */
    public operator fun invoke(conversationId: ConversationId, text: String, replyTo: ReplyPreview? = null): EmptyResult<MessageError> =
        invoke(conversationId, MessageDraft.Text(text), replyTo)
}
