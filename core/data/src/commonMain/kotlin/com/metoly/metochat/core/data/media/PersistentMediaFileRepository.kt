@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.CryptoPlatform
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.RawSink

/**
 * [MediaFileRepository] on the device's file system with the `media_files` table as its index.
 *
 * Copies live in the app's private media directory, which the OS does not clear, one directory per
 * Storage path so files of different messages never collide over a name. The table makes the
 * storage list cheap to read; the file system stays the truth — a record whose file is gone is
 * forgotten, and a copy that was never recorded (an interrupted earlier run) is adopted rather
 * than downloaded twice.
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
) : MediaFileRepository {

    private class OwnerChanged : Exception("Media owner changed during download")
    private val log = Logger.withTag("MediaFileRepository")
    private val locks = MutableStateFlow<Map<String, Mutex>>(emptyMap())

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
        if (size < 0 || MlsMediaPath.objectNameOrNull(source.path) == null ||
            !MlsMediaCache.safeExtension(extension)
        ) return@withContext null
        // The same target derivation as an actual download, but no network request and no Room
        // lookup. A file with an altered/truncated local length is not an offline-ready copy.
        val target = runCatching { MlsMediaCache.target(files, crypto, userId, source.path, key, size, extension) }
            .getOrNull() ?: return@withContext null
        val present = runCatching { files.exists(target) && files.size(target) == size }.getOrDefault(false)
        target.takeIf { present && owner.userId.value == userId }
    }

    override fun storedFiles(): Flow<List<StoredMediaFile>> = records
        .observeAll()
        .map { rows -> rows.filter { files.exists(it.localPath) }.map { it.toStoredFile() } }
        .flowOn(ioDispatcher)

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
            (key == null || sizeBytes == null || sizeBytes < 0 ||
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
                // The file's whole directory: its copy and any partial download of it.
                val directory = if (path.startsWith(MlsMediaPath.PREFIX)) {
                    val userId = owner.userId.value ?: return@withLock
                    // A stale screen cannot delete another owner's cache directory.
                    runCatching { MlsMediaCache.directory(files, userId, path) }.getOrNull()
                        ?: return@withLock
                } else directoryFor(path)
                suspendRunCatching { files.delete(directory) }
                    .onFailure { log.w(it) { "Deleting a media copy failed" } }
                if (!path.startsWith(MlsMediaPath.PREFIX)) forget(path)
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
        }
    }

    override suspend fun markSavedToDevice(path: String) {
        if (path.startsWith(MlsMediaPath.PREFIX)) return // No plaintext MLS metadata in Room.
        withContext(ioDispatcher) {
            suspendRunCatching { records.markSavedToDevice(path) }
                .onFailure { log.w(it) { "Recording a gallery save of $path failed" } }
        }
    }

    /**
     * Streams the file into a partial copy, then publishes it as the copy of [path].
     *
     * A sealed object ([key], ADR 0048 §2.6) arrives as ciphertext and is opened while it is
     * written, so the ciphertext copy is thrown away and only the plain file is kept — that is the
     * whole point: what this device stores is readable, what the server stores is not.
     */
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
        val mls = path.startsWith(MlsMediaPath.PREFIX)
        val target = if (mls) MlsMediaCache.target(
            files, crypto, userId, path, requireNotNull(key), requireNotNull(sizeBytes),
            MimeTypes.safeExtension(fileName, fallback = "bin"),
        ) else files.child(directoryFor(path), SafeMediaFileNames.of(fileName))
        if (files.exists(target)) {
            if (owner.userId.value != userId) return AppResult.Failure(MediaError.SessionExpired)
            if (!mls || runCatching { files.size(target) == sizeBytes }.getOrDefault(false)) {
                // MLS copies are cache-only and keyed to the encrypted reference. Never write the
                // original name, type or storage path into a Room media_files row.
                if (!mls) record(path, target, fileName, kind, mimeType)
                onProgress(1f)
                return AppResult.Success(target)
            }
            // An evicted/shortened cache file cannot count as a completed download. Do not
            // report it ready; a fresh ciphertext download must pass GCM and the length check.
            if (suspendRunCatching { files.delete(target) }.isFailure) return AppResult.Failure(MediaError.Unknown)
        }
        val partial = "$target$PARTIAL_SUFFIX"
        val sealedCopy = "$partial$SEALED_SUFFIX"
        return try {
            onProgress(if (sizeBytes == null || sizeBytes <= 0) null else 0f)
            if (key == null) {
                remote.download(path, CountingSink(files.create(partial), sizeBytes, onProgress))
            } else {
                // Progress follows the ciphertext (what actually crosses the network), which is the
                // plaintext size plus one tag per chunk; the plain copy that is kept is the file.
                val sealedSize = sizeBytes?.let { plain -> crypto.sealedFileSize(plain, key) }
                remote.download(path, CountingSink(files.create(sealedCopy), sealedSize, onProgress))
                files.open(sealedCopy).use { source ->
                    files.create(partial).use { sink ->
                        // The size inside the sealed message is what proves the tail arrived: a
                        // stream cut on a chunk boundary opens cleanly but short (ADR 0048 §2.6).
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
            if (!mls) record(path, target, fileName, kind, mimeType)
            onProgress(1f)
            AppResult.Success(target)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { files.delete(partial) }
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Downloading $path failed" }
            withContext(NonCancellable) { files.delete(partial) }
            AppResult.Failure(if (error is OwnerChanged) MediaError.SessionExpired else error.toMediaError())
        } finally {
            if (key != null) withContext(NonCancellable) { files.delete(sealedCopy) }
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
