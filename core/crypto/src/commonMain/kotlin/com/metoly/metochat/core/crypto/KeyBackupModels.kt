@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlinx.serialization.Serializable

/**
 * Encrypted export of the user's account identity key + prekeys, protected by a
 * user-chosen backup password. Stored in Supabase (`key_backups` table) so the
 * user can restore message history on a new device.
 *
 * Loss of this backup = loss of all E2EE history (ADR 0048 §2.9).
 */
@Serializable
public data class KeyBackup(
    /** Base64-encoded encrypted identity key + prekeys (AES-GCM under backup password). */
    val encryptedKeyBundle: String,
    /** Salt used to derive the backup encryption key from the user password. */
    val salt: String,
    /** Backup creation time. */
    val createdAt: String,
    /** Version of the backup format. */
    val version: Int = 1,
)

/**
 * Human-readable recovery phrase (BIP39-style word list) shown once at setup.
 * The user must write it down; MetoChat never stores it server-side.
 */
@Serializable
public data class RecoveryPhrase(
    /** 12-24 space-separated words. */
    val words: String,
    /** Phrase creation time. */
    val createdAt: String,
)

/**
 * Errors raised by key backup / restore use cases.
 */
public sealed interface KeyBackupError {
    public data object BackupFailed : KeyBackupError
    public data object RestoreFailed : KeyBackupError
    public data object WrongPassword : KeyBackupError
    public data object NoBackupFound : KeyBackupError
    public data class Unexpected(val throwable: Throwable) : KeyBackupError
}
