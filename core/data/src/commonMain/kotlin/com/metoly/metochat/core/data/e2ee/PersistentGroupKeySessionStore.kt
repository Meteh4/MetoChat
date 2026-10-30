@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.domain.group.GroupKeySessionStore
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial
import kotlin.io.encoding.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Group sender keys in the device-local key store, alongside the identity key (ADR 0048 §2.7).
 *
 * The store offers no enumeration, so one (group, sender, identity) entry keeps only its newest
 * [MAX_EPOCHS] epochs: a group that re-keys forever cannot grow the table without bound. Dropping
 * the oldest epochs means an epoch this device never held is unreadable rather than guessed.
 *
 * The value is a small, strictly validated text record rather than a serialized object graph, so a
 * corrupted or truncated row reads as missing instead of as a partly trusted key. Only unpadded
 * URL-safe Base64 fields appear (never `|`), and every size, epoch and duplicate is checked on both
 * sides.
 */
internal class PersistentGroupKeySessionStore(
    private val keyStore: CryptoKeyStore,
) : GroupKeySessionStore {

    private val mutex = Mutex()

    override suspend fun read(
        groupId: String,
        epoch: Long,
        senderId: String,
        identityKeyId: String,
    ): GroupSenderKeyMaterial? {
        val name = entryName(groupId, epoch, senderId, identityKeyId) ?: return null
        val stored = decode(keyStore.read(name))?.get(epoch) ?: return null
        return stored.toMaterial()
    }

    override suspend fun write(
        groupId: String,
        epoch: Long,
        senderId: String,
        identityKeyId: String,
        material: GroupSenderKeyMaterial,
    ) {
        val name = entryName(groupId, epoch, senderId, identityKeyId) ?: return
        // Locals keep the public API properties out of a smart cast, which another module forbids.
        val signingPublicKey = material.signingPublicKey
        val signingPrivateKey = material.signingPrivateKey
        if (material.encryptionKey.size != KEY_SIZE || !signingPublicKey.validEncoded()) return
        if (signingPrivateKey != null && !signingPrivateKey.validEncoded()) return
        val added = Stored(
            encryptionKey = encodeBytes(material.encryptionKey),
            signingPublicKey = signingPublicKey,
            signingPrivateKey = signingPrivateKey,
        )
        mutex.withLock {
            val kept = ((decode(keyStore.read(name)) ?: emptyMap()) + (epoch to added))
                .entries
                .sortedByDescending { it.key }
                .take(MAX_EPOCHS)
                .associate { it.key to it.value }
            keyStore.write(name, encode(kept))
        }
    }

    private class Stored(
        val encryptionKey: String,
        val signingPublicKey: String,
        val signingPrivateKey: String?,
    ) {
        /**
         * Returns null for anything that is not a usable sender key. A private signing key is kept
         * only when it is valid; whether the caller may use it is decided by envelope verification.
         */
        fun toMaterial(): GroupSenderKeyMaterial? {
            val key = decodeBytes(encryptionKey) ?: return null
            if (key.size != KEY_SIZE || !signingPublicKey.validEncoded()) return null
            val privateKey = signingPrivateKey
            if (privateKey != null && !privateKey.validEncoded()) return null
            return GroupSenderKeyMaterial(key, signingPublicKey, privateKey)
        }
    }

    private companion object {
        const val FORMAT_VERSION = "v1"
        const val KEY_SIZE = 32

        /** Enough epochs to re-read recent history after several membership changes. */
        const val MAX_EPOCHS = 16
        const val MAX_ID_LENGTH = 128
        const val MAX_FIELD_LENGTH = 2048

        /** The same encoding the crypto layer uses at the storage/RPC boundary. */
        val base64: Base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

        fun encodeBytes(bytes: ByteArray): String = base64.encode(bytes)

        fun decodeBytes(text: String): ByteArray? = runCatching { base64.decode(text) }.getOrNull()

        /** URL-safe, unpadded Base64 as produced by [encodeBytes] (never standard Base64). */
        fun String.validEncoded(): Boolean = isNotBlank() && length <= MAX_FIELD_LENGTH &&
            all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

        fun String.validId(): Boolean = isNotBlank() && length <= MAX_ID_LENGTH &&
            all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

        fun entryName(groupId: String, epoch: Long, senderId: String, identityKeyId: String): String? {
            if (epoch <= 0 || !groupId.validId() || !senderId.validId() || !identityKeyId.validId()) return null
            return "group-sender-key:$FORMAT_VERSION:$groupId:$senderId:$identityKeyId"
        }

        /** Parses the whole record; any malformed field discards it instead of trusting the rest. */
        fun decode(raw: String?): Map<Long, Stored>? {
            if (raw == null || raw.length > MAX_FIELD_LENGTH * MAX_EPOCHS * 4) return null
            val parts = raw.split('|')
            if (parts.firstOrNull() != FORMAT_VERSION || (parts.size - 1) % FIELDS_PER_EPOCH != 0) return null
            val entries = LinkedHashMap<Long, Stored>()
            var index = 1
            while (index < parts.size) {
                val epoch = parts[index].toLongOrNull()?.takeIf { it > 0 } ?: return null
                val stored = Stored(parts[index + 1], parts[index + 2], parts[index + 3].ifEmpty { null })
                if (stored.toMaterial() == null || entries.containsKey(epoch)) return null
                entries[epoch] = stored
                index += FIELDS_PER_EPOCH
            }
            return entries
        }

        fun encode(entries: Map<Long, Stored>): String = buildString {
            append(FORMAT_VERSION)
            entries.forEach { (epoch, stored) ->
                append('|').append(epoch)
                append('|').append(stored.encryptionKey)
                append('|').append(stored.signingPublicKey)
                append('|').append(stored.signingPrivateKey.orEmpty())
            }
        }

        const val FIELDS_PER_EPOCH = 4
    }
}
