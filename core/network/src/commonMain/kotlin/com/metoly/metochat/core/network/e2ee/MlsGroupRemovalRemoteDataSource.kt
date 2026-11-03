@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** A role-checked, no-plaintext server mutation. Native MUST persist the exact intent first;
 * the server does not see that SQLCipher intent and cannot attest a signed MLS Commit. */
public interface MlsGroupRemovalRemoteDataSource {
    public suspend fun removeMember(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
    ): Boolean

    /** Reserve the EXACT set of already-departed accounts. This RPC never removes a member;
     * each member's own authenticated leave already revoked their server access. */
    public suspend fun reserveDeparted(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, toRoster: List<MlsWireRecipientDto>,
    ): Boolean
}

internal class SupabaseMlsGroupRemovalRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsGroupRemovalRemoteDataSource {
    override suspend fun removeMember(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
    ): Boolean = supabase.postgrest.rpc("remove_mls_group_member", buildJsonObject {
        put("p_sender_device_id", senderDeviceId)
        put("p_conversation_id", conversationId)
        put("p_commit_id", commitId)
        put("p_from_epoch", fromEpoch)
        put("p_from_revision", fromRevision)
        put("p_target_id", targetUserId)
        put("p_to_roster", SupabaseJson.encodeToJsonElement(
            ListSerializer(MlsWireRecipientDto.serializer()), toRoster,
        ))
    }).decodeAs<Boolean>()

    override suspend fun reserveDeparted(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, toRoster: List<MlsWireRecipientDto>,
    ): Boolean = supabase.postgrest.rpc("reserve_mls_group_departure_commit", buildJsonObject {
        put("p_sender_device_id", senderDeviceId)
        put("p_conversation_id", conversationId)
        put("p_commit_id", commitId)
        put("p_from_epoch", fromEpoch)
        put("p_from_revision", fromRevision)
        put("p_to_roster", SupabaseJson.encodeToJsonElement(
            ListSerializer(MlsWireRecipientDto.serializer()), toRoster,
        ))
    }).decodeAs<Boolean>()
}
