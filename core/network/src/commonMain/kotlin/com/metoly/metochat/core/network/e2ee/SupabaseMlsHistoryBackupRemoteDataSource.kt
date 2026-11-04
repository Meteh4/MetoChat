@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** PostgREST boundary only; no recovery key, native state or opened plaintext is sent. */
internal class SupabaseMlsHistoryBackupRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsHistoryBackupRemoteDataSource {
    override suspend fun keyId(deviceId: String): String? =
        supabase.postgrest.rpc("get_mls_history_backup_key_id", buildJsonObject {
            put("p_device_id", deviceId)
        }).decodeAs<String?>()

    override suspend fun put(
        deviceId: String, conversationId: String, row: MlsHistoryBackupRecordDto, keyId: String,
    ) {
        val saved = supabase.postgrest.rpc("put_mls_history_backup_record", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_conversation_id", conversationId)
            put("p_message_id", row.messageId)
            put("p_sent_at", row.sentAt.toString())
            put("p_key_id", keyId)
            put("p_nonce", row.nonce)
            put("p_ciphertext", row.ciphertext)
        }).decodeAs<Boolean>()
        check(saved) { "MLS history backup was not saved" }
    }

    override suspend fun page(
        deviceId: String, conversationId: String, beforeSentAt: kotlin.time.Instant?,
        beforeId: String?, limit: Int,
    ): List<MlsHistoryBackupRecordDto> =
        supabase.postgrest.rpc("get_mls_history_backup_records", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_conversation_id", conversationId)
            put("p_before_sent_at", beforeSentAt?.toString())
            put("p_before_id", beforeId)
            put("p_limit", limit)
        }).decodeList<MlsHistoryBackupRecordDto>()

    override suspend fun manifest(deviceId: String, conversationId: String): MlsHistoryBackupManifestDto? =
        supabase.postgrest.rpc("get_mls_history_backup_manifest", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_conversation_id", conversationId)
        }).decodeList<MlsHistoryBackupManifestDto>().singleOrNull()

    override suspend fun putManifest(
        deviceId: String, conversationId: String, previousId: String?,
        manifest: MlsHistoryBackupManifestDto,
    ) {
        val saved = supabase.postgrest.rpc("put_mls_history_backup_manifest", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_conversation_id", conversationId)
            put("p_previous_manifest_id", previousId)
            put("p_manifest_id", manifest.manifestId)
            put("p_record_count", manifest.recordCount)
            put("p_nonce", manifest.nonce)
            put("p_ciphertext", manifest.ciphertext)
        }).decodeAs<Boolean>()
        check(saved) { "MLS history backup manifest was not saved" }
    }

    override suspend fun forIds(
        deviceId: String, conversationId: String, messageIds: List<String>,
    ): List<MlsHistoryBackupRecordDto> =
        supabase.postgrest.rpc("get_mls_history_backup_records_for_ids", buildJsonObject {
            put("p_device_id", deviceId)
            put("p_conversation_id", conversationId)
            put("p_message_ids", JsonArray(messageIds.map { JsonPrimitive(it) }))
        }).decodeList<MlsHistoryBackupRecordDto>()

    override suspend fun deletedIds(
        deviceId: String, conversationId: String, messageIds: List<String>,
    ): Set<String> = supabase.postgrest.rpc("get_mls_history_backup_deleted_for_ids", buildJsonObject {
        put("p_device_id", deviceId)
        put("p_conversation_id", conversationId)
        put("p_message_ids", JsonArray(messageIds.map { JsonPrimitive(it) }))
    }).decodeList<MlsHistoryBackupDeletedDto>().map { it.messageId }.toSet()

    override suspend fun delete(
        deviceId: String, conversationId: String, messageIds: List<String>,
        previousId: String?, nextManifest: MlsHistoryBackupManifestDto?,
    ): Int = supabase.postgrest.rpc("delete_mls_history_backup_records", buildJsonObject {
        put("p_device_id", deviceId)
        put("p_conversation_id", conversationId)
        put("p_message_ids", JsonArray(messageIds.map { JsonPrimitive(it) }))
        put("p_previous_manifest_id", previousId)
        put("p_next_manifest_id", nextManifest?.manifestId)
        put("p_next_record_count", nextManifest?.recordCount)
        put("p_next_nonce", nextManifest?.nonce)
        put("p_next_ciphertext", nextManifest?.ciphertext)
    }).decodeAs<Int>()
}

@Serializable
private data class MlsHistoryBackupDeletedDto(
    @SerialName("message_id") val messageId: String,
)
