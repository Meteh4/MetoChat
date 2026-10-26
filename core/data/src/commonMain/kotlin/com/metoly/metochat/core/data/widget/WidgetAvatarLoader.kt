@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaSource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Downloads the small avatar images a widget shows and keeps them in memory so a busy message
 * stream never re-downloads the same photo (ADR 0049 §3). Public profile photos are fetched with a
 * plain Ktor client; private group photos go through [MediaRepository], which adds the session's
 * Storage authorization. A failure is not fatal: the widget falls back to the sender's initials.
 */
internal class WidgetAvatarLoader(
    private val media: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher,
) {

    /** fileName → bytes; pruned to the currently referenced avatars on every [load]. */
    private val cache = LinkedHashMap<String, ByteArray>()

    private val client: HttpClient by lazy {
        // Engine is resolved per platform (OkHttp / Darwin / OkHttp), exactly like
        // NominatimGeocodingRemoteDataSource's client. No Supabase defaults/headers are attached,
        // so a public avatar URL never receives the app's anon key.
        HttpClient {
            expectSuccess = true
            install(HttpTimeout) {
                requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
                connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            }
        }
    }

    suspend fun load(refs: Set<WidgetAvatarRef>): Map<String, String> = withContext(ioDispatcher) {
        val wanted: Map<String, WidgetAvatarRef> = refs.associateBy { it.fileName }
        // Drop avatars no longer shown anywhere so the cache cannot grow without bound.
        cache.keys.retainAll(wanted.keys)
        val result = LinkedHashMap<String, String>()
        for ((fileName, ref) in wanted) {
            val bytes = cache[fileName] ?: fetch(ref)?.also { cache[fileName] = it }
            if (bytes == null || bytes.isEmpty() || bytes.size > MAX_AVATAR_BYTES) continue
            result[fileName] = kotlin.io.encoding.Base64.Default.encode(bytes)
        }
        result
    }

    /** Forgets every cached photo; called on sign-out so another account's bytes are not reused. */
    fun clear() {
        cache.clear()
    }

    private suspend fun fetch(ref: WidgetAvatarRef): ByteArray? = when (ref) {
        is WidgetAvatarRef.Public -> try {
            val bytes: ByteArray = client.get(ref.url).body()
            bytes.takeIf { it.size <= MAX_AVATAR_BYTES }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            null
        }
        // The group photo lives in the private bucket; MediaRepository supplies the auth headers.
        is WidgetAvatarRef.Private -> media.loadImageBytes(MediaSource.Remote(ref.path)).getOrNull()
    }

    private companion object {
        const val MAX_AVATAR_BYTES: Int = 512 * 1024
        const val REQUEST_TIMEOUT_MILLIS: Long = 8_000
        const val CONNECT_TIMEOUT_MILLIS: Long = 6_000
    }
}
