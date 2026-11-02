@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlin.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Transport only: the native SQLCipher outbox must have prepared the wire first. */
internal class SupabaseMlsApplicationRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsApplicationRemoteDataSource {
    override suspend fun state(conversationId: String): MlsConversationStateDto? {
        val reply = supabase.postgrest.rpc("get_mls_conversation_state", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<JsonElement>()
        return decodeMlsConversationStatePage(reply)
    }

    override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto {
        val response = supabase.postgrest.rpc("send_mls_application_message", buildJsonObject {
            put("p_sender_device_id", prepared.senderDeviceId)
            put("p_conversation_id", prepared.conversationId)
            put("p_client_id", prepared.clientId)
            put("p_group_id", prepared.groupId)
            put("p_epoch", prepared.epoch)
            put("p_membership_revision", prepared.membershipRevision)
            put("p_roster", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), prepared.roster,
            ))
            put("p_wire", prepared.wire)
            put("p_wire_version", prepared.wireVersion)
        }).decodeAs<JsonElement>()
        val row = (response as? JsonArray)?.singleOrNull() ?: response
        check(row !is JsonNull) { "send_mls_application_message returned no row" }
        return SupabaseJson.decodeFromJsonElement(MlsApplicationMessageDto.serializer(), row)
    }

    override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? =
        supabase.postgrest.rpc("confirm_mls_application_message", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_client_id", clientId)
        }).decodeList<MlsApplicationMessageDto>().singleOrNull()

    override suspend fun fetch(
        conversationId: String,
        beforeCreatedAt: Instant?,
        beforeId: String?,
        limit: Int,
    ): List<MlsApplicationMessageDto> =
        supabase.postgrest.rpc("get_mls_application_messages", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_before_created_at", beforeCreatedAt?.toString())
            put("p_before_id", beforeId)
            put("p_limit", limit)
        }).decodeList<MlsApplicationMessageDto>()

    override suspend fun fetchAfter(
        conversationId: String,
        afterDeliveryOrder: Long?,
        limit: Int,
    ): List<MlsApplicationMessageDto> =
        supabase.postgrest.rpc("get_mls_application_messages_after", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_after_delivery_order", afterDeliveryOrder)
            put("p_limit", limit)
        }).decodeList<MlsApplicationMessageDto>()
}

/** The synthetic DTO default must NEVER turn an old relay into an apparently stable group. */
internal fun decodeMlsConversationStatePage(reply: JsonElement): MlsConversationStateDto? {
    val rows = reply as? JsonArray ?: error("Invalid MLS conversation state page")
    check(rows.size <= 1) { "Ambiguous MLS conversation state" }
    val row = rows.singleOrNull() ?: return null
    val fields = row as? JsonObject ?: error("Invalid MLS conversation state")
    val flag = fields["transition_pending"] as? JsonPrimitive
    // A quoted "false" is not the server's boolean flag. Require a real JSON boolean and a
    // present roster array; a missing or null value cannot silently use a DTO default.
    check(fields["roster"] is JsonArray && flag != null && !flag.isString &&
        flag.booleanOrNull != null
    ) { "MLS pending transition state is unavailable" }
    return SupabaseJson.decodeFromJsonElement(MlsConversationStateDto.serializer(), row)
}
