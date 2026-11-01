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
import com.metoly.metochat.core.model.message.StickerArt

/**
 * Forwards a stored message into another conversation (ADR 0005 §8).
 *
 * The message is read from the device's history, so the policy is checked against what the user
 * actually sees: a tombstone, a membership event and a kind this app version cannot render are
 * refused here ([MessageError.ActionNotAllowed]) and never reach the server.
 *
 * Native MLS forwards use the repository's authenticated source window. File-free content gets
 * a fresh target-bound MLS wire; media is opened from its authenticated source reference and
 * queued with fresh per-object keys and ciphertext through the target's native send path. Neither
 * may be copied by the legacy relay. For a known legacy conversation, a file-free message is
 * copied by the server in one round trip; a file is downloaded and sent again as a draft
 * (see [forwardDraftOf]).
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
        val sourceMls = repository.isNativeMlsConversation(source.conversationId)
        val targetMls = repository.isNativeMlsConversation(targetConversationId)
        if (sourceMls == null || targetMls == null) return AppResult.Failure(MessageError.EncryptionFailed)
        if (sourceMls || targetMls) {
            if (!sourceMls || !targetMls) return AppResult.Failure(MessageError.ActionNotAllowed)
            // A Room row is not proof of MLS provenance. The repository reopens the authenticated
            // native source itself, checks the target's send gate BEFORE calling the downloader,
            // and queues new encrypted objects (never the source chat's key/path).
            return when (val content = source.content) {
                is MessageContent.Image, is MessageContent.MultiImage, is MessageContent.Video,
                is MessageContent.Audio, is MessageContent.AudioFile, is MessageContent.Document ->
                    repository.forwardNativeMlsMedia(source.id, targetConversationId) { authenticated ->
                        resentDraftOf(authenticated, downloadMedia)
                    }
                is MessageContent.Sticker -> if (content.art is StickerArt.Uploaded) {
                    repository.forwardNativeMlsMedia(source.id, targetConversationId) { authenticated ->
                        resentDraftOf(authenticated, downloadMedia)
                    }
                } else repository.forwardMessage(source.id, targetConversationId)
                else -> repository.forwardMessage(source.id, targetConversationId)
            }
        }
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
