@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.AttachmentManifestException
import com.metoly.metochat.core.model.media.AttachmentManifestProblem
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.FileKey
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
 * while valid, and the small images it reads for rendering are kept in the cache directory (the OS
 * may clear it). Files a user downloads on purpose live in [PersistentMediaFileRepository] instead,
 * which keeps them where the OS does not clear them.
 */
internal class SupabaseMediaRepository(
    private val remote: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val clock: Clock,
    private val crypto: CryptoPlatform,
    private val ioDispatcher: CoroutineDispatcher,
) : MediaRepository {

    private class SignedUrl(val url: String, val expiresAt: Instant)
    private class StickerImageSizeException : Exception()

    private val log = Logger.withTag("MediaRepository")
    private val signedUrls = MutableStateFlow<Map<String, SignedUrl>>(emptyMap())
    private val downloadLocks = MutableStateFlow<Map<String, Mutex>>(emptyMap())
    private class SigningLock(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val signingLocks = mutableMapOf<String, SigningLock>()
    private val signingLocksGuard = Mutex()
    // P06-017: the age bound for the decrypted copies. A mutex and an interval, so a burst of downloads pays for one
    // directory read rather than one each.
    private val cacheSweepGuard = Mutex()
    private var lastCacheSweepAt: Instant? = null

    override fun authorizedUrl(path: String): AuthorizedUrl =
        AuthorizedUrl(url = remote.authenticatedUrl(path), headers = remote.authorizationHeaders())

    override suspend fun playbackUrl(path: String, forceRefresh: Boolean): AppResult<String, MediaError> =
        withSigningLock(path) {
            val now = clock.now()
            if (!forceRefresh) {
                signedUrls.value[path]?.takeIf { it.expiresAt - now >= MIN_REMAINING_VALIDITY }
                    ?.let { return@withSigningLock AppResult.Success(it.url) }
            } else {
                // A failed refresh must not allow a later ordinary request to reuse the rejected URL.
                signedUrls.update { it - path }
            }
            suspendRunCatching { remote.signedUrl(path, SIGNED_URL_VALIDITY) }.fold(
                onSuccess = { url ->
                    signedUrls.update { current ->
                        // Drops expired entries so the map stays small.
                        current.filterValues { it.expiresAt > now } + (path to SignedUrl(url, now + SIGNED_URL_VALIDITY))
                    }
                    AppResult.Success(url)
                },
                onFailure = { error ->
                    // Transport exceptions can include signed URLs or query parameters.
                    log.w { "Creating a playback URL failed" }
                    AppResult.Failure(error.toMediaError())
                },
            )
        }

    /** One in-flight signing operation per path; unused locks are removed even on cancellation. */
    private suspend fun <T> withSigningLock(path: String, action: suspend () -> T): T {
        val entry = signingLocksGuard.withLock {
            signingLocks.getOrPut(path) { SigningLock() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { action() }
        } finally {
            withContext(NonCancellable) {
                signingLocksGuard.withLock {
                    entry.users--
                    if (entry.users == 0) signingLocks.remove(path)
                }
            }
        }
    }

    /**
     * A decrypted copy of [source] in the cache (ADR 0048 §2.6), for image loaders and anything
     * else that needs a file rather than bytes. `null` when the object is not sealed, so the caller
     * can keep using the plain streaming URL for a legacy message.
     */
    override suspend fun decryptedCopy(source: MediaSource.Remote): AppResult<String?, MediaError> {
        val key = source.key ?: return AppResult.Success(null)
        return downloadToCache(
            path = source.path,
            fileName = source.path.substringAfterLast('/'),
            key = key,
            // The declared plaintext size, so a stream cut on a chunk boundary is refused.
            expectedPlaintextBytes = source.sizeBytes,
            // P06-012: verified before the object is fetched.
            manifest = source.manifest,
        )
    }

    override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> {
        val localPath = when (source) {
            is MediaSource.Local -> source.uri
            is MediaSource.Remote -> when (
                val downloaded = downloadToCache(
                    path = source.path,
                    fileName = source.path.substringAfterLast('/'),
                    key = source.key,
                    expectedPlaintextBytes = source.sizeBytes,
                    manifest = source.manifest,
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
     * Deletes the decrypted copies last written more than [DecryptedCopyRetention.MAX_AGE] before now (P06-017).
     *
     * Signing out and "free the space" empty this cache, but neither runs on a device that stays signed in and never
     * frees space — where a decrypted copy of a protected photo used to live until the OS happened to evict it. This
     * runs at most once per [DecryptedCopyRetention.SWEEP_INTERVAL], on a cache write, and never fails the download it
     * precedes: a sweep that cannot list the directory costs a re-fetch of something, not a message that will not open.
     */
    private suspend fun sweepExpiredCopies() {
        cacheSweepGuard.withLock {
            val now = clock.now()
            val last = lastCacheSweepAt
            if (last != null && now - last < DecryptedCopyRetention.SWEEP_INTERVAL) return@withLock
            lastCacheSweepAt = now
            suspendRunCatching {
                val cutoff = (now - DecryptedCopyRetention.MAX_AGE).toEpochMilliseconds()
                val deleted = files.evictDecryptedCopiesOlderThan(cutoff, log)
                if (deleted > 0) log.i { "Deleted $deleted decrypted cache copies older than ${DecryptedCopyRetention.MAX_AGE}" }
            }.onFailure { log.w(it) { "Sweeping the decrypted copies in the cache failed" } }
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
        manifest: AttachmentManifest? = null,
    ): AppResult<String, MediaError> =
        withContext(ioDispatcher) {
            // P06-017: give the copies already in this cache an age before adding to it — the moment the app is already
            // paying for disk, and the only moment a device that stays signed in ever spends anything on retention.
            sweepExpiredCopies()
            // One download per file; a second request waits and then finds the finished copy.
            lockFor(path).withLock {
                val directory = files.child(files.downloadsDirectory(), path.replace('/', '_'))
                val target = files.child(directory, SafeMediaFileNames.of(fileName))
                if (files.exists(target)) return@withLock AppResult.Success(target)

                val partial = "$target$PARTIAL_SUFFIX"
                val sealedCopy = "$partial$SEALED_SUFFIX"
                try {
                    if (key == null) {
                        remote.download(path, files.create(partial))
                    } else {
                        // Steps 1–7 before the first byte: an absurd, misdirected or forged manifest is refused with no request.
                        val verified = manifest?.let { crypto.verifyAttachmentManifest(key, it, expectedObjectPath = path) }
                        remote.download(path, files.create(sealedCopy))
                        if (verified != null) {
                            // Step 8: the bytes on disk are the ones the sender committed to, before any of them is decrypted.
                            if (ciphertextSha256(crypto, files, sealedCopy) != verified.cipherSha256) {
                                throw AttachmentManifestException(
                                    AttachmentManifestProblem.ContentMismatch,
                                    "the downloaded ciphertext is not the object the manifest describes",
                                )
                            }
                        }
                        files.open(sealedCopy).use { source ->
                            files.create(partial).use { sink ->
                                EncryptedFiles.open(
                                    crypto = crypto,
                                    key = key,
                                    source = source,
                                    sink = sink,
                                    expectedPlaintextBytes = manifest?.plainSizeBytes ?: expectedPlaintextBytes,
                                )
                            }
                        }
                    }
                    files.move(partial, target)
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
                    AppResult.Failure(error.toMediaError())
                } finally {
                    // The ciphertext copy only ever exists while it is being opened.
                    if (key != null) withContext(NonCancellable) { files.delete(sealedCopy) }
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

        /** Read size for the ciphertext digest: bounded so a 50 MiB object is never held in memory. */
        private const val PARTIAL_SUFFIX = ".part"
        private const val SEALED_SUFFIX = ".sealed"
        private const val MAX_STICKER_RENDER_BYTES = 5 * 1024 * 1024
    }
}
