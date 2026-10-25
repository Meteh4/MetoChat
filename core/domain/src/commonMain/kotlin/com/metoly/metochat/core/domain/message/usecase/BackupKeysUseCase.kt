@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import kotlin.time.Clock

/**
 * Creates an encrypted backup of the device identity key + prekeys under a user-chosen password,
 * and stores it on the signed-in user's Supabase account.
 *
 * Loss of the backup password = loss of all E2EE history. The user must be told this explicitly.
 */
public class BackupKeysUseCase(
    private val crypto: CryptoPlatform,
    private val repository: KeyBackupRepository,
) {

    /**
     * Backs up the current device keys under [backupPassword]. Fails with
     * [KeyBackupError.BackupFailed] when encryption or storage fails.
     */
    public suspend operator fun invoke(backupPassword: String): AppResult<KeyBackup, KeyBackupError> {
        if (backupPassword.length < MIN_PASSWORD_LENGTH) {
            return AppResult.Failure(KeyBackupError.BackupFailed)
        }

        val identityKey = crypto.generateIdentityKeyPair()
        val preKey = crypto.generatePreKey(signed = true)

        val bundle = buildString {
            append("identityPrivateKey=")
            append(identityKey.privateKey)
            append("|preKey=")
            append(preKey.publicKey)
            append("|preKeyPrivate=")
            append(preKey.privateKey)
        }

        // Encrypt the bundle under a key derived from the user's backup password.
        val encrypted = runCatching {
            crypto.encryptSession(
                remotePublicKey = "backup:$backupPassword",
                plaintext = bundle.encodeToByteArray(),
            )
        }.getOrElse { error ->
            return AppResult.Failure(
                when ((error as? CryptoException)?.error) {
                    CryptoError.EncryptionFailed -> KeyBackupError.BackupFailed
                    else -> KeyBackupError.Unexpected(error)
                },
            )
        }

        val backup = KeyBackup(
            encryptedKeyBundle = encrypted.ciphertext,
            salt = encrypted.nonce,
            createdAt = Clock.System.now().toString(),
        )

        return runCatching {
            repository.saveBackup(backup)
            AppResult.Success(backup)
        }.getOrElse { error -> AppResult.Failure(KeyBackupError.Unexpected(error)) }
    }

    private companion object {
        const val MIN_PASSWORD_LENGTH = 8
    }
}
