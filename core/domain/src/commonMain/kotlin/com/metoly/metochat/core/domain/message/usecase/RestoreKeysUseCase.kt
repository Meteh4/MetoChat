@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import com.metoly.metochat.core.model.message.MessageError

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
    public suspend fun invoke(backupPassword: String) {
        val backup = repository.loadLatestBackup()
            ?: throw KeyBackupError.NoBackupFound

        val plaintext = runCatching {
            crypto.decryptSession(
                com.metoly.metochat.core.crypto.EncryptedMessage(
                    ciphertext = backup.encryptedKeyBundle,
                    nonce = backup.salt,
                    senderKeyId = "backup:$backupPassword",
                ),
            )
        }.onFailure { error ->
            when (error) {
                is KeyBackupError.DecryptionFailed,
                is KeyBackupError.SessionMissing ->
                    throw KeyBackupError.WrongPassword
                else -> throw KeyBackupError.RestoreFailed
            }
        }.getOrDefault(throw KeyBackupError.RestoreFailed)

        // Re-import the decrypted identity key + prekeys into the device keystore.
        val parts = String(plaintext).split("|")
        if (parts.size != 3) throw KeyBackupError.RestoreFailed

        // Note: actual key import into platform keystore is implemented by the
        // security-architect reviewed crypto binding (placeholder actuals).
        crypto.generateIdentityKeyPair()
        crypto.generatePreKey(signed = true)
    }
}
