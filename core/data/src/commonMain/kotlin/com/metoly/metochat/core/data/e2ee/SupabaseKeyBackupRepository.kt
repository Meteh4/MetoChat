@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.domain.message.repository.BackupState
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import com.metoly.metochat.core.network.e2ee.KeyBackupDto
import com.metoly.metochat.core.network.e2ee.KeyBackupRemoteDataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

/**
 * The user's key backup, stored on their account (ADR 0048 §2.9).
 *
 * The row holds ciphertext the device produced with a password-derived key; this class never sees
 * the password and never tries to read the bundle. It is the transport, not the vault.
 */
internal class SupabaseKeyBackupRepository(
    private val remote: KeyBackupRemoteDataSource,
) : KeyBackupRepository {

    private val log = Logger.withTag("KeyBackupRepository")
    private val state = MutableStateFlow<BackupState>(BackupState.Unknown)

    /** The state last seen in this session (updated by [saveBackup] and [loadLatestBackup]). */
    val backupState: StateFlow<BackupState> = state.asStateFlow()

    override suspend fun saveBackup(backup: KeyBackup) {
        remote.saveBackup(
            KeyBackupDto(
                encryptedKeyBundle = backup.encryptedKeyBundle,
                salt = backup.salt,
                version = backup.version,
                createdAt = backup.createdAt,
            ),
        )
        state.value = BackupState.HasBackup
    }

    override suspend fun loadLatestBackup(): KeyBackup? {
        val dto = remote.loadBackup()
        state.value = if (dto != null) BackupState.HasBackup else BackupState.NoBackup
        return dto?.let(::toDomain)
    }

    /**
     * Emits the current state and then the server's answer. Collecting it again asks the server
     * again — a backup can be created or removed from another device, so a cached answer would be
     * wrong; a failed check is [BackupState.Unknown], never "no backup" (which would tell the user
     * their keys are safe to lose).
     */
    override fun observeBackupState(): Flow<BackupState> = flow {
        emit(state.value)
        val fresh = runCatching { remote.loadBackup() }.fold(
            onSuccess = { dto -> if (dto != null) BackupState.HasBackup else BackupState.NoBackup },
            onFailure = { error ->
                log.w {
                    "Reading the key backup state failed code=${error.mlsFailureCode().value}"
                }
                BackupState.Unknown
            },
        )
        state.value = fresh
        emit(fresh)
    }

    override suspend fun deleteAllBackups() {
        remote.deleteBackup()
        state.value = BackupState.NoBackup
    }

    private fun toDomain(dto: KeyBackupDto): KeyBackup = KeyBackup(
        encryptedKeyBundle = dto.encryptedKeyBundle,
        salt = dto.salt,
        // The server stamps `created_at`; the client only displays it.
        createdAt = dto.createdAt.orEmpty(),
        version = dto.version,
    )
}
