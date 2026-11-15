@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.RetentionJobResult
import com.metoly.metochat.core.domain.message.repository.RetentionRunLog
import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
private val log = Logger.withTag("RetentionJob")

/**
 * Server-side message / tombstone retention job repository.
 *
 * Calls the owner-only `public.retention_run()` RPC. The P00 containment migration
 * (`20270118120300_retention_storage_safety_guard.sql`) preserves tombstone TTL cleanup, keeps
 * per-user hidden markers for the lifetime of their messages, and disables the legacy Storage
 * orphan sweep. P06 must replace the sweep with a registry-backed Storage API lifecycle before
 * physical cleanup resumes.
 *
 * Normal account UI must not call this RPC: `RunRetentionJobUseCase` is fail-closed while
 * containment is active, and the backend revokes execution from API roles.
 */
public class RetentionJobRepositoryImpl(
    private val supabase: SupabaseClient,
) : RetentionJobRepository {

    override suspend fun runRetentionJob(): AppResult<RetentionJobResult, String> =
        suspendRunCatching {
            val element = supabase.postgrest
                .rpc("retention_run", buildJsonObject {})
                .decodeAs<JsonElement>()
            val result = json.decodeFromJsonElement(JsonObject.serializer(), element)

            RetentionJobResult(
                tombstonesDeleted = result["tombstones_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                hiddenDeleted = result["hidden_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                storageOrphansDeleted = result["storage_orphans_deleted"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                status = result["status"]?.jsonPrimitive?.contentOrNull ?: "unknown",
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Failure(it.message ?: "retention_run failed") },
        )

    override fun observeRetentionRuns(): Flow<List<RetentionRunLog>> = flow {
        // The retention run log is a small append-only audit table; fetch the latest 50 rows.
        // `decodeList<T>()` resolves the DTO serializer at runtime — and on Kotlin/Native a
        // missing serializer throws instead of falling back to reflection. Even with a correct DTO,
        // an offline device or a rejected read must not crash the screen over an audit list.
        // The column list is explicit, so the P06-033 lifecycle counters have to be named here to be
        // read at all; on a server that predates 20270118121600 this select fails and the guard below
        // reports an empty history rather than crashing.
        val rows = suspendRunCatching {
            supabase.postgrest
                .from("retention_run_log")
                .select(
                    Columns.list(
                        "id",
                        "started_at",
                        "finished_at",
                        "tombstones_deleted",
                        "hidden_deleted",
                        "storage_orphans_deleted",
                        "attachments_marking_enabled",
                        "attachments_marked_eligible",
                        "attachments_marking_examined",
                        "attachments_marking_skipped",
                        "attachments_queued_for_worker",
                        "attachments_physically_deleted",
                        "attachments_deletion_failed",
                        "status",
                        "error_message",
                    ),
                ) {
                    order("started_at", Order.DESCENDING)
                    limit(50L)
                }
                .decodeList<RetentionRunLogDto>()
        }.getOrElse { error ->
            log.w(error) { "Reading retention_run_log failed; reporting an empty history" }
            emptyList()
        }

        emit(rows.map { it.toDomain() })
    }
}
