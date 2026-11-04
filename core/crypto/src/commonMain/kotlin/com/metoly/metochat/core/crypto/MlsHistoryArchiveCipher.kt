@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable

/** Opaque, independently authenticated copy of ONE already completed MLS application record. */
@Serializable
public data class MlsHistorySealedRecord(
    public val keyId: String,
    public val nonce: String,
    public val ciphertext: String,
)

/**
 * A *history* key, not an MLS epoch, signer or SQLCipher key. Its 256 random bits MUST come from
 * an OS/cloud-synchronised recovery provider, never Supabase auth, a device ID or a password
 * derived from publicly available data. This primitive does not claim that provider exists.
 */
public class MlsHistoryArchiveCipher {
    public fun newKey(): ByteArray = CryptoPrimitives.randomBytes(KEY_BYTES)

    /** A public identifier only; SHA-256 of an independently random 256-bit key is not the key. */
    public fun keyId(key: ByteArray): String {
        require(key.size == KEY_BYTES) { "Invalid MLS history archive key" }
        return Bytes.hex(CryptoPrimitives.sha256(key))
    }

    public fun seal(
        key: ByteArray, ownerId: String, conversationId: String, messageId: String,
        plaintext: ByteArray,
    ): MlsHistorySealedRecord {
        val aad = context(ownerId, conversationId, messageId, keyId(key))
        require(plaintext.size in 1..MAX_PLAINTEXT) { "Invalid MLS history record size" }
        val nonce = CryptoPrimitives.randomBytes(NONCE_BYTES)
        val recordKey = CryptoPrimitives.hkdf(key, CryptoPrimitives.sha256(aad), KEY_INFO, KEY_BYTES)
        try {
            return MlsHistorySealedRecord(
                keyId = keyId(key), nonce = Bytes.encode(nonce),
                ciphertext = Bytes.encode(CryptoPrimitives.seal(recordKey, nonce, plaintext, aad)),
            )
        } finally {
            recordKey.fill(0)
            nonce.fill(0)
        }
    }

    /** Null on a wrong key, owner, conversation, message, nonce, noncanonical encoding or tag. */
    public fun open(
        key: ByteArray, ownerId: String, conversationId: String, messageId: String,
        record: MlsHistorySealedRecord,
    ): ByteArray? {
        if (key.size != KEY_BYTES || record.keyId != keyId(key) ||
            record.nonce.length != 16 || record.ciphertext.length !in 22..MAX_ENCODED
        ) return null
        val aad = runCatching { context(ownerId, conversationId, messageId, record.keyId) }
            .getOrNull() ?: return null
        val nonce = Bytes.decodeOrNull(record.nonce)?.takeIf {
            it.size == NONCE_BYTES && Bytes.encode(it) == record.nonce
        } ?: return null
        try {
            val ciphertext = Bytes.decodeOrNull(record.ciphertext)?.takeIf {
                it.size in 17..MAX_PLAINTEXT + TAG_BYTES && Bytes.encode(it) == record.ciphertext
            } ?: return null
            try {
                val recordKey = CryptoPrimitives.hkdf(key, CryptoPrimitives.sha256(aad), KEY_INFO, KEY_BYTES)
                try {
                    return runCatching { CryptoPrimitives.open(recordKey, nonce, ciphertext, aad) }
                        .getOrNull()?.takeIf { it.size in 1..MAX_PLAINTEXT }
                } finally { recordKey.fill(0) }
            } finally { ciphertext.fill(0) }
        } finally { nonce.fill(0) }
    }

    private fun context(owner: String, conversation: String, message: String, id: String): ByteArray {
        require(listOf(owner, conversation, message).all {
            runCatching { Uuid.parse(it).toString() == it }.getOrDefault(false)
        } && id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Invalid MLS history archive context"
        }
        return Bytes.concat(*listOf(DOMAIN, owner, conversation, message, id)
            .map { Bytes.lengthPrefixed(it.encodeToByteArray()) }.toTypedArray())
    }

    private companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BYTES = 16
        const val MAX_PLAINTEXT = 256 * 1024
        // Base64url without padding: maximum encoded AES-GCM output size.
        const val MAX_ENCODED = 349548
        const val DOMAIN = "MetoChat MLS recovered history v1"
        const val KEY_INFO = "MetoChat MLS recovered history v1 record key"
    }
}
