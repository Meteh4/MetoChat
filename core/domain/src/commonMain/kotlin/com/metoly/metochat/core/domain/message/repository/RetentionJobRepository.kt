@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.common.AppResult
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/** Result of a server-side retention job run. */
public data class RetentionJobResult(
    public val tombstonesDeleted: Int,
    public val hiddenDeleted: Int,
    public val storageOrphansDeleted: Int,
    public val status: String,
)

/** One audit row from `public.retention_run_log`. */
public data class RetentionRunLog(
    public val id: String,
    public val startedAt: Instant,
    public val finishedAt: Instant?,
    public val tombstonesDeleted: Int,
    public val hiddenDeleted: Int,
    public val storageOrphansDeleted: Int,
    public val status: String,
    public val errorMessage: String?,
)

/**
 * Repository for the message / tombstone retention job.
 *
 * The retention job runs on the server (Supabase `pg_cron` or on-demand RPC) and hard-deletes
 * tombstone rows older than the configured TTL, hard-deletes `message_hidden` markers older than
 * their TTL, and sweeps Storage orphan objects in the `chat-media` bucket.
 */
public interface RetentionJobRepository {

    /** Runs the retention job on the server and returns the result. */
    public suspend fun runRetentionJob(): AppResult<RetentionJobResult, String>

    /** Observes the latest retention run log entries (newest first). */
    public fun observeRetentionRuns(): Flow<List<RetentionRunLog>>
}
