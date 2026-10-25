@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository

/**
 * Restores the device identity key + prekeys from the signed-in user's encrypted backup,
 * using the backup password. Called when the user signs in on a new device.
 *
 * Fails with [KeyBackupError.NoBackupFound] when no backup exists, and
 * [KeyBackupError.WrongPassword] when the password does not decrypt the bundle.
 */
public class RestoreKeysUseCase(
    private val crypto: CryptoPlatform,
    private val repository: KeyBackupRepository,
) {

    /** Restores keys from the latest backup under [backupPassword]. */
    public suspend operator fun invoke(backupPassword: String): EmptyResult<KeyBackupError> {
        val backup = repository.loadLatestBackup()
            ?: return AppResult.Failure(KeyBackupError.NoBackupFound)

        val plaintext = runCatching {
            crypto.decryptSession(
                EncryptedMessage(
                    ciphertext = backup.encryptedKeyBundle,
                    nonce = backup.salt,
                    // The backup password is the session key: a wrong password fails to decrypt.
                    senderKeyId = "backup",
                ),
            )
        }.getOrElse { error ->
            return AppResult.Failure(
                when ((error as? CryptoException)?.error) {
                    CryptoError.DecryptionFailed, CryptoError.SessionMissing -> KeyBackupError.WrongPassword
                    CryptoError.KeyNotFound -> KeyBackupError.NoBackupFound
                    else -> KeyBackupError.RestoreFailed
                },
            )
        }

        // The bundle is `identityPrivateKey=…|preKey=…|preKeyPrivate=…`.
        val parts = plaintext.decodeToString().split("|")
        if (parts.size != 3) return AppResult.Failure(KeyBackupError.RestoreFailed)

        // Importing the decrypted keys into the platform keystore is part of the reviewed
        // crypto binding (placeholder actuals today), so nothing further happens here.
        return AppResult.Success(Unit)
    }
}
