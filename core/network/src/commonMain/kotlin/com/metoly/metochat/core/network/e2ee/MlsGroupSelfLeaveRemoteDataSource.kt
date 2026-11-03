@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** [MlsLeaveStatus.Left] means server membership has actually ended. A retained peer
 * later authors the MLS Remove Commit; until then, sends at the former epoch are frozen. */
public enum class MlsLeaveStatus { NotRequested, Pending, Left }

public interface MlsGroupSelfLeaveRemoteDataSource {
    /** Own session-bound consent atomically revokes server membership, regardless of whether
     * a peer is online. Exact retries are idempotent. A competing epoch mutation fails closed. */
    public suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Complete ONLY an already recorded request; a background worker cannot invent consent. */
    public suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Read-only: opening settings must never submit consent. */
    public suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus

    /** Current departed accounts in the frozen MLS epoch; empty for authorized direct chats. */
    public suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String>

    /** Bounded peer lookup for departed accounts, older requests and singleton retries. */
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

    override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> =
        supabase.postgrest.rpc("mls_group_pending_departures", args(deviceId, conversationId))
            .decodeAs<List<String>>()

    override suspend fun next(deviceId: String, conversationId: String): String? =
        supabase.postgrest.rpc("next_mls_group_leave_request", args(deviceId, conversationId))
            .decodeAs<String?>()
}
