@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.KeyBackupError
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Restores this device's E2EE identity from the account's encrypted backup (ADR 0048 §2.9).
 *
 * Called after signing in on a new device (or after a reinstall): the restored key is what the
 * messages already on the server were sealed for, so the history becomes readable again. The
 * restored key is published to the key directory immediately — the account must advertise it
 * before a peer can write to this device.
 *
 * Fails with [KeyBackupError.NoBackupFound] when the account has no backup and
 * [KeyBackupError.WrongPassword] when the password does not open it.
 */
public class RestoreKeysUseCase(
    private val crypto: CryptoPlatform,
    private val repository: KeyBackupRepository,
    private val deviceKeys: E2eeDeviceKeys,
) {

    /** Restores keys from the latest backup under [backupPassword]. */
    public suspend operator fun invoke(backupPassword: String): EmptyResult<KeyBackupError> {
        val backup = runCatching { repository.loadLatestBackup() }.getOrElse { error ->
            return AppResult.Failure(KeyBackupError.Unexpected(error))
        } ?: return AppResult.Failure(KeyBackupError.NoBackupFound)

        // Opening the backup runs PBKDF2 with 600 000 rounds: never on the caller's dispatcher.
        val restored = try {
            withContext(Dispatchers.Default) {
                crypto.importKeyBundle(crypto.openBackup(backupPassword, backup))
            }
        } catch (error: CryptoException) {
            return AppResult.Failure(
                when (error.error) {
                    // A wrong password and a damaged bundle are indistinguishable by design.
                    CryptoError.DecryptionFailed -> KeyBackupError.WrongPassword
                    CryptoError.KeyNotFound -> KeyBackupError.RestoreFailed
                    else -> KeyBackupError.RestoreFailed
                },
            )
        }

        if (restored.publicKey.isBlank()) return AppResult.Failure(KeyBackupError.RestoreFailed)

        // The account has to advertise the restored key before a peer can seal anything for it.
        return runCatching {
            deviceKeys.publishDeviceKey()
            AppResult.Success(Unit)
        }.getOrElse { error -> AppResult.Failure(KeyBackupError.Unexpected(error)) }
    }
}
