@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.intercept.Interceptor
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageResult
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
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
internal class StoredMediaInterceptor(
    private val mediaRepository: MediaRepository,
    private val mediaFiles: MediaFileRepository,
) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val mapped = when (val data = request.data) {
            is MediaSource.Remote -> {
                // Reuse the same persistent plaintext copy the bubble displays before attempting
                // another download. This also makes the viewer work offline.
                val decrypted = resolveImageLocalCopy(data, mediaFiles::localFileFor, mediaRepository::decryptedCopy)
                if (decrypted != null) {
                    request.newBuilder().data(decrypted.toPath()).build()
                } else {
                    val authorized = mediaRepository.authorizedUrl(data.path)
                    val headers = NetworkHeaders.Builder().apply {
                        authorized.headers.forEach { (name, value) -> set(name, value) }
                    }.build()
                    request.newBuilder().data(authorized.url).httpHeaders(headers).build()
                }
            }
            is MediaSource.Local -> request.newBuilder().data(localData(data.uri)).build()
            else -> return chain.proceed()
        }
        return chain.withRequest(mapped).proceed()
    }

    /** File paths (including Windows ones) as okio paths; URIs (`content://`, `file://`) as they are. */
    private fun localData(uri: String): Any =
        if (uri.startsWith("/") || WINDOWS_PATH.matches(uri)) uri.toPath() else uri

    private companion object {
        val WINDOWS_PATH = Regex("^[A-Za-z]:[\\\\/].*")
    }
}

/** Return a local plaintext copy, or null only when an unsealed remote can be loaded directly. */
internal suspend fun resolveImageLocalCopy(
    source: MediaSource.Remote,
    localFileFor: suspend (String) -> String?,
    decryptedCopy: suspend (MediaSource.Remote) -> AppResult<String?, MediaError>,
): String? {
    localFileFor(source.path)?.let { return it }
    if (!source.isSealed) return null
    return when (val result = decryptedCopy(source)) {
        is AppResult.Success -> result.data ?: throw IllegalStateException("Sealed image has no decrypted copy")
        // Never send ciphertext to an image decoder as a fallback for a failed decryption.
        is AppResult.Failure -> throw IllegalStateException("Unable to open sealed image: ${result.error}")
    }
}
