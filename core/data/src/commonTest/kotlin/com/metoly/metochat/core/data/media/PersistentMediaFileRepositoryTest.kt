@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.fake.FakeMediaFileDao
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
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
    /** The minimum supported chunk size; tests exercise the same key constraints as production. */
    private val sealedChunkSize = 64 * 1024
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(DOWNLOADED_AT_SECONDS)
    }

    private fun TestScope.store() = PersistentMediaFileRepository(
        remote = remote,
        files = files,
        records = records,
        clock = clock,
        crypto = crypto,
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )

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

    // ---- P06-012 / P06-021: the manifest is verified before the object is fetched -------------------------------------------------

    @Test
    fun aManifestClaimingAnAbsurdChunkCountIsRefusedBeforeTheDownloadStarts() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "abc".encodeToByteArray()
        val sealedBytes = sealForStorage(key, plaintext)
        remote.objects[VOICE] = sealedBytes
        val manifest = crypto.buildAttachmentManifest(key, VOICE, plaintext.size.toLong(), crypto.sha256Hex(sealedBytes))

        // P06-021: the bound is arithmetic, so the refusal costs no network request, no allocation and no decryption.
        val result = store.ensureDownloaded(
            VOICE, "voice.m4a", MediaFileKind.Audio,
            key = key,
            manifest = manifest.copy(chunkCount = 1_000_000),
        )

        assertTrue(result is AppResult.Failure)
        assertEquals(0, remote.downloadAttempts, "a refused manifest must not reach the network")
        assertTrue(files.files.keys.none { it.endsWith(".sealed") || it.endsWith(".part") })
    }

    @Test
    fun aManifestForAnotherObjectIsRefusedBeforeTheDownloadStarts() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "abc".encodeToByteArray()
        val sealedBytes = sealForStorage(key, plaintext)
        remote.objects[VOICE] = sealedBytes
        // Sealed for a different object: correct in every field, and still not this file's manifest.
        val elsewhere = crypto.buildAttachmentManifest(key, "elsewhere/voice.m4a", plaintext.size.toLong(), crypto.sha256Hex(sealedBytes))

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, key = key, manifest = elsewhere)

        assertTrue(result is AppResult.Failure)
        assertEquals(0, remote.downloadAttempts)
        assertNull(store.localFileFor(VOICE))
    }

    @Test
    fun aSubstitutedObjectIsRefusedByTheDigestAndLeavesNoPlainCopy() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "the real file".encodeToByteArray()
        val sealedBytes = sealForStorage(key, plaintext)
        val manifest = crypto.buildAttachmentManifest(key, VOICE, plaintext.size.toLong(), crypto.sha256Hex(sealedBytes))

        // Same length, different bytes, and sealed under another key — which is what a substituted object
        // really is: somebody else's attachment swapped into this path. It is not sealed under `key` a
        // second time, because a file key seals one object; see the retry test below.
        val otherKey = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        remote.objects[VOICE] = sealForStorage(otherKey, "the fake file".encodeToByteArray())

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, key = key, manifest = manifest)

        assertTrue(result is AppResult.Failure, "a substituted object must not be opened")
        assertEquals(1, remote.downloadAttempts, "the bytes had to be fetched to notice: the digest is over the ciphertext")
        assertNull(store.localFileFor(VOICE))
        assertTrue(files.files.keys.none { it.endsWith(".sealed") || it.endsWith(".part") })
    }

    @Test
    fun aFileKeySealsOnePassAndASecondEncryptionIsRefused() = runTest {
        // Measured, because the sender's upload loop once claimed the opposite in a comment: "sealing on every attempt is free of
        // surprises: the chunk nonces are derived from the key". The derivation is exactly why the second pass is refused — the nonce
        // for chunk 0 is the key's prefix plus the index, so a second pass reuses it.
        //
        // This is what the upload path is built around: a retry reuses the scratch a completed pass left behind, and if a pass was
        // interrupted the key it used is spent, so a fresh one is written to the delivery before sealing. If this ever stops throwing,
        // the reuse is merely wasteful rather than necessary — but nobody should simplify it away without knowing that.
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "one file, one pass".encodeToByteArray()
        val first = sealForStorage(key, plaintext)
        assertTrue(first.isNotEmpty())

        val second = runCatching { sealForStorage(key, plaintext) }
        val failure = second.exceptionOrNull()
        assertTrue(
            failure is CryptoException,
            "a second seal under one key was expected to be refused; it returned ${second.getOrNull()?.size} bytes instead",
        )
    }

    @Test
    fun aMatchingManifestDownloadsAndKeepsThePlaintext() = runTest {
        val store = store()
        val key = crypto.newFileKey(chunkSizeBytes = sealedChunkSize)
        val plaintext = "nothing to see here".encodeToByteArray()
        val sealedBytes = sealForStorage(key, plaintext)
        remote.objects[VOICE] = sealedBytes
        val manifest = crypto.buildAttachmentManifest(key, VOICE, plaintext.size.toLong(), crypto.sha256Hex(sealedBytes))

        val result = store.ensureDownloaded(VOICE, "voice.m4a", MediaFileKind.Audio, key = key, manifest = manifest)

        val copy = (result as AppResult.Success).data
        assertEquals(plaintext.decodeToString(), files.files.getValue(copy).decodeToString())
        assertEquals(1, remote.downloadAttempts)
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
    fun freeingTheSpaceAlsoRemovesTheDecryptedCopiesLeftInTheCache() = runTest {
        // P06-017: an image loader draws a sealed photo through a decrypted copy in the cache, and nothing in the media
        // store's records names it. Before this, "free the space" freed every copy except the protected ones it had rendered.
        val store = store()
        val cached = files.write(files.downloadsDirectory(), "sealed-photo.png", ByteArray(4) { it.toByte() })
        assertTrue(files.files.containsKey(cached), "the fixture has to put something in the cache first")

        store.deleteAll()

        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "a decrypted copy is cache, not a copy the app promises to keep",
        )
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

private const val VOICE = "c/jane/voice.m4a"
private const val CLIP = "c/jane/clip.mp4"
private const val VOICE_DIRECTORY = "files/media/c_jane_voice.m4a"
private const val VOICE_COPY = "$VOICE_DIRECTORY/voice.m4a"
private const val CLIP_COPY = "files/media/c_jane_clip.mp4/clip.mp4"
private const val DOWNLOADED_AT_SECONDS = 1_760_000_000L
private const val MICROS_PER_SECOND = 1_000_000L
private const val DOWNLOADED_AT_MICROS = DOWNLOADED_AT_SECONDS * MICROS_PER_SECOND
