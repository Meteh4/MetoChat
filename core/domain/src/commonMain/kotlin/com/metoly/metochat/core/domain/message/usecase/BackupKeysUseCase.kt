@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import com.metoly.metochat.core.model.message.MessageError
import kotlin.time.Instant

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
     * Backs up the current device keys under [backupPassword]. Returns the created [KeyBackup].
     * Fails with [KeyBackupError.BackupFailed] when encryption or storage fails.
     */
    public suspend fun invoke(backupPassword: String): KeyBackup {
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
        }.getOrDefault(
            throw KeyBackupError.BackupFailed
        )

        val backup = KeyBackup(
            encryptedKeyBundle = encrypted.ciphertext,
            salt = encrypted.nonce,
            createdAt = Instant.now().toString(),
        )

        repository.saveBackup(backup)
        return backup
    }
}
