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
 * `finished_at` and `error_message` are null while a run is in progress; the three counters are
 * `NOT NULL DEFAULT 0` in the table but get defaults here too so an older server that omits them
 * cannot fail the decode of a whole page (R-DC-6).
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
    @SerialName("status") val status: String,
    @SerialName("error_message") val errorMessage: String? = null,
)
