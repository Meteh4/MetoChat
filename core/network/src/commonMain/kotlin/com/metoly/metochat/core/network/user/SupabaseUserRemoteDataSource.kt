@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.SupabaseCredentials
import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.media.StorageBuckets
import com.metoly.metochat.core.network.media.StorageRejectedException
import com.metoly.metochat.core.network.media.toStorageException
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import com.metoly.metochat.core.network.user.dto.DataExportJobDto
import com.metoly.metochat.core.network.user.dto.ProfileDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.PostgrestUpdate
import io.github.jan.supabase.storage.BucketApi
import io.github.jan.supabase.storage.storage
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.asByteWriteChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.io.RawSink
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

internal class SupabaseUserRemoteDataSource(
    private val supabase: SupabaseClient,
    private val sharedChannels: SharedRealtimeChannels,
) : UserRemoteDataSource {

    private val avatars: BucketApi get() = supabase.storage.from(StorageBuckets.AVATARS)
    private val dsarExports: BucketApi get() = supabase.storage.from(StorageBuckets.DSAR_EXPORTS)

    override suspend fun fetchProfile(userId: String): ProfileDto? = selectSingleProfile(column = "id", value = userId)

    override suspend fun findByUsername(username: String): ProfileDto? =
        selectSingleProfile(column = "username", value = username)

    override suspend fun updateDetails(
        userId: String,
        firstName: String,
        lastName: String?,
        displayName: String,
        username: String,
    ): ProfileDto = updateOwnRow(userId) {
        set("first_name", firstName)
        set("last_name", lastName)
        set("display_name", displayName)
        set("username", username)
    }

    override suspend fun updateBio(userId: String, bio: String?): ProfileDto =
        updateOwnRow(userId) { set("bio", bio) }

    override suspend fun updateAvatarUrl(userId: String, avatarUrl: String?): ProfileDto =
        updateOwnRow(userId) { set("avatar_url", avatarUrl) }

    override suspend fun uploadAvatar(path: String, bytes: ByteArray, contentType: String): String {
        avatars.upload(path, bytes) {
            this.contentType = ContentType.parse(contentType)
            upsert = false
        }
        return avatars.publicUrl(path)
    }

    override suspend fun deleteAvatars(paths: List<String>) {
        if (paths.isNotEmpty()) avatars.delete(paths)
    }

    override suspend fun deleteAccount(email: String, code: String) {
        supabase.postgrest.rpc(
            function = DELETE_ACCOUNT_RPC,
            parameters = buildJsonObject {
                put("p_email", email)
                put("p_code", code)
            },
        )
    }

    override suspend fun getLatestDataExportJob(): DataExportJobDto? {
        val result = supabase.postgrest.rpc(function = GET_LATEST_DATA_EXPORT_JOB_RPC)
        val rawBody = result.data.trim()
        if (rawBody.isEmpty() || rawBody == "null") return null
        val element = SupabaseJson.parseToJsonElement(rawBody)
        if (element is JsonNull) return null
        return SupabaseJson.decodeFromJsonElement<DataExportJobDto>(element)
    }

    override suspend fun requestDataExport(deliveryMethod: String): DataExportJobDto =
        supabase.postgrest.rpc(
            function = REQUEST_DATA_EXPORT_RPC,
            parameters = buildJsonObject {
                put("p_delivery_method", deliveryMethod)
            },
        ).decodeAs<DataExportJobDto>()

    override suspend fun triggerDataExportWorker(jobId: String) {
        val token = supabase.auth.currentAccessTokenOrNull() ?: return
        val baseUrl = SupabaseCredentials.url.trimEnd('/')
        if (baseUrl.isEmpty()) return
        supabase.httpClient.post("$baseUrl/functions/v1/$EXPORT_USER_DATA_FUNCTION") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(API_KEY_HEADER, SupabaseCredentials.publishableKey)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("job_id", jobId)
                }.toString(),
            )
        }
    }

    override suspend fun downloadDataExportArchive(storagePath: String, destination: RawSink) {
        try {
            if (!dsarExports.exists(storagePath)) {
                throw StorageRejectedException(StorageRejectedException.Reason.NotFound, storagePath)
            }
            dsarExports.downloadAuthenticated(storagePath, destination.asByteWriteChannel())
        } catch (error: RestException) {
            throw error.toStorageException(storagePath, badRequestMeansNotFound = true)
        } finally {
            runCatching { destination.close() }
        }
    }

    override fun observeDataExportSignals(userId: String): Flow<Unit> =
        sharedChannels.observeBroadcast(
            topic = RealtimeTopics.inbox(userId),
            event = RealtimeTopics.DATA_EXPORT_CHANGED,
            replayOnConfigured = true,
        ).map { }

    private suspend fun selectSingleProfile(column: String, value: String): ProfileDto? =
        supabase.postgrest.from(PROFILES_TABLE)
            .select(Columns.list(*ProfileDto.COLUMNS)) {
                filter { eq(column, value) }
                limit(1)
            }
            .decodeSingleOrNull<ProfileDto>()

    /**
     * Nulls are sent explicitly (the client serializer otherwise omits them), so a cleared field is
     * really cleared; the stored row comes back so the device copy is exactly the server's.
     */
    private suspend fun updateOwnRow(userId: String, update: PostgrestUpdate.() -> Unit): ProfileDto =
        supabase.postgrest.from(PROFILES_TABLE)
            .update(update) {
                select(Columns.list(*ProfileDto.COLUMNS))
                filter { eq("id", userId) }
            }
            .decodeSingle<ProfileDto>()

    private companion object {
        const val PROFILES_TABLE = "profiles"
        const val DELETE_ACCOUNT_RPC = "delete_account"
        const val GET_LATEST_DATA_EXPORT_JOB_RPC = "get_latest_data_export_job"
        const val REQUEST_DATA_EXPORT_RPC = "request_data_export"
        const val EXPORT_USER_DATA_FUNCTION = "export-user-data"
        const val API_KEY_HEADER = "apikey"
    }
}
