@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.map
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.SealedContent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decrypts an [MessageContent.Encrypted] message into plaintext [MessageContent.Text].
 *
 * Runs off the main thread ([dispatcher]): opening a message is ECDH + HKDF + AES-GCM.
 * Returns [MessageError.KeyUnavailable] while trusted participants, a peer pin, or the local
 * identity are unavailable; [MessageError.KeyUntrusted] for an incompatible sender key or role;
 * and [MessageError.DecryptionFailed] for ciphertext this device cannot open or authenticate.
 */
public class DecryptMessageUseCase(
    private val crypto: CryptoPlatform,
    private val repository: MessageRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    /** Only local, trust-scoped facts; no remote key lookup and no private key leaves crypto. */
    public suspend fun openingKeyState(conversationId: ConversationId): OpeningKeyState {
        val participants = repository.directMessageParticipants(conversationId)
        return OpeningKeyState(
            localIdentityKeyId = crypto.identityOrNull()?.keyId,
            pinnedPeerKey = repository.pinnedPeerKeyForOpening(conversationId),
            isPinUntrusted = repository.isPeerKeyUntrusted(conversationId),
            localAccountId = participants?.self?.value,
            peerAccountId = participants?.peer?.value,
        )
    }

    /**
     * Decrypts [messageId] when it carries E2EE ciphertext; returns the stored content unchanged
     * when it is not encrypted.
     */
    public suspend operator fun invoke(messageId: MessageId): AppResult<MessageContent, MessageError> =
        openWithReply(messageId).map { it.content }

    /** Opens the same payload together with its authenticated, optional reply snapshot. */
    public suspend fun openWithReply(messageId: MessageId): AppResult<SealedContent.Opened.Content, MessageError> {
        val stored = repository.storedMessage(messageId)
            ?: return AppResult.Failure(MessageError.MessageNotFound)

        val content = stored.content
        if (content !is MessageContent.Encrypted) {
            return AppResult.Success(SealedContent.Opened.Content(content))
        }

        // Group ciphertext (ADR 0057) carries its epoch and signature; it is opened with the
        // sender's pinned epoch key and verified before anything is shown. A row without those
        // markers is not a group message, and a group message is never opened by the direct path.
        val groupEpoch = content.groupEpoch
        if (groupEpoch != null) {
            val opened = runCatching { repository.openGroupMessage(stored) }.getOrNull()
                ?: return AppResult.Failure(MessageError.DecryptionFailed)
            return AppResult.Success(opened)
        }

        // `sender_id` comes from the server; the conversation's participants come from local
        // account/conversation state. A relabelled self-copy must never become a peer message, nor
        // may a peer ciphertext be shown as our own. If the peer/account cannot be resolved, show
        // no plaintext rather than trusting a server-authored row label (ADR 0048 §2.3.1).
        val participants = suspendRunCatching { repository.directMessageParticipants(stored.conversationId) }
            .getOrNull() ?: return AppResult.Failure(MessageError.KeyUnavailable)
        if (participants.self == participants.peer) return AppResult.Failure(MessageError.KeyUntrusted)
        val expectedSelfCopy = when (stored.senderId) {
            participants.self -> true
            participants.peer -> false
            else -> return AppResult.Failure(MessageError.KeyUntrusted)
        }

        // No pin (or a failed lookup) is an empty allowed-key list, never an unrestricted sender.
        // Own copies remain readable, but only when the locally resolved sender really is us.
        val peerKeys = suspendRunCatching { repository.e2eePeerKeys(stored.conversationId) }.getOrDefault(emptyList())
        if (!expectedSelfCopy && peerKeys.isEmpty()) {
            val untrusted = suspendRunCatching { repository.isPeerKeyUntrusted(stored.conversationId) }.getOrDefault(false)
            return AppResult.Failure(if (untrusted) MessageError.KeyUntrusted else MessageError.KeyUnavailable)
        }

        val plaintext = withContext(dispatcher) {
            runCatching {
                crypto.decryptSession(
                    EncryptedMessage(
                        ciphertext = content.ciphertext,
                        nonce = content.nonce,
                        senderKeyId = content.senderKeyId,
                    ),
                    expectedSenderKeys = peerKeys,
                    expectedSelfCopy = expectedSelfCopy,
                )
            }
        }

        // The envelope names the message it was sealed for, so a row moved into another
        // conversation — or an old payload re-delivered under a new client id — is refused here
        // instead of being shown as this message (review 2026-10-26, F-14 and F-15).
        val context = SealedContent.Context(
            conversationId = stored.conversationId.value,
            clientId = stored.clientId.value,
        )

        return plaintext.fold(
            onSuccess = { bytes ->
                // A sealed message carries the whole content (text, caption, location, sticker) in
                // a versioned envelope; a payload without it is raw text from an earlier build.
                when (val opened = SealedContent.open(bytes, context)) {
                    is SealedContent.Opened.Content -> AppResult.Success(opened)
                    is SealedContent.Opened.RawText -> AppResult.Success(
                        SealedContent.Opened.Content(MessageContent.Text(opened.text)),
                    )
                    is SealedContent.Opened.Refused -> AppResult.Failure(MessageError.DecryptionFailed)
                }
            },
            onFailure = { error -> AppResult.Failure(error.toMessageError()) },
        )
    }
}

/** Maps a failed decryption to the error the chat bubble shows. */
private fun Throwable.toMessageError(): MessageError = when ((this as? CryptoException)?.error) {
    CryptoError.DecryptionFailed,
    CryptoError.SessionMissing,
    -> MessageError.DecryptionFailed
    CryptoError.KeyNotFound -> MessageError.KeyUnavailable
    CryptoError.KeyUntrusted -> MessageError.KeyUntrusted
    CryptoError.EncryptionFailed,
    is CryptoError.Unexpected,
    null,
    -> MessageError.Unknown
}
