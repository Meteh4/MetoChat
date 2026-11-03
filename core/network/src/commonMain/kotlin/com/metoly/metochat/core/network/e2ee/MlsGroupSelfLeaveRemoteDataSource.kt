@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A request is NOT a completed membership change. [MlsLeaveStatus.Left] requires an
 * activated peer-authored Remove Commit, or an authenticated terminal shutdown after the
 * group has become an active one-account MLS successor with no remaining recipients. */
public enum class MlsLeaveStatus { NotRequested, Pending, Left }

public interface MlsGroupSelfLeaveRemoteDataSource {
    /** Own session-bound consent. A sole member can close immediately; otherwise this is
     * pending until a peer-authored Commit activates. Exact retries are idempotent. */
    public suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Complete ONLY an already recorded request; a background worker cannot invent consent. */
    public suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Read-only: opening settings must never submit consent. */
    public suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus

    /** A current enrolled member can read a peer request, or their own pending singleton exit. */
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

    override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus =
        when (supabase.postgrest.rpc("finish_existing_mls_group_leave", args(deviceId, conversationId))
            .decodeAs<String>()) {
            "pending" -> MlsLeaveStatus.Pending
            "left" -> MlsLeaveStatus.Left
            else -> error("Unknown MLS pending-leave response")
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
