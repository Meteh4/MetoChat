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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** RPC-only, per-installation relay; the Supabase response is not a verified MLS transcript. */
internal class SupabaseMlsInitialWelcomeRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsInitialWelcomeRemoteDataSource {
    override suspend fun claimInitialPackage(
        senderDeviceId: String,
        conversationId: String,
        bootstrapId: String,
        recipientUserId: String,
        recipientDeviceId: String,
        expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto =
        supabase.postgrest.rpc("claim_mls_initial_key_package", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_bootstrap_id", bootstrapId)
            put("p_recipient_user_id", recipientUserId)
            put("p_recipient_device_id", recipientDeviceId)
            put("p_expected_revision", expectedRevision)
            put("p_expected_signature_key", expectedSignatureKey)
        }).decodeList<MlsClaimedKeyPackageDto>().single()

    override suspend fun claimInitialPackages(
        senderDeviceId: String, conversationId: String, bootstrapId: String,
        targets: List<MlsWireRecipientDto>,
    ): List<MlsClaimedKeyPackageDto> =
        supabase.postgrest.rpc("claim_mls_initial_key_packages", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_bootstrap_id", bootstrapId)
            put("p_targets", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), targets,
            ))
        }).decodeList<MlsClaimedKeyPackageDto>()

    override suspend fun publish(prepared: MlsPreparedWelcomeDto): MlsInitialWelcomeDto {
        val response = supabase.postgrest.rpc("publish_mls_initial_welcome", buildJsonObject {
            put("p_sender_device_id", prepared.senderDeviceId)
            put("p_conversation_id", prepared.conversationId)
            put("p_bootstrap_id", prepared.bootstrapId)
            put("p_group_id", prepared.groupId)
            put("p_membership_revision", prepared.membershipRevision)
            put("p_roster", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), prepared.roster,
            ))
            put("p_recipients", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWelcomeRecipientDto.serializer()), prepared.recipients,
            ))
            put("p_welcome_wire", prepared.welcomeWire)
            put("p_wire_version", prepared.wireVersion)
        }).decodeAs<JsonElement>()
        val row = (response as? JsonArray)?.singleOrNull() ?: response
        check(row !is JsonNull) { "publish_mls_initial_welcome returned no row" }
        return SupabaseJson.decodeFromJsonElement(MlsInitialWelcomeDto.serializer(), row)
    }

    override suspend fun confirm(conversationId: String, bootstrapId: String): MlsInitialWelcomeDto? =
        supabase.postgrest.rpc("confirm_mls_initial_welcome", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_bootstrap_id", bootstrapId)
        }).decodeList<MlsInitialWelcomeDto>().singleOrNull()

    override suspend fun fetch(conversationId: String, recipientDeviceId: String): MlsReceivedWelcomeDto? =
        supabase.postgrest.rpc("get_mls_initial_welcome", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_recipient_device_id", recipientDeviceId)
        }).decodeList<MlsReceivedWelcomeDto>().singleOrNull()

    override suspend fun fetchInbox(
        recipientDeviceId: String,
        beforeCreatedAt: Instant?,
        beforeConversationId: String?,
        limit: Int,
    ): List<MlsReceivedWelcomeDto> =
        supabase.postgrest.rpc("get_mls_initial_welcome_inbox", buildJsonObject {
            put("p_recipient_device_id", recipientDeviceId)
            put("p_before_created_at", beforeCreatedAt?.toString())
            put("p_before_conversation_id", beforeConversationId)
            put("p_limit", limit)
        }).decodeList<MlsReceivedWelcomeDto>()

    override suspend fun acknowledge(conversationId: String, bootstrapId: String, recipientDeviceId: String): Boolean =
        supabase.postgrest.rpc("ack_mls_initial_welcome", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_bootstrap_id", bootstrapId)
            put("p_recipient_device_id", recipientDeviceId)
        }).decodeAs<Boolean>()

    override suspend fun repairInitialGroupRevision(
        conversationId: String, bootstrapId: String, senderDeviceId: String,
    ): Boolean = supabase.postgrest.rpc("repair_mls_initial_group_revision", buildJsonObject {
        put("p_conversation_id", conversationId)
        put("p_bootstrap_id", bootstrapId)
        put("p_sender_device_id", senderDeviceId)
    }).decodeAs<Boolean>()

    override suspend fun activate(conversationId: String, bootstrapId: String, senderDeviceId: String): Boolean =
        supabase.postgrest.rpc("activate_mls_initial_conversation", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_bootstrap_id", bootstrapId)
        }).decodeAs<Boolean>()
}
