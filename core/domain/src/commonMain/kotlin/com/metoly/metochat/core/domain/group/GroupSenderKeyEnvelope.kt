@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.GroupMessageSignature
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The membership epoch, sender and recipient to which one group key delivery belongs. */
public data class GroupSenderKeyContext(
    val groupId: String,
    val epoch: Long,
    val senderId: String,
    val recipientId: String,
)

/** Sender/epoch keys. The signing private key is present only in a self-addressed delivery. */
public class GroupSenderKeyMaterial(
    public val encryptionKey: ByteArray,
    public val signingPublicKey: String,
    public val signingPrivateKey: String? = null,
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
public class GroupSenderKeyEnvelopeCodec(private val crypto: CryptoPlatform) : GroupSenderKeyEnvelopes {
    private val json: Json = Json { ignoreUnknownKeys = false }
    private val signatures = GroupMessageSignature()

    /** Returns null for invalid inputs or a failed pairwise encryption. Never accepts partial keys. */
    override fun seal(context: GroupSenderKeyContext, material: GroupSenderKeyMaterial, recipientPublicKey: String): EncryptedMessage? {
        if (!context.valid() || material.encryptionKey.size != KEY_SIZE || !material.signingPublicKey.validSigningKey() ||
            recipientPublicKey.isBlank()
        ) return null
        return runCatching {
            val isSelf = context.senderId == context.recipientId
            if (isSelf) {
                val ownIdentity = crypto.identityOrNull() ?: return null
                if (crypto.fingerprintOf(recipientPublicKey) != ownIdentity.keyId ||
                    material.signingPrivateKey == null ||
                    !signatures.isKeyPair(material.signingPrivateKey, material.signingPublicKey)
                ) return null
            } else if (material.signingPrivateKey != null) {
                // Never place the sender's signing private key in another member's envelope.
                return null
            }
            val payload = Payload(
                version = FORMAT_VERSION,
                groupId = context.groupId,
                epoch = context.epoch,
                senderId = context.senderId,
                recipientId = context.recipientId,
                recipientKeyId = crypto.fingerprintOf(recipientPublicKey),
                key = material.encryptionKey,
                signingPublicKey = material.signingPublicKey,
                signingPrivateKey = material.signingPrivateKey,
            )
            val bytes = json.encodeToString(Payload.serializer(), payload).encodeToByteArray()
            if (bytes.size > MAX_PAYLOAD_BYTES) return null
            crypto.encryptSession(recipientPublicKey, bytes)
        }.getOrNull()
    }

    /**
     * Opens only this installation's delivery from the expected pinned sender. Context is supplied
     * by the caller's verified group state, not inferred from unauthenticated transport metadata.
     */
    override fun open(envelope: EncryptedMessage, context: GroupSenderKeyContext, expectedSenderKey: String): GroupSenderKeyMaterial? {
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
                payload.key.size != KEY_SIZE || !payload.signingPublicKey.validSigningKey()
            ) return null
            val isSelf = context.senderId == context.recipientId
            if (isSelf) {
                if (payload.signingPrivateKey == null ||
                    !signatures.isKeyPair(payload.signingPrivateKey, payload.signingPublicKey)
                ) return null
            } else if (payload.signingPrivateKey != null) {
                return null
            }
            GroupSenderKeyMaterial(payload.key, payload.signingPublicKey, payload.signingPrivateKey)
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
        val signingPublicKey: String,
        val signingPrivateKey: String?,
    )

    private companion object {
        const val FORMAT_VERSION = 3
        const val KEY_SIZE = 32
        const val MAX_ID_LENGTH = 128
        const val MAX_CIPHERTEXT_CHARS = 65536
        const val MAX_PAYLOAD_BYTES = 4096
        const val MAX_SIGNING_KEY_CHARS = 2048

        fun String.validSigningKey(): Boolean = isNotBlank() && length <= MAX_SIGNING_KEY_CHARS &&
            all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

        fun GroupSenderKeyContext.valid(): Boolean = epoch > 0 &&
            listOf(groupId, senderId, recipientId).all { it.isNotBlank() && it.length <= MAX_ID_LENGTH }
    }
}
