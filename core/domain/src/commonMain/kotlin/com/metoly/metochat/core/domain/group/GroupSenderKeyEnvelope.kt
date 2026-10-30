@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The membership epoch, sender and recipient to which one group key delivery belongs. */
public data class GroupSenderKeyContext(
    val groupId: String,
    val epoch: Long,
    val senderId: String,
    val recipientId: String,
)

/**
 * Seals a group sender key for one member using the existing authenticated pairwise session.
 *
 * This is a key-distribution building block, not a group protocol: callers must independently
 * authenticate member identities, pin and verify keys, obtain a consistent membership epoch,
 * generate a fresh random key for every sender/epoch, deliver to *every* current member (including
 * the sender), and prevent plaintext fallback. The untrusted server can withhold or equivocate
 * about membership and deliveries. Do not use this alone to advertise group E2EE.
 */
public class GroupSenderKeyEnvelopeCodec(private val crypto: CryptoPlatform) {
    private val json: Json = Json { ignoreUnknownKeys = false }

    /** Returns null for invalid inputs or a failed pairwise encryption. Never accepts partial keys. */
    public fun seal(context: GroupSenderKeyContext, key: ByteArray, recipientPublicKey: String): EncryptedMessage? {
        if (!context.valid() || key.size != KEY_SIZE || recipientPublicKey.isBlank()) return null
        return runCatching {
            val payload = Payload(
                version = FORMAT_VERSION,
                groupId = context.groupId,
                epoch = context.epoch,
                senderId = context.senderId,
                recipientId = context.recipientId,
                recipientKeyId = crypto.fingerprintOf(recipientPublicKey),
                key = key,
            )
            crypto.encryptSession(recipientPublicKey, json.encodeToString(Payload.serializer(), payload).encodeToByteArray())
        }.getOrNull()
    }

    /**
     * Opens only this installation's delivery from the expected pinned sender. Context is supplied
     * by the caller's verified group state, not inferred from unauthenticated transport metadata.
     */
    public fun open(envelope: EncryptedMessage, context: GroupSenderKeyContext, expectedSenderKey: String): ByteArray? {
        if (!context.valid() || expectedSenderKey.isBlank() || envelope.senderKeyId.isBlank() ||
            envelope.ciphertext.length > MAX_CIPHERTEXT_CHARS || envelope.nonce.length > 256 ||
            envelope.senderKeyId.length > 256
        ) return null
        return runCatching {
            val identity = crypto.identityOrNull() ?: return null
            // decryptSession also opens a sender's own copies; never let that bypass the sender pin.
            if (crypto.fingerprintOf(expectedSenderKey) != envelope.senderKeyId) return null
            val bytes = crypto.decryptSession(envelope, expectedSenderKeys = listOf(expectedSenderKey))
            if (bytes.size > MAX_PAYLOAD_BYTES) return null
            val payload = json.decodeFromString(Payload.serializer(), bytes.decodeToString())
            if (payload.version != FORMAT_VERSION || payload.groupId != context.groupId ||
                payload.epoch != context.epoch || payload.senderId != context.senderId ||
                payload.recipientId != context.recipientId || payload.recipientKeyId != identity.keyId ||
                payload.key.size != KEY_SIZE
            ) return null
            payload.key
        }.getOrNull()
    }

    @Serializable
    private data class Payload(
        val version: Int,
        val groupId: String,
        val epoch: Long,
        val senderId: String,
        val recipientId: String,
        val recipientKeyId: String,
        val key: ByteArray,
    )

    private companion object {
        const val FORMAT_VERSION = 1
        const val KEY_SIZE = 32
        const val MAX_ID_LENGTH = 128
        const val MAX_CIPHERTEXT_CHARS = 65536
        const val MAX_PAYLOAD_BYTES = 4096

        fun GroupSenderKeyContext.valid(): Boolean = epoch > 0 &&
            listOf(groupId, senderId, recipientId).all { it.isNotBlank() && it.length <= MAX_ID_LENGTH }
    }
}
