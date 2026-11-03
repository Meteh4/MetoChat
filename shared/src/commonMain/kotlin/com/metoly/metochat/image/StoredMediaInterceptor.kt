@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.intercept.Interceptor
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageResult
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import okio.Path.Companion.toPath

/** Do not let an unavailable, tampered or wrong-owner sealed image become a network URL. */
internal suspend fun sealedImageFile(repository: MediaRepository, source: MediaSource.Remote): String {
    require(source.isSealed)
    return (repository.decryptedCopy(source) as? AppResult.Success)?.data
        ?: error("Sealed media could not be opened")
}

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
            is MediaSource.Remote -> if (data.isSealed || data.path.startsWith(MlsMediaPath.PREFIX)) {
                // Even a keyless MLS path is a FAILED image request, never permission to send
                // ciphertext to Coil's decoder or fall back to an authenticated Storage URL.
                request.newBuilder().data(sealedImageFile(mediaRepository, data).toPath()).build()
            } else {
                val authorized = mediaRepository.authorizedUrl(data.path)
                val headers = NetworkHeaders.Builder().apply {
                    authorized.headers.forEach { (name, value) -> set(name, value) }
                }.build()
                request.newBuilder().data(authorized.url).httpHeaders(headers).build()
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
