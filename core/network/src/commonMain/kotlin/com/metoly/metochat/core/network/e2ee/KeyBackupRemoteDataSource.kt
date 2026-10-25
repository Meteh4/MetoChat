@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One stored key backup row (`key_backups`, ADR 0048 §2.9). Opaque ciphertext on the server. */
@Serializable
public data class KeyBackupDto(
    @SerialName("encrypted_key_bundle") val encryptedKeyBundle: String,
    @SerialName("salt") val salt: String,
    @SerialName("version") val version: Int = 1,
    @SerialName("created_at") val createdAt: String? = null,
)

/**
 * The user's own E2EE key backup: one row per account, replaced on every save.
 *
 * The server only ever stores ciphertext that a password-derived key (PBKDF2 on the device)
 * opened on the device — no server component can read a backup.
 */
public interface KeyBackupRemoteDataSource {

    /** Stores [backup] for the signed-in user, replacing the previous one. */
    public suspend fun saveBackup(backup: KeyBackupDto)

    /** The signed-in user's backup, or `null` when they never created one. */
    public suspend fun loadBackup(): KeyBackupDto?

    /** Removes the signed-in user's backup (account deletion, or "forget my keys"). */
    public suspend fun deleteBackup()
}
