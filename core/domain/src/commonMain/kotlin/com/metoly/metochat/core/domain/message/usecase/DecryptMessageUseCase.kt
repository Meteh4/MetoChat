@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.domain.message.repository.MessageRepository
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
 * Returns [MessageError.DecryptionFailed] when the ciphertext is corrupt, was sealed for another
 * device, or this device has no identity key yet, and [MessageError.KeyUntrusted] when the sender's
 * device key is not the one the conversation is pinned to.
 */
public class DecryptMessageUseCase(
    private val crypto: CryptoPlatform,
    private val repository: MessageRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    /**
     * Decrypts [messageId] when it carries E2EE ciphertext; returns the stored content unchanged
     * when it is not encrypted.
     */
    public suspend operator fun invoke(messageId: MessageId): AppResult<MessageContent, MessageError> {
        val stored = repository.storedMessage(messageId)
            ?: return AppResult.Failure(MessageError.MessageNotFound)

        val content = stored.content
        if (content !is MessageContent.Encrypted) {
            return AppResult.Success(content)
        }

        // The keys this conversation is pinned to: a message sealed by any other key is refused
        // with KeyUntrusted instead of being displayed as the peer's text (ADR 0048).
        val peerKeys = runCatching { repository.e2eePeerKeys(stored.conversationId) }.getOrDefault(emptyList())

        val plaintext = withContext(dispatcher) {
            runCatching {
                crypto.decryptSession(
                    EncryptedMessage(
                        ciphertext = content.ciphertext,
                        nonce = content.nonce,
                        senderKeyId = content.senderKeyId,
                    ),
                    expectedSenderKeys = peerKeys,
                )
            }
        }

        return plaintext.fold(
            onSuccess = { bytes ->
                // A sealed message carries the whole content (text, caption, location, sticker) in
                // a versioned envelope; a payload without it is raw text from an earlier build.
                AppResult.Success(SealedContent.decode(bytes) ?: MessageContent.Text(bytes.decodeToString()))
            },
            onFailure = { error -> AppResult.Failure(error.toMessageError()) },
        )
    }
}

/** Maps a failed decryption to the error the chat bubble shows. */
private fun Throwable.toMessageError(): MessageError = when ((this as? CryptoException)?.error) {
    CryptoError.DecryptionFailed,
    CryptoError.SessionMissing,
    CryptoError.KeyNotFound,
    -> MessageError.DecryptionFailed
    CryptoError.KeyUntrusted -> MessageError.KeyUntrusted
    CryptoError.EncryptionFailed,
    is CryptoError.Unexpected,
    null,
    -> MessageError.Unknown
}
