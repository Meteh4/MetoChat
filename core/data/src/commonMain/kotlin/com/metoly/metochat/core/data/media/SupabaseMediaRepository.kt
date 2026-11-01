@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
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
 * while valid, and the small images it reads for rendering are kept in the cache directory (the OS
 * may clear it). Legacy files downloaded on purpose live in [PersistentMediaFileRepository]
 * instead. That repository retains explicitly downloaded MLS objects ONLY as ciphertext; their
 * original metadata/index remains in native SQLCipher, never in Room or a plaintext backup.
 */
internal class SupabaseMediaRepository(
    private val remote: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val clock: Clock,
    private val crypto: CryptoPlatform,
    private val ioDispatcher: CoroutineDispatcher,
    private val owner: LocalDataOwner,
    private val mlsLocks: MlsMediaLocks,
) : MediaRepository {

    private class OwnerChanged : Exception("Media owner changed during download")
    private class SignedUrl(val url: String, val expiresAt: Instant)
    private class StickerImageSizeException : Exception()

    private val log = Logger.withTag("MediaRepository")
    private val signedUrls = MutableStateFlow<Map<String, SignedUrl>>(emptyMap())
    private val downloadLocks = MutableStateFlow<Map<String, Mutex>>(emptyMap())

    override fun authorizedUrl(path: String): AuthorizedUrl {
        require(!path.startsWith(MlsMediaPath.PREFIX)) { "MLS media must be decrypted before display" }
        return AuthorizedUrl(url = remote.authenticatedUrl(path), headers = remote.authorizationHeaders())
    }

    override suspend fun playbackUrl(path: String): AppResult<String, MediaError> {
        if (path.startsWith(MlsMediaPath.PREFIX)) return AppResult.Failure(MediaError.Unknown)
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

    /**
     * A decrypted copy of [source] in the cache (ADR 0048 §2.6), for image loaders and anything
     * else that needs a file rather than bytes. `null` when the object is not sealed, so the caller
     * can keep using the plain streaming URL for a legacy message.
     */
    override suspend fun decryptedCopy(source: MediaSource.Remote): AppResult<String?, MediaError> {
        if (source.path.startsWith(MlsMediaPath.PREFIX) &&
            (source.key == null || source.sizeBytes == null || !MlsMediaCache.safeExtension(source.fileExtension) ||
                MlsMediaPath.objectNameOrNull(source.path) == null)
        ) {
            return AppResult.Failure(MediaError.Unknown)
        }
        val key = source.key ?: return AppResult.Success(null)
        return downloadToCache(
            path = source.path,
            fileName = source.path.substringAfterLast('/'),
            key = key,
            fileExtension = source.fileExtension,
            // The declared plaintext size, so a stream cut on a chunk boundary is refused.
            expectedPlaintextBytes = source.sizeBytes,
        )
    }

    override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> {
        if (source is MediaSource.Remote && source.path.startsWith(MlsMediaPath.PREFIX) &&
            (source.key == null || source.sizeBytes == null || !MlsMediaCache.safeExtension(source.fileExtension) ||
                MlsMediaPath.objectNameOrNull(source.path) == null)
        ) return AppResult.Failure(MediaError.Unknown)
        val localPath = when (source) {
            is MediaSource.Local -> source.uri
            is MediaSource.Remote -> when (
                val downloaded = downloadToCache(
                    path = source.path,
                    fileName = source.path.substringAfterLast('/'),
                    key = source.key,
                    expectedPlaintextBytes = source.sizeBytes,
                    fileExtension = source.fileExtension,
                )
            ) {
                is AppResult.Success -> downloaded.data
                is AppResult.Failure -> return AppResult.Failure(downloaded.error)
            }
        }
        return withContext(ioDispatcher) {
            suspendRunCatching {
                val size = files.size(localPath)
                if (size !in 1..MAX_STICKER_RENDER_BYTES) throw StickerImageSizeException()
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

    /**
     * Copies a stored file into the cache once, so reading it again is a file read.
     *
     * A sealed object ([key]) is downloaded as ciphertext into a partial file and opened into the
     * target: the plaintext never exists under a Storage path, and a failed open leaves nothing
     * behind to be picked up later by mistake.
     */
    private suspend fun downloadToCache(
        path: String,
        fileName: String,
        key: FileKey? = null,
        // The plaintext size the sealed message declares, where the caller has it: a sealed
        // stream cut on a chunk boundary opens cleanly but short, and only the size notices.
        expectedPlaintextBytes: Long? = null,
        fileExtension: String? = null,
    ): AppResult<String, MediaError> =
        withContext(ioDispatcher) {
            val userId = owner.userId.value ?: return@withContext AppResult.Failure(MediaError.SessionExpired)
            if (path.startsWith(MlsMediaPath.PREFIX) &&
                (key == null || expectedPlaintextBytes == null || expectedPlaintextBytes < 0 ||
                    !MlsMediaCache.safeOwnerId(userId) || !MlsMediaCache.safeExtension(fileExtension) ||
                    MlsMediaPath.objectNameOrNull(path) == null)
            ) {
                return@withContext AppResult.Failure(MediaError.Unknown)
            }
            // One download per file; a second request waits and then finds the finished copy.
            lockFor(path).withLock {
                val target = if (path.startsWith(MlsMediaPath.PREFIX) && key != null && expectedPlaintextBytes != null) {
                    MlsMediaCache.target(files, crypto, userId, path, key, expectedPlaintextBytes, requireNotNull(fileExtension))
                } else {
                    val directory = files.child(files.downloadsDirectory(), path.replace('/', '_'))
                    files.child(directory, SafeMediaFileNames.of(fileName))
                }
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MediaError.SessionExpired)
                if (files.exists(target)) {
                    if (!path.startsWith(MlsMediaPath.PREFIX) ||
                        runCatching { files.size(target) == expectedPlaintextBytes }.getOrDefault(false)
                    ) return@withLock AppResult.Success(target)
                    // The OS may clear cache files, or a partial copy may remain after a crash.
                    // Never pass an incomplete plaintext file to the image loader/player.
                    if (suspendRunCatching { files.delete(target) }.isFailure) {
                        return@withLock AppResult.Failure(MediaError.Unknown)
                    }
                }

                val partial = "$target$PARTIAL_SUFFIX"
                val sealedCopy = "$partial$SEALED_SUFFIX"
                try {
                    if (path.startsWith(MlsMediaPath.PREFIX) && key != null && expectedPlaintextBytes != null) {
                        val retained = MlsRetainedCiphertext.target(files, crypto, userId, path, key, expectedPlaintextBytes)
                        if (MlsRetainedCiphertext.restore(files, crypto, retained, target, key, expectedPlaintextBytes)) {
                            if (owner.userId.value != userId) {
                                files.delete(target)
                                throw OwnerChanged()
                            }
                            return@withLock AppResult.Success(target)
                        }
                    }
                    if (key == null) {
                        remote.download(path, files.create(partial))
                    } else {
                        remote.download(path, files.create(sealedCopy))
                        files.open(sealedCopy).use { source ->
                            files.create(partial).use { sink ->
                                EncryptedFiles.open(
                                    crypto = crypto,
                                    key = key,
                                    source = source,
                                    sink = sink,
                                    expectedPlaintextBytes = expectedPlaintextBytes,
                                )
                            }
                        }
                    }
                    if (owner.userId.value != userId) throw OwnerChanged()
                    files.move(partial, target)
                    if (owner.userId.value != userId) {
                        files.delete(target)
                        throw OwnerChanged()
                    }
                    AppResult.Success(target)
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        files.delete(partial)
                        files.delete(sealedCopy)
                    }
                    throw cancelled
                } catch (error: Exception) {
                    log.w(error) { "Downloading a file failed" }
                    withContext(NonCancellable) {
                        files.delete(partial)
                        files.delete(sealedCopy)
                    }
                    AppResult.Failure(if (error is OwnerChanged) MediaError.SessionExpired else error.toMediaError())
                } finally {
                    // The ciphertext copy only ever exists while it is being opened.
                    if (key != null) withContext(NonCancellable) { files.delete(sealedCopy) }
                }
            }
        }

    private fun lockFor(path: String): Mutex {
        if (path.startsWith(MlsMediaPath.PREFIX)) return mlsLocks.forPath(path)
        downloadLocks.value[path]?.let { return it }
        return downloadLocks.updateAndGet { current -> if (path in current) current else current + (path to Mutex()) }.getValue(path)
    }

    internal companion object {
        /** Long enough for a long video; players fetch ranges lazily while it plays. */
        val SIGNED_URL_VALIDITY: Duration = 6.hours

        /** A cached URL is only handed out when it stays valid at least this long. */
        val MIN_REMAINING_VALIDITY: Duration = 30.minutes

        private const val PARTIAL_SUFFIX = ".part"
        private const val SEALED_SUFFIX = ".sealed"
        private const val MAX_STICKER_RENDER_BYTES = 5 * 1024 * 1024
    }
}
