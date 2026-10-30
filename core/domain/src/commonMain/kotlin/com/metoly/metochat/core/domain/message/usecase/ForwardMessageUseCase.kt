@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.forwardDraftOf
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.resentDraftOf
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/**
 * Forwards a stored message into another conversation (ADR 0005 §8).
 *
 * The message is read from the device database, so the policy is checked against what the user
 * actually sees: a tombstone, a membership event and a kind this app version cannot render are
 * refused here ([MessageError.ActionNotAllowed]) and never reach the server.
 *
 * Which of the two transports runs is the content's decision, not the caller's: a message with no
 * file is copied by the server in one round trip, and a message with one is downloaded and sent
 * again as a draft, so the target conversation gets its own copy (see [forwardDraftOf]).
 *
 * A message of an *encrypted* conversation has no transport to choose: its row is ciphertext, which
 * the server cannot copy and nobody else could open. It is read here, and the copy goes out through
 * the send path like any message this device writes — sealed again for the conversation it lands in
 * (ADR 0048 §2.3).
 *
 * The same is true the other way round: when the *target* conversation seals its messages — an E2EE
 * chat, or a group the server has switched on (ADR 0057) — a server-side copy would store the
 * message in the clear there, so a plaintext source is re-sent through the send path as well.
 */
public class ForwardMessageUseCase(
    private val repository: MessageRepository,
    private val sendMessage: SendMessageUseCase,
    private val downloadMedia: DownloadMediaUseCase,
    private val decryptMessage: DecryptMessageUseCase,
) {

    /** Forwards the message [sourceId] into [targetConversationId]. */
    public suspend operator fun invoke(
        sourceId: MessageId,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError> {
        val source = repository.storedMessage(sourceId) ?: return AppResult.Failure(MessageError.MessageNotFound)
        if (!MessageActionPolicy.canForward(source)) return AppResult.Failure(MessageError.ActionNotAllowed)
        if (source.content is MessageContent.Encrypted) {
            val opened = when (val decrypted = decryptMessage(source.id)) {
                is AppResult.Failure -> return AppResult.Failure(decrypted.error)
                is AppResult.Success -> decrypted.data
            }
            return when (val draft = resentDraftOf(opened, downloadMedia)) {
                is AppResult.Failure -> AppResult.Failure(draft.error)
                is AppResult.Success -> sendMessage(targetConversationId, draft.data)
            }
        }
        if (repository.requiresSealedSend(targetConversationId)) {
            // Nothing plaintext may be written into the target: seal the copy on this device.
            return when (val draft = resentDraftOf(source.content, downloadMedia)) {
                is AppResult.Failure -> AppResult.Failure(draft.error)
                is AppResult.Success -> sendMessage(targetConversationId, draft.data)
            }
        }
        return when (val draft = forwardDraftOf(source.content, downloadMedia)) {
            is AppResult.Failure -> AppResult.Failure(draft.error)
            // A file goes through the send path (queued, with its own copy); without one the
            // server copies the stored row, which is online-only like every stored-message action.
            is AppResult.Success -> draft.data?.let { sendMessage(targetConversationId, it) }
                ?: repository.forwardMessage(source.id, targetConversationId)
        }
    }
}
