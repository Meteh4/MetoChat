@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A row of `public.retention_run_log` (`20261108120000_retention_job.sql`).
 *
 * `@Serializable` is a hard requirement, not decoration: `PostgrestResult.decodeList<T>()`
 * resolves the serializer through `serializer(typeOf<T>())`. On Kotlin/Native there is no
 * reflection fallback, so a DTO without a generated serializer throws
 * `platformSpecificSerializerNotRegistered` at runtime — the app crashed on iOS when the retention
 * screen opened, while the JVM build silently got away with it. Every DTO decoded from Supabase
 * must live here in `core:network`, be public and annotated (R-DC-1, R-DC-5).
 *
 * `finished_at` and `error_message` are null while a run is in progress; every counter is
 * `NOT NULL DEFAULT 0` in the table but gets a default here too so an older server that omits it
 * cannot fail the decode of a whole page (R-DC-6). That matters for the P06-033 columns: rows written
 * before `20270118121600` simply do not have them, and they must decode as 0/false, not as an error.
 *
 * P06-033 — reading the two deletion-ish counters correctly, because conflating them is the defect
 * this schema change exists to end:
 *  - [storageOrphansDeleted] is a **legacy SQL row count** from the removed direct
 *    `delete from storage.objects` sweep. It has been permanently 0 since the
 *    `20270118120300` containment, and even when it was not, a catalog row disappearing never proved
 *    an object was erased. It must not be presented as deletion success.
 *  - [attachmentsPhysicallyDeleted] is the only field that may ever mean physical erasure, and only
 *    from a confirmed Supabase Storage API result (P06-024). It is 0 until a worker exists.
 */
@Serializable
public data class RetentionRunLogDto(
    @SerialName("id") val id: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("started_at") val startedAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("finished_at") val finishedAt: Instant? = null,
    @SerialName("tombstones_deleted") val tombstonesDeleted: Int = 0,
    @SerialName("hidden_deleted") val hiddenDeleted: Int = 0,
    @SerialName("storage_orphans_deleted") val storageOrphansDeleted: Int = 0,
    // P06-033: the attachment lifecycle counters, kept separate so no UI has to guess which number
    // means what. Marking is not erasure, and examined is not marked.
    @SerialName("attachments_marking_enabled") val attachmentsMarkingEnabled: Boolean = false,
    @SerialName("attachments_marked_eligible") val attachmentsMarkedEligible: Int = 0,
    @SerialName("attachments_marking_examined") val attachmentsMarkingExamined: Int = 0,
    @SerialName("attachments_marking_skipped") val attachmentsMarkingSkipped: Int = 0,
    @SerialName("attachments_queued_for_worker") val attachmentsQueuedForWorker: Int = 0,
    @SerialName("attachments_physically_deleted") val attachmentsPhysicallyDeleted: Int = 0,
    @SerialName("attachments_deletion_failed") val attachmentsDeletionFailed: Int = 0,
    @SerialName("status") val status: String,
    @SerialName("error_message") val errorMessage: String? = null,
)
