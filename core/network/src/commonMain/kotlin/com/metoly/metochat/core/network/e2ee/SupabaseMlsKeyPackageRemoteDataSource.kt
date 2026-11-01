@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** RPC-only transport for per-device MLS enrollment and one-time KeyPackages (ADR 0058). */
internal class SupabaseMlsKeyPackageRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsKeyPackageRemoteDataSource {
    override suspend fun registerDevice(deviceId: String, signatureKey: String): Long =
        supabase.postgrest.rpc("register_mls_device", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_signature_key", signatureKey)
        }).decodeAs<Long>()

    override suspend fun fetchDirectory(conversationId: String): List<MlsDeviceDirectoryRowDto> =
        supabase.postgrest.rpc("get_mls_device_directory", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeList<MlsDeviceDirectoryRowDto>()

    override suspend fun publishPackages(deviceId: String, packages: List<MlsKeyPackageWriteDto>) {
        supabase.postgrest.rpc("publish_mls_key_packages", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_packages", SupabaseJson.encodeToJsonElement(ListSerializer(MlsKeyPackageWriteDto.serializer()), packages))
        })
    }

    override suspend fun availablePackageCount(deviceId: String): Int =
        supabase.postgrest.rpc("get_mls_available_key_package_count", buildJsonObject {
            put("p_device_id", deviceId)
        }).decodeAs<Int>()

    override suspend fun confirmPublished(deviceId: String, packages: List<MlsKeyPackageWriteDto>): List<String> =
        supabase.postgrest.rpc("confirm_mls_key_package_publications", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_packages", SupabaseJson.encodeToJsonElement(ListSerializer(MlsKeyPackageWriteDto.serializer()), packages))
        }).decodeList<String>()

    override suspend fun claimPackage(
        senderDeviceId: String,
        conversationId: String,
        recipientUserId: String,
        recipientDeviceId: String,
        expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto =
        supabase.postgrest.rpc("claim_mls_key_package", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_recipient_user_id", recipientUserId)
            put("p_recipient_device_id", recipientDeviceId)
            put("p_expected_revision", expectedRevision)
            put("p_expected_signature_key", expectedSignatureKey)
        }).decodeList<MlsClaimedKeyPackageDto>().single()

    override suspend fun revokeDevice(deviceId: String): Long =
        supabase.postgrest.rpc("revoke_mls_device", buildJsonObject {
            put("p_device_id", deviceId)
        }).decodeAs<Long>()
}
