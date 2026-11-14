@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.io.encoding.Base64

/**
 * The durable half of the vault: the `metadata` table as a store of **already sealed** bytes (P01-019).
 *
 * This class does not encrypt. It holds what [WrappingKeyVault] produced, base64-encoded because a TEXT column has to carry arbitrary bytes, and it is deliberately
 * the only writer of the `vault:` namespace. What it must never do is guess: a value that does not decode is reported as **absent**, not as a repaired or
 * re-created secret — the vault already decided that a record it cannot authenticate is `Corrupt` (P01-007), and a store that invented something here would be
 * exactly the plaintext fallback ADR 0066 §4 forbids.
 *
 * **Why the `metadata` table and not a file.** The table dies with the database, and the database dies on sign-out ([LocalDataOwner] erases it), so the ciphertext of
 * the previous account cannot outlive the account. The bytes are useless without the Keystore key anyway (P01-003), and both `database` and `file` are excluded from
 * platform backup.
 */
internal class MetadataSecretCiphertextStore(
    private val metadata: MetadataDao,
) : SecretCiphertextStore {

    override suspend fun read(name: String): ByteArray? {
        val stored = metadata.get(NAME_PREFIX + name) ?: return null
        return decodeBytes(stored)
    }

    override suspend fun write(name: String, bytes: ByteArray) {
        metadata.put(MetadataEntity(name = NAME_PREFIX + name, value = encodeBytes(bytes)))
    }

    override suspend fun delete(name: String) {
        metadata.delete(NAME_PREFIX + name)
    }

    internal companion object {

        /**
         * Namespace of sealed records. Distinct from [MetadataCryptoKeyStore.PREFIX] on purpose: a legacy plaintext secret and a sealed record for the same name
         * must be able to exist side by side during a migration (P01-011), and neither may be mistaken for the other.
         */
        const val NAME_PREFIX: String = "vault:"

        private val base64: Base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

        fun encodeBytes(bytes: ByteArray): String = base64.encode(bytes)

        /** `null` for anything that is not unpadded URL-safe Base64 — a truncated or foreign row reads as absent rather than as bytes. */
        fun decodeBytes(text: String): ByteArray? = runCatching { base64.decode(text) }.getOrNull()
    }
}

/**
 * Where a class migration's state lives between attempts (P01-011, P01-024).
 *
 * Three answers, and the middle one is the reason this is not a boolean: `null` means **never attempted**, `Pending` means the sealed record exists and the legacy
 * one may or may not, and `Complete` means the sealed record was read back and matched. A row that says anything other than those two words is treated as absent, so a
 * hand-edited or half-written row cannot claim a migration finished.
 */
internal class MetadataMigrationJournal(
    private val metadata: MetadataDao,
) : MigrationJournal {

    override suspend fun marker(name: String): MigrationMarker? = when (metadata.get(NAME_PREFIX + name)) {
        PENDING -> MigrationMarker.Pending
        COMPLETE -> MigrationMarker.Complete
        else -> null
    }

    override suspend fun mark(name: String, marker: MigrationMarker) {
        metadata.put(
            MetadataEntity(
                name = NAME_PREFIX + name,
                value = when (marker) {
                    MigrationMarker.Pending -> PENDING
                    MigrationMarker.Complete -> COMPLETE
                },
            ),
        )
    }

    internal companion object {
        const val NAME_PREFIX: String = "vault.migration:"
        const val PENDING: String = "pending"
        const val COMPLETE: String = "complete"
    }
}
