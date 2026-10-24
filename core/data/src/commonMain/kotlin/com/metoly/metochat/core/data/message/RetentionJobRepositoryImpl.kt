@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.RetentionJobResult
import com.metoly.metochat.core.domain.message.repository.RetentionRunLog
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.Instant as KtInstant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.time.Instant

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/**
 * Server-side message / tombstone retention job repository.
 *
 * Calls the `public.retention_run()` RPC (scheduled by `pg_cron` daily at 03:00 UTC, or invoked
 * on demand) which hard-deletes tombstone rows older than the configured TTL, hard-deletes
 * `message_hidden` markers older than their TTL, and sweeps Storage orphan objects in the
 * `chat-media` bucket.
 */
public class RetentionJobRepositoryImpl(
    private val supabase: SupabaseClient,
) : RetentionJobRepository {

    override suspend fun runRetentionJob(): AppResult<RetentionJobResult, String> =
        try {
            val element = supabase.postgrest
                .rpc("retention_run", buildJsonObject {})
                .decodeAs<JsonElement>()
            val result = json.decodeFromJsonElement(JsonObject.serializer(), element)

            AppResult.Success(
                RetentionJobResult(
                    tombstonesDeleted = result["tombstones_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                    hiddenDeleted = result["hidden_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                    storageOrphansDeleted = result["storage_orphans_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                    status = result["status"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                )
            )
        } catch (e: Exception) {
            AppResult.Failure(e.message ?: "retention_run failed")
        }

    override fun observeRetentionRuns(): Flow<List<RetentionRunLog>> = flow {
        // The retention run log is a small append-only audit table; fetch the latest 50 rows.
        val rows = supabase.postgrest
            .from("retention_run_log")
            .select(Columns.list("id", "started_at", "finished_at", "tombstones_deleted", "hidden_deleted", "storage_orphans_deleted", "status", "error_message")) {
                order("started_at", Order.DESCENDING)
                limit(50L)
            }
            .decodeList<RetentionRunLogDto>()

        emit(rows.map { it.toDomain() })
    }
}

private data class RetentionRunLogDto(
    public val id: String,
    public val started_at: String,
    public val finished_at: String?,
    public val tombstones_deleted: Int,
    public val hidden_deleted: Int,
    public val storage_orphans_deleted: Int,
    public val status: String,
    public val error_message: String?,
) {
    public fun toDomain(): RetentionRunLog = RetentionRunLog(
        id = id,
        startedAt = KtInstant.parse(started_at),
        finishedAt = finished_at?.let { KtInstant.parse(it) },
        tombstonesDeleted = tombstones_deleted,
        hiddenDeleted = hidden_deleted,
        storageOrphansDeleted = storage_orphans_deleted,
        status = status,
        errorMessage = error_message,
    )
}
