@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.widget.WidgetContract
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Downloads the small avatar images a widget shows and keeps them in memory so a busy message
 * stream never re-downloads the same photo (ADR 0049 §3). Public profile photos are fetched with a
 * plain Ktor client; private group photos go through [MediaRepository], which adds the session's
 * Storage authorization. A failure is not fatal: the widget falls back to the sender's initials.
 *
 * Safety invariants: only validated HTTPS URLs are requested ([WidgetAvatarRef.publicOrNull]); the
 * response is streamed and abandoned as soon as it exceeds [WidgetContract.MAX_AVATAR_BYTES], so an
 * oversized or hostile image can never be fully allocated in memory; the cache is mutex-guarded and
 * pruned to the currently referenced avatars, so it cannot grow without bound.
 */
internal class WidgetAvatarLoader(
    private val media: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher,
) : WidgetAvatarProvider {

    private val log = Logger.withTag("WidgetAvatarLoader")
    private val mutex = Mutex()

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
            // HttpRedirect is installed by default with `allowHttpsDowngrade = false`, so a public
            // avatar can never be redirected to cleartext HTTP. Re-installing the plugin here would
            // throw DuplicatePluginException; we only add the timeouts below.
        }
    }

    override suspend fun load(refs: Set<WidgetAvatarRef>): Map<String, String> = withContext(ioDispatcher) {
        val wanted: Map<String, WidgetAvatarRef> = refs.associateBy { it.fileName }
        val result = LinkedHashMap<String, String>()
        for ((fileName, ref) in wanted) {
            val bytes = mutex.withLock { cache[fileName] } ?: fetch(ref)?.also { fresh ->
                if (fresh.isNotEmpty() && fresh.size <= WidgetContract.MAX_AVATAR_BYTES) {
                    mutex.withLock { cache[fileName] = fresh }
                }
            }
            if (bytes == null || bytes.isEmpty() || bytes.size > WidgetContract.MAX_AVATAR_BYTES) continue
            result[fileName] = kotlin.io.encoding.Base64.Default.encode(bytes)
        }
        mutex.withLock { cache.keys.retainAll(wanted.keys) }
        result
    }

    /** Forgets every cached photo; called on sign-out so another account's bytes are not reused. */
    override suspend fun clear() = mutex.withLock { cache.clear() }

    private suspend fun fetch(ref: WidgetAvatarRef): ByteArray? = when (ref) {
        is WidgetAvatarRef.Public -> fetchPublic(ref.url)
        // The group photo lives in the private bucket; MediaRepository supplies the auth headers.
        is WidgetAvatarRef.Private -> media.loadImageBytes(MediaSource.Remote(ref.path)).getOrNull()
            ?.takeIf { it.size <= WidgetContract.MAX_AVATAR_BYTES }
    }

    /** Streams at most `MAX_AVATAR_BYTES + 1` bytes and refuses anything bigger. */
    private suspend fun fetchPublic(url: String): ByteArray? = try {
        val statement: HttpStatement = client.prepareGet(url)
        statement.execute { response ->
            val channel = response.bodyAsChannel()
            val collected = ByteArray(WidgetContract.MAX_AVATAR_BYTES)
            val chunk = ByteArray(CHUNK_BYTES)
            var total = 0
            while (true) {
                val read = channel.readAvailable(chunk)
                if (read <= 0) break
                if (total + read > WidgetContract.MAX_AVATAR_BYTES) {
                    channel.cancel()
                    return@execute null
                }
                chunk.copyInto(collected, destinationOffset = total, startIndex = 0, endIndex = read)
                total += read
            }
            collected.copyOf(total)
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        log.w(error) { "Could not load a public widget avatar" }
        null
    }

    private companion object {
        const val CHUNK_BYTES: Int = 8 * 1024
        const val REQUEST_TIMEOUT_MILLIS: Long = 8_000
        const val CONNECT_TIMEOUT_MILLIS: Long = 6_000
    }
}
