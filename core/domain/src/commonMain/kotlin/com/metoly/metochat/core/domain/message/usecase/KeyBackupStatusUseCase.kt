@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.BackupState
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import kotlinx.coroutines.flow.Flow

/**
 * Whether the signed-in account holds a recoverable E2EE key backup (ADR 0048 §2.9).
 *
 * The screen needs it for the one thing a backup is worth telling: a user with none is one reinstall
 * away from losing every message, and nothing in the product said so. [BackupState.Unknown] — the
 * server could not be asked — is deliberately distinct from [BackupState.NoBackup]: telling
 * somebody their keys are safe to lose is worse than saying nothing.
 */
public class KeyBackupStatusUseCase(private val repository: KeyBackupRepository) {

    /** The state now, then the server's answer; collecting again asks again. */
    public operator fun invoke(): Flow<BackupState> = repository.observeBackupState()
}

/**
 * Removes the account's stored key backup — the whole of it, since there is one row per account.
 *
 * The keys on this device are untouched: what goes away is the ability to recover them after a
 * reinstall or on another device, which is exactly what the confirmation says before it runs.
 */
public class DeleteKeyBackupUseCase(private val repository: KeyBackupRepository) {

    public suspend operator fun invoke(): Boolean = runCatching {
        repository.deleteAllBackups()
        true
    }.getOrDefault(false)
}
