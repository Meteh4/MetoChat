@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.randomKeyMaterial

/** Name of the owner record master key inside the vault (L2 in ADR 0066 §2). One per account and installation — P01-005 binds it. */
internal const val RECORD_MASTER_KEY_NAME: String = "record-master-key"

/** Length of the record master key: 32 bytes, the AES-256 key size this module already uses for record keys. */
private const val MASTER_KEY_BYTES: Int = 32

/**
 * Domain separation of a per-record key: the label and the record key name, so two records under one owner never share an L3 key even if
 * they share a label prefix.
 */
internal fun ProtectedRecordContext.keyDerivationInfo(): String =
    "mc-record-key-v1:$label:$recordKey"

/** What sealing a record did. */
internal sealed interface ProtectedRecordSeal {

    /** The bytes to store. The context is **not** among them: the reader supplies it, and authentication is the check. */
    class Stored(val bytes: ByteArray) : ProtectedRecordSeal

    /** The vault holds no master key: first run on this installation, or a destroyed vault. Never a reason to generate one silently. */
    data object NoMasterKey : ProtectedRecordSeal

    /** The vault refused: locked, unavailable, corrupt, or another owner's. Nothing was stored, anywhere. */
    data class Refused(val state: VaultState) : ProtectedRecordSeal
}

/** What opening a record did. */
internal sealed interface ProtectedRecordUnseal {

    class Plaintext(val bytes: ByteArray) : ProtectedRecordUnseal

    /** The tag did not verify: tampering, a truncated write, another key, or another context. No partial plaintext (ADR 0066 §3). */
    data object NotAuthenticated : ProtectedRecordUnseal

    /** Too short to be a record at all — refused before any key is derived. */
    data object Unreadable : ProtectedRecordUnseal

    /** No master key to derive from: the same two situations as [ProtectedRecordSeal.NoMasterKey]. */
    data object NoMasterKey : ProtectedRecordUnseal

    data class Refused(val state: VaultState) : ProtectedRecordUnseal
}

/**
 * Authenticated records at rest, sealed and opened **through the vault boundary** (P01-007, ADR 0066 §2–§4).
 *
 * The master key never passes into a stored row: [write] reads it from [vault], derives a per-record key with
 * [ProtectedRecordContext.keyDerivationInfo], seals, and keeps only the sealed bytes. [open] does the same in reverse, so a caller that never
 * has the master key still cannot read a record it does not name.
 *
 * Failure is closed everywhere it can be. A locked vault does not fall back to plaintext; an absent master key is reported rather than
 * created, because generating one would silently orphan every record already sealed under the old one; and a tag that does not verify is
 * one answer, with no plaintext beside it.
 */
internal class ProtectedRecordStore(
    private val vault: ProtectedSecretVault,
    private val crypto: CryptoPlatform,
) {

    /** Seals [plaintext] as the record [context] names. */
    suspend fun write(context: ProtectedRecordContext, plaintext: ByteArray): ProtectedRecordSeal {
        val master = when (val masterKey = vault.read(RECORD_MASTER_KEY_NAME)) {
            is ProtectedSecretRead.Available -> masterKey.material.bytes()
            ProtectedSecretRead.Absent -> return ProtectedRecordSeal.NoMasterKey
            is ProtectedSecretRead.Failed -> return ProtectedRecordSeal.Refused(masterKey.state)
        }
        val key = crypto.deriveRecordKey(master, context.keyDerivationInfo())
        return ProtectedRecordSeal.Stored(sealProtectedRecord(crypto, key, context, plaintext).toBytes())
    }

    /**
     * Creates the record master key if this device has none, and reports why not otherwise (P01-015).
     *
     * `null` means "there is one now". The key is written through the vault, so it is sealed exactly like the identity and needs no separate storage story; a vault
     * that is locked or unavailable returns its state and **creates nothing**, because generating a master key while another one may exist is how every record sealed
     * under the old one becomes permanently unreadable.
     */
    suspend fun ensureMasterKey(): VaultState? = when (val existing = vault.read(RECORD_MASTER_KEY_NAME)) {
        is ProtectedSecretRead.Available -> null
        is ProtectedSecretRead.Failed -> existing.state
        ProtectedSecretRead.Absent -> when (val wrote = vault.write(RECORD_MASTER_KEY_NAME, SecretMaterial(randomKeyMaterial(MASTER_KEY_BYTES)))) {
            ProtectedSecretWrite.Stored -> null
            is ProtectedSecretWrite.Refused -> wrote.state
        }
    }

    /** Opens the record [context] names, from [stored] bytes. */
    suspend fun open(context: ProtectedRecordContext, stored: ByteArray): ProtectedRecordUnseal {
        val record = ProtectedRecord.fromBytes(stored) ?: return ProtectedRecordUnseal.Unreadable
        val master = when (val masterKey = vault.read(RECORD_MASTER_KEY_NAME)) {
            is ProtectedSecretRead.Available -> masterKey.material.bytes()
            ProtectedSecretRead.Absent -> return ProtectedRecordUnseal.NoMasterKey
            is ProtectedSecretRead.Failed -> return ProtectedRecordUnseal.Refused(masterKey.state)
        }
        val key = crypto.deriveRecordKey(master, context.keyDerivationInfo())
        return when (val opened = openProtectedRecord(crypto, key, context, record)) {
            is ProtectedRecordOpen.Plaintext -> ProtectedRecordUnseal.Plaintext(opened.bytes)
            ProtectedRecordOpen.NotAuthenticated -> ProtectedRecordUnseal.NotAuthenticated
            is ProtectedRecordOpen.UnsupportedVersion -> ProtectedRecordUnseal.Unreadable
        }
    }
}
