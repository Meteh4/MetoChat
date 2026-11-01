@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.media

import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.network.LegacyContentDisabledException
import com.metoly.metochat.core.network.SupabaseCredentials
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.storage.BucketApi
import io.github.jan.supabase.storage.UploadData
import io.github.jan.supabase.storage.UploadStatus
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.asByteWriteChannel
import kotlin.time.Duration
import kotlinx.io.RawSink
import kotlinx.io.Source

internal class SupabaseMediaRemoteDataSource(private val supabase: SupabaseClient) : MediaRemoteDataSource {

    private data class ObjectLocation(val bucket: BucketApi, val name: String)

    private fun location(path: String): ObjectLocation = if (path.startsWith(MlsMediaPath.PREFIX)) {
        ObjectLocation(
            supabase.storage.from(StorageBuckets.MLS_MEDIA),
            requireNotNull(MlsMediaPath.objectNameOrNull(path)) { "Invalid MLS media path" },
        )
    } else {
        ObjectLocation(supabase.storage.from(StorageBuckets.CHAT_MEDIA), path)
    }

    override fun authenticatedUrl(path: String): String = location(path).let { it.bucket.authenticatedUrl(it.name) }

    override fun authorizationHeaders(): Map<String, String> {
        // Without a session the publishable key is sent: Storage then refuses private files (401).
        val token = supabase.auth.currentAccessTokenOrNull() ?: SupabaseCredentials.publishableKey
        return mapOf(
            HttpHeaders.Authorization to "Bearer $token",
            API_KEY_HEADER to SupabaseCredentials.publishableKey,
        )
    }

    override suspend fun upload(
        path: String,
        content: Source,
        size: Long,
        contentType: String,
        onProgress: (sentBytes: Long) -> Unit,
    ) {
        // The old bucket accepts raw content. Reject before opening a request or reading even
        // one byte from the source; the private MLS bucket keeps its separate active-session RLS.
        if (!path.startsWith(MlsMediaPath.PREFIX)) throw LegacyContentDisabledException()
        val objectLocation = location(path)
        try {
            objectLocation.bucket.uploadAsFlow(objectLocation.name, UploadData(ByteReadChannel(content), size)) {
                this.contentType = ContentType.parse(contentType)
                upsert = false
            }.collect { status ->
                when (status) {
                    is UploadStatus.Progress -> onProgress(status.totalBytesSend)
                    is UploadStatus.Success -> onProgress(size)
                }
            }
        } catch (error: RestException) {
            // An earlier attempt stored the file but its response was lost: objects never change, so it is done.
            if (error.toStorageError() != StorageError.AlreadyExists) throw error.toStorageException(path)
            onProgress(size)
        }
    }

    override suspend fun signedUrl(path: String, expiresIn: Duration): String = try {
        location(path).let { it.bucket.createSignedUrl(it.name, expiresIn) }
    } catch (error: RestException) {
        throw error.toStorageException(path, badRequestMeansNotFound = true)
    }

    override suspend fun download(path: String, destination: RawSink) {
        try {
            val objectLocation = location(path)
            // The streaming download writes whatever the server answers, so a missing file is ruled out first.
            if (!objectLocation.bucket.exists(objectLocation.name)) {
                throw StorageRejectedException(StorageRejectedException.Reason.NotFound, path)
            }
            objectLocation.bucket.downloadAuthenticated(objectLocation.name, destination.asByteWriteChannel())
        } catch (error: RestException) {
            throw error.toStorageException(path, badRequestMeansNotFound = true)
        } finally {
            // Normally already closed by the channel; closing again is a no-op.
            runCatching { destination.close() }
        }
    }

    override suspend fun delete(paths: List<String>) {
        // Never delete an MLS ciphertext object: a native pending wire may still reference it.
        // This is enforced again by Storage RLS, not just by this honest-client guard.
        require(paths.none { it.startsWith(MlsMediaPath.PREFIX) }) { "MLS ciphertext media is immutable" }
        if (paths.isNotEmpty()) supabase.storage.from(StorageBuckets.CHAT_MEDIA).delete(paths)
    }

    private companion object {
        const val API_KEY_HEADER = "apikey"
    }
}
