@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Ciphertext-only group key delivery RPCs; inactive until the group E2EE rollout. */
internal class SupabaseGroupKeyRemoteDataSource(private val supabase: SupabaseClient) : GroupKeyRemoteDataSource {
    override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> =
        supabase.postgrest.rpc("get_group_key_snapshot", buildJsonObject { put("p_group_id", groupId) })
            .decodeList<GroupKeySnapshotMemberDto>()

    override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) {
        supabase.postgrest.rpc("publish_group_key_deliveries", buildJsonObject {
            put("p_group_id", groupId)
            put("p_epoch", epoch)
            put("p_deliveries", SupabaseJson.encodeToJsonElement(ListSerializer(GroupKeyDeliveryWriteDto.serializer()), deliveries))
        })
    }

    override suspend fun fetchState(groupId: String): GroupEncryptionStateDto? =
        supabase.postgrest.rpc("get_group_e2ee_state", buildJsonObject { put("p_group_id", groupId) })
            .decodeList<GroupEncryptionStateDto>()
            .singleOrNull()

    override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> =
        supabase.postgrest.rpc("get_group_key_deliveries", buildJsonObject {
            put("p_group_id", groupId)
            put("p_epoch", epoch)
        }).decodeList<GroupKeyDeliveryDto>()
}
