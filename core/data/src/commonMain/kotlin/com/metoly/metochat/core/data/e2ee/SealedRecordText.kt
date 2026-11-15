@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * A record whose payload is a string, sealed under the account and a per-record key (P01-015, P01-016).
 *
 * The mechanism is deliberately shared: drafts and outbox payloads differ in *what* they hold and in nothing about *how* it is protected. Owner, label, record key
 * and schema generation go into the associated data, so a row moved to another record — another conversation, another client message id — or a database copied to
 * another account does not open. The `sealed1:` marker lets a row written before this mechanism existed be read as it is; it is rewritten sealed the next time it is
 * saved, and the marker is part of the stored string rather than a column, so there is no second place to drift.
 */
internal class SealedRecordText(
    private val records: ProtectedRecordStore,
    private val label: String,
    private val schemaGeneration: Int = 1,
) {

    /** Seals [plaintext], or answers `null` when it cannot (with the reason in [lastState]). */
    suspend fun seal(ownerId: String, recordKey: String, plaintext: String): String? {
        records.ensureMasterKey()?.let { state ->
            lastState = state
            return null
        }
        val sealed = when (val result = records.write(context(ownerId, recordKey), plaintext.encodeToByteArray())) {
            is ProtectedRecordSeal.Stored -> result.bytes
            is ProtectedRecordSeal.Refused -> {
                lastState = result.state
                return null
            }
            ProtectedRecordSeal.NoMasterKey -> {
                lastState = VaultState.Unavailable
                return null
            }
        }
        lastState = null
        return PREFIX + MetadataSecretCiphertextStore.encodeBytes(sealed)
    }

    /** Opens what [stored] holds. */
    suspend fun open(ownerId: String, recordKey: String, stored: String): SealedTextOpen {
        if (!isSealed(stored)) return SealedTextOpen.Legacy(stored)
        val bytes = MetadataSecretCiphertextStore.decodeBytes(stored.removePrefix(PREFIX))
            ?: return SealedTextOpen.Refused(null)
        return when (val result = records.open(context(ownerId, recordKey), bytes)) {
            is ProtectedRecordUnseal.Plaintext -> SealedTextOpen.Opened(result.bytes.decodeToString())
            is ProtectedRecordUnseal.Refused -> SealedTextOpen.Refused(result.state)
            ProtectedRecordUnseal.NoMasterKey -> SealedTextOpen.Refused(VaultState.Unavailable)
            ProtectedRecordUnseal.NotAuthenticated, ProtectedRecordUnseal.Unreadable -> SealedTextOpen.Refused(VaultState.Corrupt)
        }
    }

    /** Whether [stored] carries the marker this class writes. */
    fun isSealed(stored: String): Boolean = stored.startsWith(PREFIX)

    /** Why the last [seal] answered `null`, for the log line the caller writes. */
    var lastState: VaultState? = null
        private set

    private fun context(ownerId: String, recordKey: String) = ProtectedRecordContext(
        ownerId = ownerId,
        label = label,
        recordKey = recordKey,
        schemaGeneration = schemaGeneration,
    )

    private companion object {
        /** Marks a sealed row. A row without it was written before this mechanism existed and is read as it is. */
        const val PREFIX = "sealed1:"

    }
}

/** What opening a sealed text record did. */
internal sealed interface SealedTextOpen {

    /** Sealed, authenticated, and decoded to this plaintext. */
    class Opened(val plaintext: String) : SealedTextOpen

    /** Written before the record was sealed: the caller reads its own legacy columns, as before. */
    class Legacy(val plaintext: String) : SealedTextOpen

    /** Something is there and cannot be opened — a locked vault, a tampered row, another owner's record. */
    data class Refused(val state: VaultState?) : SealedTextOpen
}
