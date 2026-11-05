@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.crypto.KeyBackup
import com.metoly.metochat.core.crypto.KeyBackupError
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** Persists and loads encrypted key backups to/from the signed-in user's Supabase account. */
public interface KeyBackupRepository {

    /** Stores [backup] for the signed-in user, replacing any earlier backup. */
    public suspend fun saveBackup(backup: KeyBackup)

    /** The signed-in user's latest backup, or `null` when none exists. */
    public suspend fun loadLatestBackup(): KeyBackup?

    /** Emits whenever the backup state changes (created / restored / removed). */
    public fun observeBackupState(): Flow<BackupState>

    /** Deletes all backups for the signed-in user (e.g. on account deletion). */
    public suspend fun deleteAllBackups()
}

/** Whether the signed-in user has a recoverable E2EE key backup. */
public sealed interface BackupState {
    public data object HasBackup : BackupState
    public data object NoBackup : BackupState
    public data object Unknown : BackupState
}
