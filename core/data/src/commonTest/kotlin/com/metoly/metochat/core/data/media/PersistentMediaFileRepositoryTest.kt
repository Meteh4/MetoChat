@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.fake.FakeMediaFileDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.readByteArray

/**
 * The store of the message files a device downloaded and kept. What it promises is what is on
 * disk: a file is fetched once and served from the device afterward, a record of a file that is
 * gone is forgotten, a copy that lost its record is adopted, and a failed download leaves nothing
 * behind.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersistentMediaFileRepositoryTest {

    private val remote = FakeMediaRemoteDataSource()
    private val files = FakeLocalFileStore()
    private val records = FakeMediaFileDao()
    private val crypto = CryptoPlatform()
    private val mlsLocks = MlsMediaLocks()
    /** The minimum supported chunk size; tests exercise the same key constraints as production. */
    private val sealedChunkSize = 64 * 1024
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(DOWNLOADED_AT_SECONDS)
    }

    private fun TestScope.store(owner: FakeLocalDataOwner = FakeLocalDataOwner(OWNER)) = PersistentMediaFileRepository(
        remote = remote,
        files = files,
        records = records,
        clock = clock,
        crypto = crypto,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        owner = owner,
        mlsLocks = mlsLocks,
    )

    @Test
    fun mlsObjectsRequireBothTheKeyAndBoundLengthBeforeTheyCanBeDownloaded() = runTest {
        val store = store()
        val path = "mls/11111111-1111-1111-1111-111111111111/22222222-2222-2222-2222-222222222222/" +
            "33333333-3333-3333-3333-333333333333/0.bin"
        val key = crypto.newFileKey(sealedChunkSize)
        val plaintext = ByteArray(72) { it.toByte() }
        val sealed = Buffer()
        EncryptedFiles.seal(crypto, key, Buffer().apply { write(plaintext) }, sealed)
        remote.objects[path] = sealed.readByteArray()
        assertEquals(AppResult.Failure(MediaError.Unknown),
            store.ensureDownloaded(path, "0.jpg", MediaFileKind.Image, sizeBytes = 72))
        assertEquals(AppResult.Failure(MediaError.Unknown),
            store.ensureDownloaded(path, "0.jpg", MediaFileKind.Image, key = key))
        assertTrue(files.files.isEmpty())
        val downloaded = store.ensureDownloaded(path, "0.jpg", MediaFileKind.Image, sizeBytes = 72, key = key)
        assertTrue(downloaded is AppResult.Success)
        val copy = (downloaded as AppResult.Success).data
        assertTrue(plaintext.contentEquals(files.files[copy]))
        assertTrue(copy.startsWith("cache/downloads/mls-cache/$OWNER/"))
        assertNull(store.localFileFor(path), "A path without its key cannot identify a trusted MLS copy")
        val source = MediaSource.Remote(path, key = key, sizeBytes = 72, fileExtension = "jpg")
        assertEquals(copy, store.cachedMlsCopy(source), "A restarted chat may probe only the exact reference")
        assertNull(store.cachedMlsCopy(source.copy(key = null)))
        assertNull(store.cachedMlsCopy(source.copy(key = crypto.newFileKey(sealedChunkSize))))
        assertNull(store.cachedMlsCopy(source.copy(sizeBytes = 73)))
        assertNull(store.cachedMlsCopy(source.copy(fileExtension = "png")))
        assertNull(store.cachedMlsCopy(source.copy(path = "mls/invalid")))
        assertTrue(records.rows.value.isEmpty(), "Original MLS filename and MIME must not enter Room")
        // A crash/OS truncation must not be adopted as a finished plaintext download, even
        // though its path and authenticated key/length still match the old cache filename.
        files.files[copy] = plaintext.copyOf(10)
        assertNull(store.cachedMlsCopy(source))
        assertEquals(copy, (store.ensureDownloaded(path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 72, key = key) as AppResult.Success).data)
        assertTrue(plaintext.contentEquals(files.files[copy]))
        val imageLoader = SupabaseMediaRepository(remote, files, clock, crypto,
            StandardTestDispatcher(testScheduler), FakeLocalDataOwner(OWNER), mlsLocks)
        files.files[copy] = plaintext.copyOf(8)
        assertEquals(copy, (imageLoader.decryptedCopy(source) as AppResult.Success).data)
        assertTrue(plaintext.contentEquals(files.files[copy]), "The image loader must also reject a short cache hit")
        remote.objects.clear()
        assertEquals(copy, (store.ensureDownloaded(path, "private-name.jpg", MediaFileKind.Image,
            sizeBytes = 72, key = key) as AppResult.Success).data)
        assertEquals(AppResult.Failure(MediaError.NotFound), store.ensureDownloaded(
            path, "0.jpg", MediaFileKind.Image, sizeBytes = 72, key = crypto.newFileKey(sealedChunkSize),
        ), "A changed key cannot reuse the existing plaintext copy")
        assertEquals(AppResult.Failure(MediaError.NotFound), store.ensureDownloaded(
            path, "0.jpg", MediaFileKind.Image, sizeBytes = 73, key = key,
        ), "A changed declared length cannot reuse the existing plaintext copy")
    }

    @Test
    fun mlsCacheCannotBeAdoptedByTheNextOwnerEvenIfLocalCleanupIsDelayed() = runTest {
        val owner = FakeLocalDataOwner(OWNER)
        val store = store(owner)
        val path = "mls/$OWNER/22222222-2222-2222-2222-222222222222/" +
            "33333333-3333-3333-3333-333333333333/0.bin"
        val key = crypto.newFileKey(sealedChunkSize)
        val source = MediaSource.Remote(path, key = key, sizeBytes = 7, fileExtension = "jpg")
        remote.objects[path] = sealForStorage(key, ByteArray(7) { it.toByte() })
        val oldCopy = (store.ensureDownloaded(path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 7, key = key) as AppResult.Success).data
        assertEquals(oldCopy, store.cachedMlsCopy(source))
        owner.userId.value = "44444444-4444-4444-4444-444444444444"
        // Production wipes caches BEFORE publishing an owner. The namespace also prevents a
        // stale reference from adopting an old copy if an alternate owner implementation lags.
        assertNull(store.cachedMlsCopy(source))
        remote.objects.clear()
        assertEquals(AppResult.Failure(MediaError.NotFound), store.ensureDownloaded(
            path, "0.jpg", MediaFileKind.Image, sizeBytes = 7, key = key,
        ))
        assertTrue(oldCopy in files.files, "The test deliberately left the prior owner's cache on disk")
    }

    @Test
    fun aFileIsDownloadedOnceAndThenServedFromTheDevice() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }

        val first = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 4)
        val second = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 4)

        val copy = (first as AppResult.Success).data
        assertEquals(VOICE_COPY, copy)
        assertEquals(copy, (second as AppResult.Success).data)
        assertEquals(4, files.files[copy]?.size)
        // The bucket is empty from here on, so a third answer can only have come from the device.
        remote.objects.clear()
        assertEquals(copy, store.localFileFor(VOICE))
        val third = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 4)
        assertEquals(copy, (third as AppResult.Success).data)
    }

    @Test
    fun progressFollowsTheBytesWhenTheSizeIsKnown() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(8) { it.toByte() }
        remote.downloadChunkSize = 2
        val progress = mutableListOf<Float?>()

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 8) { progress += it }

        assertTrue(result is AppResult.Success)
        assertEquals(listOf<Float?>(0f, 0.25f, 0.5f, 0.75f, 1f, 1f), progress)
    }

    @Test
    fun progressStaysUnknownWhenTheMessageNeverMeasuredTheFile() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }
        val progress = mutableListOf<Float?>()

        store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = null) { progress += it }

        // Nothing is invented: the UI waits indeterminately instead of showing a made-up fraction.
        assertEquals(listOf(null, null, 1f), progress)
    }

    @Test
    fun aRecordOfAFileThatIsGoneIsForgotten() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }
        val copy = (store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio) as AppResult.Success).data

        files.files.remove(copy) // Deleted outside the app, e.g. by a file manager.

        assertNull(store.localFileFor(VOICE))
        assertNull(records.rows.value[VOICE])
    }

    @Test
    fun aCopyThatLostItsRecordIsAdoptedInsteadOfDownloadedAgain() = runTest {
        val store = store()
        files.files[VOICE_COPY] = ByteArray(6) { it.toByte() }
        val progress = mutableListOf<Float?>()

        // The bucket is empty: a second download could only fail, so adopting is the only way in.
        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 6) { progress += it }

        assertEquals(VOICE_COPY, (result as AppResult.Success).data)
        assertEquals(listOf<Float?>(1f), progress)
        val record = records.rows.value[VOICE]
        assertEquals(VOICE_COPY, record?.localPath)
        assertEquals(6L, record?.sizeBytes)
        assertEquals(MediaFileKind.Audio.name, record?.kind)
    }

    @Test
    fun aFailedDownloadLeavesNothingBehind() = runTest {
        val store = store()
        val progress = mutableListOf<Float?>()

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, sizeBytes = 4) { progress += it }

        assertEquals(AppResult.Failure(MediaError.NotFound), result)
        assertEquals(listOf<Float?>(0f), progress)
        assertTrue(files.files.keys.none { it.endsWith(".part") })
        assertNull(records.rows.value[VOICE])
        assertNull(store.localFileFor(VOICE))
    }

    @Test
    fun theStorageListAccountsForWhatIsReallyOnDisk() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }
        remote.objects[CLIP] = ByteArray(10) { it.toByte() }

        store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, mimeType = "audio/mp4", sizeBytes = 4)
        store.ensureDownloaded(CLIP, "clip.mp4", MediaFileKind.Video, mimeType = "video/mp4", sizeBytes = 10)
        store.markSavedToDevice(CLIP)
        files.files.remove(CLIP_COPY) // Gone, so it is not on the list even though it was recorded.

        val stored = store.storedFiles().first()

        assertEquals(listOf(VOICE), stored.map { it.path })
        assertEquals(listOf("voice.m4a"), stored.map { it.fileName })
        assertEquals(listOf(MediaFileKind.Audio), stored.map { it.kind })
        assertEquals(listOf("audio/mp4"), stored.map { it.mimeType })
        assertEquals(listOf(4L), stored.map { it.sizeBytes })
        assertEquals(listOf(DOWNLOADED_AT_MICROS), stored.map { it.downloadedAtMicros })
        assertEquals(listOf(false), stored.map { it.savedToDevice })
        assertEquals(true, records.rows.value[CLIP]?.savedToDevice)
    }

    @Test
    fun deletingOneFileFreesItAndForgetsIt() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }
        store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio)

        store.delete(VOICE)

        assertNull(store.localFileFor(VOICE))
        assertNull(records.rows.value[VOICE])
        assertTrue(files.files.keys.none { it.startsWith(VOICE_DIRECTORY) })
    }

    @Test
    fun aSealedFileIsDownloadedAsCiphertextAndKeptAsPlaintext() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "the bytes nobody else may read".encodeToByteArray()
        // What Storage holds: chunked ciphertext, not the file.
        remote.objects[VOICE] = sealForStorage(key, plaintext)
        remote.downloadChunkSize = 3 // the reader may hand over less than a chunk at a time

        val result = store.ensureDownloaded(
            path = VOICE,
            fileName = "voice.m4a",
            kind = MediaFileKind.Audio,
            // The plain file's size, as the sealed message declares it.
            sizeBytes = plaintext.size.toLong(),
            key = key,
        )

        val copy = (result as AppResult.Success).data
        assertEquals(VOICE_COPY, copy)
        // What the device keeps is the plaintext; the ciphertext copy is gone.
        assertEquals(plaintext.decodeToString(), files.files.getValue(copy).decodeToString())
        assertTrue(files.files.keys.none { it.endsWith(".sealed") })
        assertTrue(files.files.keys.none { it.endsWith(".part") })
        assertEquals(copy, store.localFileFor(VOICE))
    }

    @Test
    fun aSealedFileWithTheWrongKeyLeavesNothingBehind() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val otherKey = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        remote.objects[VOICE] = sealForStorage(key, "hidden".encodeToByteArray())

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, key = otherKey)

        assertTrue(result is AppResult.Failure)
        assertNull(store.localFileFor(VOICE))
        assertTrue(files.files.keys.none { it.endsWith(".sealed") || it.endsWith(".part") })
    }

    /**
     * A sealed object whose tail was cut on a chunk boundary: every chunk that is left authenticates,
     * so only the declared plaintext size can tell that the file is not the one that was sent
     * (review 2026-10-26, F-6).
     */
    @Test
    fun aSealedFileTruncatedOnAChunkBoundaryIsRefused() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = ByteArray(sealedChunkSize * 4) { index -> (index % 251).toByte() } // four full chunks
        val sealed = sealForStorage(key, plaintext)
        val sealedChunk = key.chunkSizeBytes + 16
        // Drop the last chunk: a valid stream of three chunks.
        remote.objects[VOICE] = sealed.copyOfRange(0, sealed.size - sealedChunk)

        val result = store.ensureDownloaded(
            path = VOICE,
            fileName = "voice.m4a",
            kind = MediaFileKind.Audio,
            sizeBytes = plaintext.size.toLong(),
            key = key,
        )

        assertTrue(result is AppResult.Failure)
        assertNull(store.localFileFor(VOICE))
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

    @Test
    fun deletingEverythingFreesTheWholeMediaDirectory() = runTest {
        val store = store()
        remote.objects[VOICE] = ByteArray(4) { it.toByte() }
        remote.objects[CLIP] = ByteArray(10) { it.toByte() }
        store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio)
        store.ensureDownloaded(CLIP, "clip.mp4", MediaFileKind.Video)

        store.deleteAll()

        assertEquals(emptyList(), store.storedFiles().first())
        assertTrue(files.files.keys.none { it.startsWith("files/media") })
        assertNull(store.localFileFor(VOICE))
    }
}

private const val OWNER = "11111111-1111-1111-1111-111111111111"
private const val VOICE = "c/jane/voice.m4a"
private const val CLIP = "c/jane/clip.mp4"
private const val VOICE_DIRECTORY = "files/media/c_jane_voice.m4a"
private const val VOICE_COPY = "$VOICE_DIRECTORY/voice.m4a"
private const val CLIP_COPY = "files/media/c_jane_clip.mp4/clip.mp4"
private const val DOWNLOADED_AT_SECONDS = 1_760_000_000L
private const val MICROS_PER_SECOND = 1_000_000L
private const val DOWNLOADED_AT_MICROS = DOWNLOADED_AT_SECONDS * MICROS_PER_SECOND
