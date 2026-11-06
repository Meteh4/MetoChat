@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.intercept.Interceptor
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.ImageResult
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import okio.Path.Companion.toPath

/**
 * Lets the UI load any [MediaSource] with Coil (`AsyncImage(model = source)`):
 *
 * - [MediaSource.Remote] becomes the file's stable Storage URL plus the current authorization
 *   headers. The URL never changes, so the memory and disk caches survive token refreshes. A
 *   *sealed* object (ADR 0048 §2.6) has no such URL: it is downloaded and opened first, and the
 *   loader is handed the plain local copy.
 * - [MediaSource.Local] becomes the file (absolute path) or content URI.
 */
internal class StoredMediaInterceptor(private val mediaRepository: MediaRepository) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val mapped = when (val data = request.data) {
            is MediaSource.Remote -> {
                val localCopy = if (data.isSealed) mediaRepository.decryptedCopy(data) else null
                when (localCopy) {
                    // A sealed object (ADR 0048 §2.6) is ciphertext: the loader gets a decrypted
                    // local copy instead of a URL it could not decode. When that copy cannot be
                    // made there is nothing else to try — the plain URL would hand the loader
                    // ciphertext, or, for an object the bucket no longer has, ask for it a second
                    // time — so the failure is reported as it is and the image shows its
                    // "can't be shown" state instead of a black page (ADR 0063 §5).
                    is AppResult.Failure ->
                        throw SealedMediaUnavailableException(data.path, localCopy.error)
                    is AppResult.Success -> localCopy.data
                        ?.let { decrypted -> request.newBuilder().data(decrypted.toPath()).build() }
                        ?: authorized(request, data)
                    null -> authorized(request, data)
                }
            }
            is MediaSource.Local -> request.newBuilder().data(localData(data.uri)).build()
            else -> return chain.proceed()
        }
        return chain.withRequest(mapped).proceed()
    }

    /** The file's stable Storage URL plus the headers that authorize it. */
    private fun authorized(request: ImageRequest, data: MediaSource.Remote): ImageRequest {
        val authorized = mediaRepository.authorizedUrl(data.path)
        val headers = NetworkHeaders.Builder().apply {
            authorized.headers.forEach { (name, value) -> set(name, value) }
        }.build()
        return request.newBuilder().data(authorized.url).httpHeaders(headers).build()
    }

    /** File paths (including Windows ones) as okio paths; URIs (`content://`, `file://`) as they are. */
    private fun localData(uri: String): Any =
        if (uri.startsWith("/") || WINDOWS_PATH.matches(uri)) uri.toPath() else uri

    private companion object {
        val WINDOWS_PATH = Regex("^[A-Za-z]:[\\\\/].*")
    }
}

/**
 * A sealed object could not be turned into something the image loader can draw: the object is gone
 * from the bucket, the key is not the one it was sealed with, or it could not be downloaded
 * (ADR 0063 §5). Carried to Coil's error handler, which shows "can't be shown" — never a black page
 * and never a second request for bytes the loader could not read anyway.
 */
internal class SealedMediaUnavailableException(
    path: String,
    val error: MediaError,
) : IllegalStateException("Media $path could not be read: $error")
