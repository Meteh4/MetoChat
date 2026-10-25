@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId

/**
 * Decrypts an [MessageContent.Encrypted] message into plaintext [MessageContent.Text].
 *
 * Runs off the main thread (Dispatchers.Default) because Double Ratchet decryption is CPU-bound.
 * Returns [MessageError.DecryptionFailed] when the ciphertext is corrupt or the session is missing,
 * and [MessageError.KeyUntrusted] when the sender's device key is not trusted.
 */
public class DecryptMessageUseCase(
    private val crypto: CryptoPlatform,
    private val repository: MessageRepository,
) {

    /**
     * Decrypts [messageId] if it carries E2EE ciphertext. Returns the decrypted [MessageContent.Text],
     * or the original content when it is not encrypted.
     */
    public suspend fun invoke(messageId: MessageId): AppResult<MessageContent, MessageError> {
        val stored = repository.storedMessage(messageId)
            ?: return AppResult.Failure(MessageError.MessageNotFound)

        val content = stored.content
        if (content !is MessageContent.Encrypted) {
            return AppResult.Success(content)
        }

        return runCatching {
            val plaintext = crypto.decryptSession(
                EncryptedMessage(
                    ciphertext = content.ciphertext,
                    nonce = content.nonce,
                    senderKeyId = content.senderKeyId,
                ),
            )
            val text = String(plaintext)
            MessageContent.Text(text)
        }.onFailure { error ->
            when (error) {
                is CryptoError.DecryptionFailed -> return AppResult.Failure(MessageError.DecryptionFailed)
                is CryptoError.SessionMissing -> return AppResult.Failure(MessageError.DecryptionFailed)
                is CryptoError.KeyUntrusted -> return AppResult.Failure(MessageError.KeyUntrusted)
                else -> return AppResult.Failure(MessageError.Unknown)
            }
        }.getOrDefault(AppResult.Failure(MessageError.DecryptionFailed))
    }
}
