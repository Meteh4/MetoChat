@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A request is NOT a completed membership change. Only a peer's signed Remove Commit,
 * acknowledged and activated by the remaining devices, can produce [MlsLeaveStatus.Left]. */
public enum class MlsLeaveStatus { NotRequested, Pending, Left }

public interface MlsGroupSelfLeaveRemoteDataSource {
    /** The user's own, device-session-bound consent to leave. Safe to retry after lost replies. */
    public suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Read-only: opening settings must never submit consent. */
    public suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Only a current, enrolled group member can obtain another member's pending request. */
    public suspend fun next(deviceId: String, conversationId: String): String?
}

internal class SupabaseMlsGroupSelfLeaveRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsGroupSelfLeaveRemoteDataSource {
    private fun args(deviceId: String, conversationId: String) = buildJsonObject {
        put("p_sender_device_id", deviceId)
        put("p_conversation_id", conversationId)
    }

    override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus =
        when (supabase.postgrest.rpc("request_mls_group_leave", args(deviceId, conversationId))
            .decodeAs<String>()) {
            "pending" -> MlsLeaveStatus.Pending
            "left" -> MlsLeaveStatus.Left
            else -> error("Unknown MLS leave response")
        }

    override suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus =
        when (supabase.postgrest.rpc("mls_group_leave_status", args(deviceId, conversationId))
            .decodeAs<String?>()) {
            null -> MlsLeaveStatus.NotRequested
            "pending" -> MlsLeaveStatus.Pending
            "left" -> MlsLeaveStatus.Left
            else -> error("Unknown MLS leave status")
        }

    override suspend fun next(deviceId: String, conversationId: String): String? =
        supabase.postgrest.rpc("next_mls_group_leave_request", args(deviceId, conversationId))
            .decodeAs<String?>()
}
