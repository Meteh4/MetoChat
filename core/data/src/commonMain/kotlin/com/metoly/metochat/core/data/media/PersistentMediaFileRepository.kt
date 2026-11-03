@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.MlsMediaReferences
import com.metoly.metochat.core.data.e2ee.MlsOpenedApplicationMessage
import com.metoly.metochat.core.data.e2ee.MlsProtectedMediaIndex
import com.metoly.metochat.core.data.e2ee.MlsRetainedMediaRow
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.database.dao.MediaFileDao
import com.metoly.metochat.core.database.entity.MediaFileEntity
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.media.StoredMediaFile
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.RawSink

/**
 * [MediaFileRepository] on the device's file system. Legacy copies use Room's `media_files` index;
 * confirmed MLS attachments use a separate, owner-bound SQLCipher index and retain ONLY the
 * authenticated Storage ciphertext in the persistent directory. Playable MLS plaintext lives
 * exclusively in OS-evictable cache and is restored by opening the retained GCM file offline.
 * A directory entry by itself cannot supply the attachment's private name, key or MIME type.
 */
internal class PersistentMediaFileRepository(
    private val remote: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val records: MediaFileDao,
    private val clock: Clock,
    private val crypto: CryptoPlatform,
    private val ioDispatcher: CoroutineDispatcher,
    private val owner: LocalDataOwner,
    private val mlsLocks: MlsMediaLocks,
    private val protectedMedia: MlsProtectedMediaIndex? = null,
) : MediaFileRepository {

    private class OwnerChanged : Exception("Media owner changed during download")
    private val log = Logger.withTag("MediaFileRepository")
    private val locks = MutableStateFlow<Map<String, Mutex>>(emptyMap())
    private val retainedChanges = MutableStateFlow(0L)

    override suspend fun localFileFor(path: String): String? = withContext(ioDispatcher) {
        if (owner.userId.value == null) return@withContext null
        // This API has only a path, not the authenticated key/length. Never return a plaintext
        // MLS cache copy without that binding, and never read an MLS filename out of Room.
        if (path.startsWith(MlsMediaPath.PREFIX)) return@withContext null
        val record = readRecord(path) ?: return@withContext null
        if (files.exists(record.localPath)) return@withContext record.localPath
        // The copy is gone (deleted outside the app): forget it instead of going on promising it.
        forget(path)
        null
    }

    override suspend fun cachedMlsCopy(source: MediaSource.Remote): String? = withContext(ioDispatcher) {
        val userId = owner.userId.value ?: return@withContext null
        val key = source.key ?: return@withContext null
        val size = source.sizeBytes ?: return@withContext null
        val extension = source.fileExtension ?: return@withContext null
        if (size <= 0 || MlsMediaPath.objectNameOrNull(source.path) == null ||
            !MlsMediaCache.safeExtension(extension)
        ) return@withContext null
        val target = runCatching { MlsMediaCache.target(files, crypto, userId, source.path, key, size, extension) }
            .getOrNull() ?: return@withContext null
        mlsLocks.forPath(source.path).withLock {
            if (owner.userId.value != userId) return@withLock null
            if (runCatching { files.exists(target) && files.size(target) == size }.getOrDefault(false)) {
                return@withLock target
            }
            // A plaintext OS cache miss can be restored offline from the deliberately retained
            // ciphertext. Recheck the complete reference against native history first; a path or
            // a directory entry alone never authorizes decryption for another owner/message.
            val opened = suspendRunCatching { authenticatedMedia(userId, source) }.getOrNull()
                ?: return@withLock null
            if (opened.isHidden) return@withLock null
            val sealed = MlsRetainedCiphertext.target(files, crypto, userId, source.path, key, size)
            if (!MlsRetainedCiphertext.hasCompleteCopy(files, crypto, sealed, key, size)) return@withLock null
            val restored = MlsRetainedCiphertext.restore(files, crypto, sealed, target, key, size)
            if (owner.userId.value != userId) {
                files.delete(target)
                return@withLock null
            }
            target.takeIf { restored }
        }
    }

    override fun storedFiles(): Flow<List<StoredMediaFile>> =
        combine(owner.userId, records.observeAll(), retainedChanges) { userId, rows, _ ->
            if (userId == null) emptyList() else {
                // Never reintroduce a historical MLS Room row as a path-only download.
                val legacy = rows.filterNot { it.path.startsWith(MlsMediaPath.PREFIX) }
                    .filter { files.exists(it.localPath) }.map { it.toStoredFile() }
                val mls = if (protectedMedia == null) emptyList() else suspendRunCatching {
                    retainedFiles(userId)
                }.onFailure { log.w(it) { "Reading the protected media index failed" } }.getOrDefault(emptyList())
                if (owner.userId.value == userId) legacy + mls else emptyList()
            }
        }.flowOn(ioDispatcher)

    private suspend fun retainedFiles(userId: String): List<StoredMediaFile> {
        val index = protectedMedia ?: return emptyList()
        val result = mutableListOf<StoredMediaFile>()
        var before: MlsRetainedMediaRow? = null
        // Bound a corrupt/untrusted index or a cyclic bridge response. A full page advances by
        // (timestamp,path); it never skips equal-time rows.
        repeat(100) {
            val page = index.page(userId, before, 100)
            val previous = before
            if (page.size > 100 || (previous != null && page.firstOrNull()?.let { row ->
                    row.downloadedAtMicros > previous.downloadedAtMicros ||
                        row.downloadedAtMicros == previous.downloadedAtMicros && row.path >= previous.path
                } == true)) error("Protected media page did not advance")
            for (row in page) {
                val opened = index.authenticatedRecord(userId, row.conversationId, row.messageId)
                    ?: error("Protected media history is missing")
                if (opened.messageId != row.messageId || opened.conversationId != row.conversationId) {
                    error("Protected media index points to another message")
                }
                val media = MlsMediaReferences.forPath(opened, row.path)
                    ?: error("Protected media reference changed")
                val source = media.source
                val key = source.key ?: error("Unsealed MLS media entry")
                val size = source.sizeBytes ?: error("Missing MLS media length")
                val extension = source.fileExtension ?: error("Missing MLS media extension")
                val sealed = MlsRetainedCiphertext.target(files, crypto, userId, row.path, key, size)
                if (!MlsRetainedCiphertext.hasCompleteCopy(files, crypto, sealed, key, size)) continue
                result += StoredMediaFile(
                    path = row.path,
                    localPath = MlsMediaCache.target(files, crypto, userId, row.path, key, size, extension),
                    fileName = media.fileName, kind = media.kind, mimeType = media.mimeType,
                    // The actual persistent disk usage is ciphertext plus AES-GCM tags.
                    sizeBytes = files.size(sealed), downloadedAtMicros = row.downloadedAtMicros,
                    savedToDevice = row.savedToDevice,
                )
            }
            if (page.size < 100) return result
            before = page.last()
        }
        error("Protected media index exceeds the bounded storage view")
    }

    private suspend fun authenticatedMedia(userId: String, source: MediaSource.Remote): MlsOpenedApplicationMessage? {
        val index = protectedMedia ?: return null
        val parts = MlsMediaPath.objectNameOrNull(source.path)?.split('/') ?: return null
        val opened = index.mediaForClient(userId, parts[0], parts[2]) ?: return null
        require(!opened.isHidden && MlsMediaReferences.forSource(opened, source) != null) {
            "MLS attachment is not the exact native-authenticated reference"
        }
        return opened
    }

    override suspend fun ensureDownloaded(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
        sizeBytes: Long?,
        key: FileKey?,
        onProgress: (Float?) -> Unit,
    ): AppResult<String, MediaError> = withContext(ioDispatcher) {
        val userId = owner.userId.value ?: return@withContext AppResult.Failure(MediaError.SessionExpired)
        // Never adopt an older plaintext cache entry or download an MLS object without the
        // key AND the authenticated length that detects a chunk-boundary truncation.
        if (path.startsWith(MlsMediaPath.PREFIX) &&
            (key == null || sizeBytes == null || sizeBytes <= 0 ||
                !MlsMediaCache.safeOwnerId(userId) || MlsMediaPath.objectNameOrNull(path) == null)
        ) {
            return@withContext AppResult.Failure(MediaError.Unknown)
        }
        localFileFor(path)?.let {
            return@withContext if (owner.userId.value == userId) AppResult.Success(it)
                else AppResult.Failure(MediaError.SessionExpired)
        }
        // One download per file: a second caller waits and then finds the finished copy.
        lockFor(path).withLock {
            if (owner.userId.value != userId) return@withLock AppResult.Failure(MediaError.SessionExpired)
            localFileFor(path)?.let {
                return@withLock if (owner.userId.value == userId) AppResult.Success(it)
                    else AppResult.Failure(MediaError.SessionExpired)
            }
            download(path, fileName, kind, mimeType, sizeBytes, key, onProgress, userId)
        }
    }

    override suspend fun delete(path: String) {
        withContext(ioDispatcher) {
            lockFor(path).withLock {
                if (path.startsWith(MlsMediaPath.PREFIX)) {
                    val userId = owner.userId.value ?: return@withLock
                    // A stale screen cannot delete another owner's sealed copy or plaintext cache.
                    val cache = runCatching { MlsMediaCache.directory(files, userId, path) }.getOrNull()
                        ?: return@withLock
                    val sealed = MlsRetainedCiphertext.directory(files, crypto, userId, path)
                    val deleted = suspendRunCatching {
                        files.delete(cache)
                        files.delete(sealed)
                    }.onFailure { log.w(it) { "Deleting an MLS media copy failed" } }.isSuccess
                    if (deleted && owner.userId.value == userId) {
                        suspendRunCatching { protectedMedia?.forget(userId, path) }
                            .onFailure { log.w(it) { "Forgetting protected MLS media failed" } }
                        retainedChanges.update { it + 1 }
                    }
                } else {
                    suspendRunCatching { files.delete(directoryFor(path)) }
                        .onFailure { log.w(it) { "Deleting a media copy failed" } }
                    forget(path)
                }
            }
        }
    }

    override suspend fun deleteAll() {
        withContext(ioDispatcher) {
            suspendRunCatching { files.delete(files.mediaDirectory()) }
                .onFailure { log.w(it) { "Deleting the media directory failed" } }
            suspendRunCatching { files.delete(MlsMediaCache.root(files)) }
                .onFailure { log.w(it) { "Deleting the MLS media cache failed" } }
            suspendRunCatching { files.delete(files.exportsDirectory()) }
                .onFailure { log.w(it) { "Deleting the exports directory failed" } }
            suspendRunCatching { records.deleteAll() }
                .onFailure { log.w(it) { "Forgetting every downloaded file failed" } }
            val userId = owner.userId.value
            if (userId != null) suspendRunCatching { protectedMedia?.forgetAll(userId) }
                .onFailure { log.w(it) { "Forgetting protected MLS media failed" } }
            retainedChanges.update { it + 1 }
        }
    }

    override suspend fun markSavedToDevice(path: String) {
        if (path.startsWith(MlsMediaPath.PREFIX)) {
            val userId = owner.userId.value ?: return
            withContext(ioDispatcher) {
                suspendRunCatching { protectedMedia?.markSaved(userId, path) }
                    .onFailure { log.w(it) { "Recording a protected gallery save failed" } }
                retainedChanges.update { it + 1 }
            }
            return
        }
        withContext(ioDispatcher) {
            suspendRunCatching { records.markSavedToDevice(path) }
                .onFailure { log.w(it) { "Recording a gallery save of $path failed" } }
        }
    }

    /** Legacy media keeps its existing, deliberately separate Room-backed download path. */
    private suspend fun download(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
        sizeBytes: Long?,
        key: FileKey?,
        onProgress: (Float?) -> Unit,
        userId: String,
    ): AppResult<String, MediaError> {
        if (path.startsWith(MlsMediaPath.PREFIX)) {
            return downloadMls(path, fileName, requireNotNull(sizeBytes), requireNotNull(key), onProgress, userId)
        }
        val target = files.child(directoryFor(path), SafeMediaFileNames.of(fileName))
        if (files.exists(target)) {
            if (owner.userId.value != userId) return AppResult.Failure(MediaError.SessionExpired)
            record(path, target, fileName, kind, mimeType)
            onProgress(1f)
            return AppResult.Success(target)
        }
        val partial = "$target$PARTIAL_SUFFIX"
        val sealedCopy = "$partial$SEALED_SUFFIX"
        return try {
            onProgress(if (sizeBytes == null || sizeBytes <= 0) null else 0f)
            if (key == null) {
                remote.download(path, CountingSink(files.create(partial), sizeBytes, onProgress))
            } else {
                val sealedSize = sizeBytes?.let { crypto.sealedFileSize(it, key) }
                remote.download(path, CountingSink(files.create(sealedCopy), sealedSize, onProgress))
                files.open(sealedCopy).use { source ->
                    files.create(partial).use { sink ->
                        EncryptedFiles.open(crypto, key, source, sink, expectedPlaintextBytes = sizeBytes)
                    }
                }
            }
            if (owner.userId.value != userId) throw OwnerChanged()
            files.move(partial, target)
            if (owner.userId.value != userId) {
                files.delete(target)
                throw OwnerChanged()
            }
            record(path, target, fileName, kind, mimeType)
            onProgress(1f)
            AppResult.Success(target)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { files.delete(partial) }
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Downloading legacy media failed" }
            withContext(NonCancellable) { files.delete(partial) }
            AppResult.Failure(if (error is OwnerChanged) MediaError.SessionExpired else error.toMediaError())
        } finally {
            if (key != null) withContext(NonCancellable) { files.delete(sealedCopy) }
        }
    }

    /**
     * Only a completed/confirmed, exact native attachment gains a persistent *ciphertext* copy
     * and SQLCipher index row. A pending attempt may still have a transient, cache-only preview;
     * it must not appear in the global storage list or turn into a plaintext backup.
     */
    private suspend fun downloadMls(
        path: String, fileName: String, size: Long, key: FileKey,
        onProgress: (Float?) -> Unit, userId: String,
    ): AppResult<String, MediaError> {
        val extension = MimeTypes.safeExtension(fileName, fallback = "bin")
        val source = MediaSource.Remote(path, key, size, extension)
        val opened = try {
            authenticatedMedia(userId, source)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Checking the protected attachment failed" }
            return AppResult.Failure(MediaError.Unknown)
        }
        val target = MlsMediaCache.target(files, crypto, userId, path, key, size, extension)
        val sealed = opened?.let { MlsRetainedCiphertext.target(files, crypto, userId, path, key, size) }
        val index = protectedMedia
        val cacheReady = runCatching { files.exists(target) && files.size(target) == size }.getOrDefault(false)
        val retained = sealed != null && MlsRetainedCiphertext.hasCompleteCopy(files, crypto, sealed, key, size)
        val partial = "$target$PARTIAL_SUFFIX"
        val sealedScratch = "$partial$SEALED_SUFFIX"
        try {
            if (owner.userId.value != userId) throw OwnerChanged()
            if (cacheReady && (opened == null || retained)) {
                if (opened != null) {
                    requireNotNull(index).retain(userId, opened, source, clock.now().toEpochMicros())
                    retainedChanges.update { it + 1 }
                }
                if (owner.userId.value != userId) throw OwnerChanged()
                onProgress(1f)
                return AppResult.Success(target)
            }
            if (retained && sealed != null && !cacheReady &&
                MlsRetainedCiphertext.restore(files, crypto, sealed, target, key, size)
            ) {
                if (owner.userId.value != userId) throw OwnerChanged()
                requireNotNull(index).retain(userId, requireNotNull(opened), source, clock.now().toEpochMicros())
                retainedChanges.update { it + 1 }
                if (owner.userId.value != userId) throw OwnerChanged()
                onProgress(1f)
                return AppResult.Success(target)
            }
            onProgress(0f)
            // Network bytes go to the cache first. They become persistent ONLY after the GCM
            // opener has authenticated every chunk AND the final declared plaintext length.
            remote.download(path, CountingSink(files.create(sealedScratch), crypto.sealedFileSize(size, key), onProgress))
            files.open(sealedScratch).use { input ->
                files.create(partial).use { output ->
                    EncryptedFiles.open(crypto, key, input, output, expectedPlaintextBytes = size)
                }
            }
            if (owner.userId.value != userId) throw OwnerChanged()
            if (sealed != null) {
                // FileKit.atomicMove does not create the destination's parents. A first MLS
                // download has no retained-ciphertext directory yet: failing this move used to
                // discard the successfully opened plaintext and leave every photo undownloadable.
                files.createDirectory(MlsRetainedCiphertext.directory(files, crypto, userId, path))
                if (files.exists(sealed)) files.delete(sealed) // replace a short/corrupt retained copy
                files.move(sealedScratch, sealed)
            }
            if (files.exists(target)) files.delete(target) // old short/evicted cache copy
            files.move(partial, target)
            if (owner.userId.value != userId) throw OwnerChanged()
            if (opened != null) {
                requireNotNull(index).retain(userId, opened, source, clock.now().toEpochMicros())
                retainedChanges.update { it + 1 }
            }
            if (owner.userId.value != userId) throw OwnerChanged()
            onProgress(1f)
            return AppResult.Success(target)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                files.delete(partial)
                files.delete(sealedScratch)
                if (owner.userId.value != userId) {
                    files.delete(target)
                    if (sealed != null) files.delete(sealed)
                }
            }
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Downloading MLS media failed" }
            withContext(NonCancellable) {
                files.delete(partial)
                files.delete(sealedScratch)
                if (owner.userId.value != userId) {
                    files.delete(target)
                    if (sealed != null) files.delete(sealed)
                }
            }
            return AppResult.Failure(if (error is OwnerChanged) MediaError.SessionExpired else error.toMediaError())
        } finally {
            withContext(NonCancellable) { files.delete(sealedScratch) }
        }
    }

    private suspend fun record(
        path: String,
        localPath: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
    ) {
        val entity = MediaFileEntity(
            path = path,
            localPath = localPath,
            fileName = fileName,
            kind = kind.name,
            mimeType = mimeType,
            sizeBytes = runCatching { files.size(localPath) }.getOrDefault(0L),
            downloadedAtMicros = clock.now().toEpochMicros(),
            // Saving to the gallery is a separate act the user has to do again for a new copy.
            savedToDevice = false,
        )
        suspendRunCatching { records.upsert(entity) }
            .onFailure { log.e(it) { "Recording the download of $path failed" } }
    }

    private suspend fun readRecord(path: String): MediaFileEntity? =
        suspendRunCatching { records.find(path) }
            .onFailure { log.w(it) { "Looking up the record of $path failed" } }
            .getOrNull()

    private suspend fun forget(path: String) {
        suspendRunCatching { records.delete(path) }
            .onFailure { log.w(it) { "Forgetting $path failed" } }
    }

    private fun directoryFor(path: String): String =
        files.child(files.mediaDirectory(), path.replace('/', '_'))

    private fun lockFor(path: String): Mutex {
        if (path.startsWith(MlsMediaPath.PREFIX)) return mlsLocks.forPath(path)
        locks.value[path]?.let { return it }
        return locks.updateAndGet { current -> if (path in current) current else current + (path to Mutex()) }.getValue(path)
    }

    private fun MediaFileEntity.toStoredFile(): StoredMediaFile {
        val storedKind = MediaFileKind.entries.firstOrNull { it.name == kind } ?: MediaFileKind.Document
        return StoredMediaFile(
            path = path,
            localPath = localPath,
            fileName = fileName,
            kind = storedKind,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            downloadedAtMicros = downloadedAtMicros,
            savedToDevice = savedToDevice,
        )
    }

    private companion object {
        const val PARTIAL_SUFFIX = ".part"
        const val SEALED_SUFFIX = ".sealed"
    }
}

/**
 * Writes through to [delegate] and reports how much of [totalBytes] arrived, so a download can
 * show its progress. When the size is unknown (`null`, or 0 from a message that never measured it)
 * the fraction cannot be known either and `null` is reported: the UI then waits indeterminately
 * instead of showing a percentage it made up.
 */
private class CountingSink(
    private val delegate: RawSink,
    private val totalBytes: Long?,
    private val onProgress: (Float?) -> Unit,
) : RawSink {

    private var written = 0L

    override fun write(source: Buffer, byteCount: Long) {
        delegate.write(source, byteCount)
        written += byteCount
        onProgress(fraction())
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()

    private fun fraction(): Float? {
        val total = totalBytes ?: return null
        if (total <= 0) return null
        return (written.toFloat() / total).coerceIn(0f, 1f)
    }
}
