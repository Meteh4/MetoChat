@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** A read-only, authorization-checked prospective roster. Never independently authenticates
 * the new person's devices or permits a send. The apply RPC rechecks it under a row lock. */
@Serializable
public data class MlsGroupAdditionPlanDto(
    @SerialName("group_id") val groupId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("from_membership_revision") val fromMembershipRevision: Int,
    @SerialName("to_membership_revision") val toMembershipRevision: Int,
    @SerialName("from_roster") val fromRoster: List<MlsWireRecipientDto>,
    @SerialName("to_roster") val toRoster: List<MlsWireRecipientDto>,
)

/** Native MUST persist an immutable Commit reservation before [addMember] is invoked. This
 * transport cannot attest the MLS signature; its opaque publication/ACK is separate. */
public interface MlsGroupAdditionRemoteDataSource {
    public suspend fun plan(senderDeviceId: String, conversationId: String,
        targetUserId: String): MlsGroupAdditionPlanDto

    public suspend fun addMember(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
    ): Boolean

    /** A canonical, distinct list of TWO OR MORE users, applied in one transaction/Commit. */
    public suspend fun planBatch(senderDeviceId: String, conversationId: String,
        targetUserIds: List<String>): MlsGroupAdditionPlanDto

    public suspend fun addMembers(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>,
    ): Boolean
}

internal class SupabaseMlsGroupAdditionRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsGroupAdditionRemoteDataSource {
    override suspend fun plan(senderDeviceId: String, conversationId: String,
        targetUserId: String): MlsGroupAdditionPlanDto =
        supabase.postgrest.rpc("plan_mls_group_addition", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_target_id", targetUserId)
        }).decodeList<MlsGroupAdditionPlanDto>().single()

    override suspend fun addMember(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
    ): Boolean = supabase.postgrest.rpc("add_mls_group_member", buildJsonObject {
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

    override suspend fun planBatch(senderDeviceId: String, conversationId: String,
        targetUserIds: List<String>): MlsGroupAdditionPlanDto =
        supabase.postgrest.rpc("plan_mls_group_additions", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_target_ids", buildJsonArray {
                targetUserIds.forEach { add(JsonPrimitive(it)) }
            })
        }).decodeList<MlsGroupAdditionPlanDto>().single()

    override suspend fun addMembers(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        fromRevision: Int, targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>,
    ): Boolean = supabase.postgrest.rpc("add_mls_group_members", buildJsonObject {
        put("p_sender_device_id", senderDeviceId)
        put("p_conversation_id", conversationId)
        put("p_commit_id", commitId)
        put("p_from_epoch", fromEpoch)
        put("p_from_revision", fromRevision)
        put("p_target_ids", buildJsonArray {
            targetUserIds.forEach { add(JsonPrimitive(it)) }
        })
        put("p_to_roster", SupabaseJson.encodeToJsonElement(
            ListSerializer(MlsWireRecipientDto.serializer()), toRoster,
        ))
    }).decodeAs<Boolean>()
}
