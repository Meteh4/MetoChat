@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.readByteArray

/**
 * What the image loader is handed for a file of a message.
 *
 * The rule it holds (ADR 0063 §5): a copy this device downloaded on purpose is the one to read —
 * it survives the OS clearing the cache, and for an object the bucket has lost it is the only copy
 * left. Storage is only asked for a file the device does not hold, and when Storage has lost it the
 * answer is a failure the screen can show, not a request that keeps failing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseMediaRepositoryTest {

    private val remote = FakeMediaRemoteDataSource()
    private val files = FakeLocalFileStore()
    private val kept = FakeKeptCopies()
    private val crypto = CryptoPlatform()
    /** The minimum supported chunk size; tests exercise the same key constraints as production. */
    private val sealedChunkSize = 64 * 1024
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(DOWNLOADED_AT_SECONDS)
    }

    private fun TestScope.repository() = SupabaseMediaRepository(
        remote = remote,
        files = files,
        mediaFiles = kept,
        clock = clock,
        crypto = crypto,
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )

    /**
     * The photo the user is looking at. The bucket has lost the object (`NotFound`), which is what
     * a deleted or rolled-back upload looks like, and the device still holds the copy — so the
     * viewer must be handed that copy without a single request to Storage.
     */
    @Test
    fun aSealedPhotoTheDeviceKeptIsReadWithoutAskingStorage() = runTest {
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "the photo on the device".encodeToByteArray()
        val copy = "$MEDIA_DIRECTORY/$SEALED"
        files.files[copy] = plaintext
        kept.copies[SEALED] = copy
        // Storage has nothing at that path any more: any download would fail here.
        remote.objects.clear()

        val result = repository().decryptedCopy(
            MediaSource.Remote(path = SEALED, key = key, sizeBytes = plaintext.size.toLong()),
        )

        val handedToTheLoader = (result as AppResult.Success<String>).data
        assertEquals(copy, handedToTheLoader)
        assertEquals(plaintext.decodeToString(), files.files[handedToTheLoader]?.decodeToString())
        // Nothing was copied into the cache, which the OS may clear.
        assertTrue(files.files.keys.none { it.startsWith(CACHE_DIRECTORY) }, "the cache stayed empty")
    }

    /** The same photo after the user deleted the copy on the device: the failure is the bucket's. */
    @Test
    fun aSealedPhotoTheBucketLostFailsWithNotFound() = runTest {
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        remote.objects.clear()

        val result = repository().decryptedCopy(
            MediaSource.Remote(path = SEALED, key = key, sizeBytes = 6L),
        )

        assertEquals(MediaError.NotFound, (result as AppResult.Failure<MediaError>).error)
        // A failed read leaves nothing behind to be picked up by the next one.
        assertTrue(
            files.files.keys.none { it.startsWith(CACHE_DIRECTORY) },
            "no partial or sealed copy was left behind",
        )
    }

    /** A device that does not hold the file downloads it once and opens it into the cache. */
    @Test
    fun aSealedPhotoTheDeviceDoesNotHoldIsDownloadedAndOpened() = runTest {
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "the photo from the bucket".encodeToByteArray()
        remote.objects[SEALED] = sealForStorage(key, plaintext)

        val result = repository().decryptedCopy(
            MediaSource.Remote(path = SEALED, key = key, sizeBytes = plaintext.size.toLong()),
        )

        val copy = (result as AppResult.Success<String>).data
        assertEquals(plaintext.decodeToString(), files.files[copy]?.decodeToString())
        assertTrue(files.files.keys.none { it.endsWith(".sealed") || it.endsWith(".part") })
    }

    /** The bytes a sealed upload would put in the bucket, produced the way the sender does it. */
    private fun sealForStorage(key: FileKey, plaintext: ByteArray): ByteArray {
        val sealed = Buffer()
        EncryptedFiles.seal(
            crypto = crypto,
            key = key,
            source = Buffer().apply { write(plaintext) },
            sink = object : RawSink {
                override fun write(source: Buffer, byteCount: Long) = sealed.write(source, byteCount)
                override fun flush() = Unit
                override fun close() = Unit
            },
        )
        return sealed.readByteArray()
    }

    private companion object {
        const val SEALED = "conversation/photo-1/0.jpg"
        const val MEDIA_DIRECTORY = "files/media/conversation_photo-1_0.jpg"
        const val CACHE_DIRECTORY = "cache/downloads"
        const val DOWNLOADED_AT_SECONDS = 1_700_000_000L
    }
}

/** The copies this device downloaded on purpose, by Storage path. */
private class FakeKeptCopies : MediaFileRepository {

    val copies = mutableMapOf<String, String>()

    override suspend fun localFileFor(path: String): String? = copies[path]

    override fun storedFiles(): Flow<List<StoredMediaFile>> = flowOf(emptyList())

    override suspend fun ensureDownloaded(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
        sizeBytes: Long?,
        key: FileKey?,
        onProgress: (Float?) -> Unit,
    ): AppResult<String, MediaError> =
        copies[path]?.let { AppResult.Success(it) } ?: AppResult.Failure(MediaError.NotFound)

    override suspend fun delete(path: String) {
        copies.remove(path)
    }

    override suspend fun deleteAll() = copies.clear()

    override suspend fun markSavedToDevice(path: String) = Unit
}
