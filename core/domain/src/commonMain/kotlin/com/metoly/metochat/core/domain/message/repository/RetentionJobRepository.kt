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
    /**
     * LEGACY, permanently 0. A **SQL row count** from the removed direct `storage.objects` sweep, not
     * a physical-deletion count: a catalog row can disappear while the bytes survive, which is the
     * INC-002 failure. Never present this as deletion success (P06-033).
     */
    public val storageOrphansDeleted: Int,
    /** Whether the server-side marking knob was open for this run. False means it marked nothing. */
    public val attachmentsMarkingEnabled: Boolean = false,
    /** Registry rows marked `deletion_eligible`. A mark is not an erasure; the bytes are untouched. */
    public val attachmentsMarkedEligible: Int = 0,
    /** Candidate rows examined by the marking step; examined is not marked. */
    public val attachmentsMarkingExamined: Int = 0,
    /** Candidates examined and deliberately not marked (referenced, changed, or vanished). */
    public val attachmentsMarkingSkipped: Int = 0,
    /** Objects handed to a deletion worker. Always 0 until P06-024/P06-029 ship a worker. */
    public val attachmentsQueuedForWorker: Int = 0,
    /**
     * Objects whose erasure was **confirmed by the Supabase Storage API**. Always 0 until P06-024.
     * This is the only field that may ever be reported as physical deletion.
     */
    public val attachmentsPhysicallyDeleted: Int = 0,
    /** Per-object deletion attempts that failed or were ambiguous. Always 0 until P06-027. */
    public val attachmentsDeletionFailed: Int = 0,
    public val status: String,
    public val errorMessage: String?,
)

/**
 * Repository for the message / tombstone retention job.
 *
 * The retention job runs on the server (Supabase `pg_cron` daily at 03:00 UTC, or the owner-only
 * on-demand RPC). It hard-deletes `message_tombstones` rows — and the messages they name — once past
 * the configured TTL, and since P06-023 it marks unreferenced registry objects `deletion_eligible`
 * when the (shipped-closed) marking knob is open.
 *
 * It does **not** sweep Storage objects. The legacy direct `delete from storage.objects` orphan sweep
 * was removed as unsafe containment by `20270118120300`, so no retention run deletes or erases any
 * attachment: per-user hidden markers are preserved for the lifetime of their message, marking is a
 * registry state change only, and physical erasure needs the Storage API worker of P06-024/P06-029.
 * An earlier revision of this KDoc claimed the job "sweeps Storage orphan objects in the `chat-media`
 * bucket"; that has not been true since the containment migration and is corrected here (P06-033).
 */
public interface RetentionJobRepository {

    /** Runs the retention job on the server and returns the result. */
    public suspend fun runRetentionJob(): AppResult<RetentionJobResult, String>

    /** Observes the latest retention run log entries (newest first). */
    public fun observeRetentionRuns(): Flow<List<RetentionRunLog>>
}
