package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Files of the private `chat-media` bucket. Stored files never change, so signed URLs are reused
 * while valid and downloaded documents are kept in the cache directory (the OS may clear it).
 */
internal class SupabaseMediaRepository(
    private val remote: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val clock: Clock,
    private val ioDispatcher: CoroutineDispatcher,
) : MediaRepository {

    private class SignedUrl(val url: String, val expiresAt: Instant)
    private class StickerImageSizeException : Exception()

    private val log = Logger.withTag("MediaRepository")
    private val signedUrls = MutableStateFlow<Map<String, SignedUrl>>(emptyMap())
    private val downloadLocks = MutableStateFlow<Map<String, Mutex>>(emptyMap())

    override fun authorizedUrl(path: String): AuthorizedUrl =
        AuthorizedUrl(url = remote.authenticatedUrl(path), headers = remote.authorizationHeaders())

    override suspend fun playbackUrl(path: String): AppResult<String, MediaError> {
        val now = clock.now()
        signedUrls.value[path]?.takeIf { it.expiresAt - now >= MIN_REMAINING_VALIDITY }?.let { return AppResult.Success(it.url) }
        return suspendRunCatching { remote.signedUrl(path, SIGNED_URL_VALIDITY) }.fold(
            onSuccess = { url ->
                signedUrls.update { current ->
                    // Drops expired entries so the map stays small.
                    current.filterValues { it.expiresAt > now } + (path to SignedUrl(url, now + SIGNED_URL_VALIDITY))
                }
                AppResult.Success(url)
            },
            onFailure = { error ->
                log.w(error) { "Creating a playback URL failed" }
                AppResult.Failure(error.toMediaError())
            },
        )
    }

    override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> {
        val localPath = when (source) {
            is MediaSource.Local -> source.uri
            is MediaSource.Remote -> when (val downloaded = downloadToCache(source.path, source.path.substringAfterLast('/'))) {
                is AppResult.Success -> downloaded.data
                is AppResult.Failure -> return AppResult.Failure(downloaded.error)
            }
        }
        return withContext(ioDispatcher) {
            suspendRunCatching {
                val size = files.size(localPath)
                if (size <= 0 || size > MAX_STICKER_RENDER_BYTES) throw StickerImageSizeException()
                files.readBytes(localPath).takeIf { it.size <= MAX_STICKER_RENDER_BYTES }
                    ?: throw StickerImageSizeException()
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { error ->
                    log.w(error) { "Reading sticker image bytes failed" }
                    AppResult.Failure(MediaError.Unknown)
                },
            )
        }
    }

    override suspend fun downloadToCache(path: String, fileName: String): AppResult<String, MediaError> =
        withContext(ioDispatcher) {
            // One download per file; a second request waits and then finds the finished copy.
            lockFor(path).withLock {
                val directory = files.child(files.downloadsDirectory(), path.replace('/', '_'))
                val target = files.child(directory, safeFileName(fileName))
                if (files.exists(target)) return@withLock AppResult.Success(target)

                val partial = "$target$PARTIAL_SUFFIX"
                try {
                    remote.download(path, files.create(partial))
                    files.move(partial, target)
                    AppResult.Success(target)
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) { files.delete(partial) }
                    throw cancelled
                } catch (error: Exception) {
                    log.w(error) { "Downloading a file failed" }
                    withContext(NonCancellable) { files.delete(partial) }
                    AppResult.Failure(error.toMediaError())
                }
            }
        }

    private fun lockFor(path: String): Mutex {
        downloadLocks.value[path]?.let { return it }
        return downloadLocks.updateAndGet { current -> if (path in current) current else current + (path to Mutex()) }.getValue(path)
    }

    internal companion object {
        /** Long enough for a long video; players fetch ranges lazily while it plays. */
        val SIGNED_URL_VALIDITY: Duration = 6.hours

        /** A cached URL is only handed out when it stays valid at least this long. */
        val MIN_REMAINING_VALIDITY: Duration = 30.minutes

        private const val PARTIAL_SUFFIX = ".part"
        private const val MAX_STICKER_RENDER_BYTES = 5 * 1024 * 1024
        private const val MAX_FILE_NAME_LENGTH = 120
        private const val FALLBACK_FILE_NAME = "file"
        private val UNSAFE_FILE_NAME_CHARACTERS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

        /** [fileName] without characters that are illegal in file names on any platform. */
        fun safeFileName(fileName: String): String {
            val cleaned = fileName
                .map { if (it in UNSAFE_FILE_NAME_CHARACTERS || it.isISOControl()) '_' else it }
                .joinToString("")
                .trim()
                .trimStart('.')
            if (cleaned.length <= MAX_FILE_NAME_LENGTH) return cleaned.ifEmpty { FALLBACK_FILE_NAME }
            // Keeps the extension, which tells the opening app what the file is.
            val extension = MimeTypes.extensionOf(cleaned).take(MAX_EXTENSION_KEEP)
            val base = cleaned.take(MAX_FILE_NAME_LENGTH - extension.length - 1)
            return if (extension.isEmpty()) cleaned.take(MAX_FILE_NAME_LENGTH) else "$base.$extension"
        }

        private const val MAX_EXTENSION_KEEP = 10
    }
}
