@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Seals this device's E2EE key bundle under a user-chosen password and stores it on the signed-in
 * account (ADR 0048 §2.9).
 *
 * What is backed up is the **current** identity — the key that the messages already stored on the
 * server were sealed for. A wrong or forgotten password cannot be recovered: the bundle is
 * encrypted on the device with PBKDF2-SHA256(600 000) + AES-256-GCM and the server only ever sees
 * ciphertext. The user must be told this explicitly before they pick a password.
 */
public class BackupKeysUseCase(
    private val crypto: CryptoPlatform,
    private val repository: KeyBackupRepository,
) {

    /**
     * Backs up the current device keys under [backupPassword]. Fails with
     * [KeyBackupError.BackupFailed] when the password is too short or sealing fails.
     */
    public suspend operator fun invoke(backupPassword: String): AppResult<KeyBackup, KeyBackupError> {
        if (backupPassword.length < MIN_PASSWORD_LENGTH) {
            return AppResult.Failure(KeyBackupError.BackupFailed)
        }

        // PBKDF2 with 600 000 rounds is deliberately slow: it must not run on the caller's (main)
        // dispatcher.
        val backup = try {
            withContext(Dispatchers.Default) {
                crypto.sealBackup(backupPassword, crypto.exportKeyBundle())
            }
        } catch (error: CryptoException) {
            return AppResult.Failure(
                when (error.error) {
                    CryptoError.EncryptionFailed, CryptoError.KeyNotFound -> KeyBackupError.BackupFailed
                    else -> KeyBackupError.Unexpected(error)
                },
            )
        }

        return runCatching {
            repository.saveBackup(backup)
            AppResult.Success(backup)
        }.getOrElse { error -> AppResult.Failure(KeyBackupError.Unexpected(error)) }
    }

    private companion object {
        /**
         * Twelve characters, and deliberately in step with the sheet: the backup is stored on the
         * account, so anyone holding a copy of it can attack the password offline, where the
         * PBKDF2 cost stops being a rate limit and becomes the only defence.
         */
        const val MIN_PASSWORD_LENGTH = 12
    }
}
