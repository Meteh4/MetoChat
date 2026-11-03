@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.MlsMediaReferences
import com.metoly.metochat.core.data.e2ee.MlsOpenedApplicationMessage
import com.metoly.metochat.core.data.e2ee.MlsProtectedMediaIndex
import com.metoly.metochat.core.data.e2ee.MlsRetainedMediaRow
import com.metoly.metochat.core.data.e2ee.toMessage
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMediaFileDao
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** Fakes model the native API; these tests are NOT an OpenMLS/SQLCipher binary test. */
@OptIn(ExperimentalCoroutinesApi::class)
class MlsRetainedMediaTest {
    private val crypto = CryptoPlatform()
    private val files = FakeLocalFileStore()
    private val remote = FakeMediaRemoteDataSource()
    private val records = FakeMediaFileDao()
    private val owner = FakeLocalDataOwner(OWNER)
    private val locks = MlsMediaLocks()
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(1_750_000_000)
    }
    private val source = MediaSource.Remote(
        "mls/$CONVERSATION/$SENDER/$CLIENT/0.bin", crypto.newFileKey(64 * 1024), 71, "jpg",
    )
    private val plaintext = ByteArray(71) { (it + 1).toByte() }
    private val opened = MlsOpenedApplicationMessage(
        messageId = MESSAGE, conversationId = CONVERSATION, clientId = CLIENT,
        senderId = SENDER, senderDeviceId = "sender-device-01", groupId = "local-pinned-group",
        epoch = 1, createdAt = clock.now(), content = SealedContent.encodeMls(
            MessageContent.Image(ImageAttachment(source, sizeBytes = 71, mimeType = "image/jpeg")),
            SealedContent.Context(CONVERSATION, CLIENT),
        ),
    )
    private val index = FakeProtectedMediaIndex(opened)

    private fun TestScope.store(
        fileStore: LocalFileStore = files,
        protectedIndex: MlsProtectedMediaIndex = index,
    ): PersistentMediaFileRepository = PersistentMediaFileRepository(
        remote, fileStore, records, clock, crypto, StandardTestDispatcher(testScheduler), owner, locks, protectedIndex,
    )

    /** FileKit's atomic move requires the destination directory; the ordinary fake does not. */
    private fun strictRetainedDirectoryFiles(): LocalFileStore = object : LocalFileStore by files {
        private val created = mutableSetOf<String>()

        override fun createDirectory(path: String) {
            files.createDirectory(path)
            created += path
        }

        override suspend fun move(from: String, to: String) {
            if (to.startsWith("${files.mediaDirectory()}/mls-sealed/")) {
                check(to.substringBeforeLast('/') in created) {
                    "Atomic move cannot create a missing retained-ciphertext directory"
                }
            }
            files.move(from, to)
        }
    }

    private fun prepareRemote() {
        val sealed = Buffer()
        EncryptedFiles.seal(crypto, requireNotNull(source.key), Buffer().apply { write(plaintext) }, sealed)
        remote.objects[source.path] = sealed.readByteArray()
    }

    @Test
    fun nativeIndexSourceUsesTheExactMlsEnvelopeSerialization() {
        val json = Json { encodeDefaults = true }
        val inner = json.parseToJsonElement(opened.content.decodeToString(startIndex = 1))
            .jsonObject.getValue("content").jsonObject.getValue("image").jsonObject.getValue("source")
        assertEquals(json.encodeToJsonElement(MediaSource.serializer(), source), inner)
        assertNull(MlsMediaReferences.forSource(opened, source.copy(key = crypto.newFileKey(64 * 1024))))
        assertNull(MlsMediaReferences.forSource(opened, source.copy(sizeBytes = 72)))
        assertNull(MlsMediaReferences.forSource(opened, source.copy(fileExtension = "png")))
        assertNull(MlsMediaReferences.forPath(opened, "mls/$CONVERSATION/$SENDER/$CLIENT/1.bin"))
    }

    @Test
    fun firstConfirmedDownloadOpensAndRetainsEachMlsMediaKindWithoutExposingMetadata() = runTest {
        // The real UI supplies a friendly name ending in .bin for MLS Storage objects. The
        // use case must select the encrypted reference's extension, and FileKit must be able to
        // move the authenticated ciphertext into a previously nonexistent persistent directory.
        for ((position, extension) in listOf("jpg", "mp4", "m4a", "pdf", "mp3", "webp").withIndex()) {
            val media = source.copy(path = source.path.replace("/0.bin", "/$position.bin"),
                key = crypto.newFileKey(64 * 1024), fileExtension = extension)
            val poster = if (extension == "mp4") media.copy(
                path = media.path.replace("/1.bin", "/6.bin"),
                key = crypto.newFileKey(64 * 1024), fileExtension = "jpg",
            ) else null
            val content: MessageContent = when (extension) {
                "jpg" -> MessageContent.Image(ImageAttachment(media, sizeBytes = 71, mimeType = "image/jpeg"))
                "mp4" -> MessageContent.Video(VideoAttachment(media, thumbnail = poster,
                    sizeBytes = 71, mimeType = "video/mp4", thumbnailSizeBytes = 71))
                "m4a" -> MessageContent.Audio(AudioAttachment(media, durationMillis = 1000,
                    sizeBytes = 71, mimeType = "audio/mp4"))
                "pdf" -> MessageContent.Document(DocumentAttachment(media, "report.pdf",
                    sizeBytes = 71, mimeType = "application/pdf"))
                "mp3" -> MessageContent.AudioFile(AudioFileAttachment(media, "song.mp3",
                    sizeBytes = 71, mimeType = "audio/mpeg"))
                "webp" -> MessageContent.Sticker(StickerArt.Uploaded(ImageAttachment(media,
                    sizeBytes = 71, mimeType = "image/webp")))
                else -> error("Unrecognized media test case")
            }
            val message = opened.copy(content = SealedContent.encodeMls(content,
                SealedContent.Context(CONVERSATION, CLIENT)))
            assertEquals(content, message.toMessage(CONVERSATION).content)
            val mediaStore = store(strictRetainedDirectoryFiles(), FakeProtectedMediaIndex(message))
            val download = DownloadMediaUseCase(mediaStore)
            for (attachment in listOfNotNull(media, poster)) {
                val sealedBytes = Buffer()
                EncryptedFiles.seal(crypto, requireNotNull(attachment.key),
                    Buffer().apply { write(plaintext) }, sealedBytes)
                remote.objects[attachment.path] = sealedBytes.readByteArray()
                val kind = when {
                    attachment == poster -> MediaFileKind.Image
                    extension == "mp4" -> MediaFileKind.Video
                    extension in listOf("m4a", "mp3") -> MediaFileKind.Audio
                    extension == "pdf" -> MediaFileKind.Document
                    else -> MediaFileKind.Image
                }
                val result = download(attachment, "MetoChat-20261103-161351.bin", kind)
                val copy = (result as AppResult.Success).data
                val localExtension = requireNotNull(attachment.fileExtension)
                assertTrue(copy.endsWith("/${attachment.path.substringAfterLast('/').substringBefore('.')}.${localExtension}"))
                assertTrue(plaintext.contentEquals(files.files[copy]))
                val sealed = MlsRetainedCiphertext.target(files, crypto, OWNER, attachment.path,
                    requireNotNull(attachment.key), 71)
                assertTrue(files.files[sealed]!!.contentEquals(remote.objects[attachment.path]))
                assertEquals(copy, mediaStore.cachedMlsCopy(attachment))
            }
            assertTrue(records.rows.value.isEmpty(), "MLS media cannot write private names or keys to Room")
        }
    }

    @Test
    fun completedAttachmentKeepsOnlyCiphertextAndProtectedIndexAndRestoresOffline() = runTest {
        prepareRemote()
        val store = store()
        val copy = (store.ensureDownloaded(source.path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 71, key = source.key) as AppResult.Success).data
        assertTrue(plaintext.contentEquals(files.files[copy]))
        val sealed = MlsRetainedCiphertext.target(files, crypto, OWNER, source.path, requireNotNull(source.key), 71)
        assertTrue(sealed.startsWith("files/media/mls-sealed/"))
        assertFalse(sealed.contains(OWNER) || sealed.contains(CONVERSATION) || sealed.contains(SENDER),
            "Backed-up ciphertext names must not expose routing IDs or user filenames")
        assertTrue(files.files[sealed]!!.contentEquals(remote.objects[source.path]))
        assertFalse(files.files[sealed]!!.contentEquals(plaintext))
        assertTrue(records.rows.value.isEmpty(), "MLS names, MIME and keys never enter Room")
        val listed = store.storedFiles().first().single()
        assertEquals("image-0.jpg", listed.fileName)
        assertEquals("image/jpeg", listed.mimeType)
        assertEquals(remote.objects[source.path]!!.size.toLong(), listed.sizeBytes)
        assertEquals(false, listed.savedToDevice)
        store.markSavedToDevice(source.path)
        assertTrue(store.storedFiles().first().single().savedToDevice)
        assertNull(store.localFileFor(source.path), "path-only lookup cannot authorize an MLS key")

        // An OS cache eviction must not turn an explicitly retained, authenticated file into a
        // network request. The plaintext exists ONLY in the ephemeral cache after re-opening.
        files.files.remove(copy)
        remote.objects.clear()
        assertEquals(copy, store.cachedMlsCopy(source))
        assertTrue(plaintext.contentEquals(files.files[copy]))
        files.files.remove(copy)
        val imageLoader = SupabaseMediaRepository(remote, files, clock, crypto,
            StandardTestDispatcher(testScheduler), owner, locks)
        assertEquals(copy, (imageLoader.decryptedCopy(source) as AppResult.Success).data)
        assertTrue(plaintext.contentEquals(files.files[copy]))
        assertNull(store.cachedMlsCopy(source.copy(key = crypto.newFileKey(64 * 1024))))
        assertNull(store.cachedMlsCopy(source.copy(sizeBytes = 72)))
        assertNull(store.cachedMlsCopy(source.copy(fileExtension = "png")))
        store.delete(source.path)
        assertEquals(emptyList(), store.storedFiles().first())
        assertFalse(files.exists(sealed))
        assertFalse(files.exists(copy))
    }

    @Test
    fun incompleteNativeMessageCannotBecomeAStoredFileAndNativeFailureStopsDownload() = runTest {
        prepareRemote()
        val store = store()
        index.confirmed = false
        val cached = (store.ensureDownloaded(source.path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 71, key = source.key) as AppResult.Success).data
        assertTrue(files.exists(cached))
        assertTrue(store.storedFiles().first().isEmpty())
        assertTrue(files.files.keys.none { it.startsWith("files/media/mls-sealed") })
        assertTrue(index.rows.isEmpty())
        // Confirmation after the first cache-only preview requires the sealed Storage object
        // before the app may claim a durable download in its global protected list.
        index.confirmed = true
        remote.objects.clear()
        assertEquals(AppResult.Failure(MediaError.NotFound), store.ensureDownloaded(
            source.path, "0.jpg", MediaFileKind.Image, sizeBytes = 71, key = source.key,
        ))
        assertTrue(store.storedFiles().first().isEmpty())
        index.failure = true
        assertEquals(AppResult.Failure(MediaError.Unknown), store.ensureDownloaded(
            source.path, "0.jpg", MediaFileKind.Image, sizeBytes = 71, key = source.key,
        ))
        assertTrue(index.rows.isEmpty())
    }

    @Test
    fun corruptedSealedCopyIsNotReopenedOrListedAndOwnerSwitchCannotAdoptIt() = runTest {
        prepareRemote()
        val store = store()
        val copy = (store.ensureDownloaded(source.path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 71, key = source.key) as AppResult.Success).data
        val sealed = MlsRetainedCiphertext.target(files, crypto, OWNER, source.path, requireNotNull(source.key), 71)
        files.files.remove(copy)
        files.files[sealed] = files.files[sealed]!!.copyOfRange(0, 8)
        assertNull(store.cachedMlsCopy(source))
        assertTrue(store.storedFiles().first().isEmpty())
        owner.userId.value = OTHER
        assertNull(store.cachedMlsCopy(source))
        assertTrue(store.storedFiles().first().isEmpty())
        assertTrue(index.rows.isNotEmpty(), "this test deliberately leaves the old native index until sign-out erasure")
    }

    @Test
    fun equalLengthCiphertextTamperFailsGcmAndNeverReturnsAPlaintextPath() = runTest {
        prepareRemote()
        val store = store()
        val copy = (store.ensureDownloaded(source.path, "0.jpg", MediaFileKind.Image,
            sizeBytes = 71, key = source.key) as AppResult.Success).data
        val sealed = MlsRetainedCiphertext.target(files, crypto, OWNER, source.path, requireNotNull(source.key), 71)
        files.files.remove(copy)
        files.files[sealed] = files.files[sealed]!!.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        assertNull(store.cachedMlsCopy(source))
        assertFalse(files.exists(copy))
        assertFalse(files.exists(sealed))
        assertTrue(store.storedFiles().first().isEmpty())
    }

    @Test
    fun deleteAllRemovesBothStoresWithoutWritingMlsMetadataToRoom() = runTest {
        prepareRemote()
        val store = store()
        store.ensureDownloaded(source.path, "0.jpg", MediaFileKind.Image, sizeBytes = 71, key = source.key)
        store.deleteAll()
        assertTrue(index.rows.isEmpty())
        assertTrue(records.rows.value.isEmpty())
        assertTrue(files.files.keys.none { it.startsWith("files/media") || it.startsWith("cache/downloads/mls-cache") })
    }

    private class FakeProtectedMediaIndex(private val message: MlsOpenedApplicationMessage) : MlsProtectedMediaIndex {
        var confirmed = true
        var failure = false
        val rows = mutableMapOf<String, MlsRetainedMediaRow>()

        override suspend fun mediaForClient(ownerId: String, conversationId: String, clientId: String): MlsOpenedApplicationMessage? {
            if (failure) error("Native media unavailable")
            return message.takeIf { confirmed && ownerId == OWNER && it.conversationId == conversationId && it.clientId == clientId }
        }

        override suspend fun authenticatedRecord(ownerId: String, conversationId: String, messageId: String): MlsOpenedApplicationMessage? =
            message.takeIf { confirmed && ownerId == OWNER && it.conversationId == conversationId && it.messageId == messageId }

        override suspend fun retain(ownerId: String, message: MlsOpenedApplicationMessage,
                                    source: MediaSource.Remote, timeMicros: Long) {
            check(ownerId == OWNER && confirmed && timeMicros > 0 &&
                MlsMediaReferences.forSource(message, source) != null)
            if (source.path !in rows) rows[source.path] = MlsRetainedMediaRow(source.path, message.conversationId,
                message.messageId, timeMicros, false)
        }

        override suspend fun page(ownerId: String, before: MlsRetainedMediaRow?, limit: Int): List<MlsRetainedMediaRow> =
            if (ownerId != OWNER) emptyList() else rows.values.sortedWith(
                compareByDescending<MlsRetainedMediaRow> { it.downloadedAtMicros }.thenByDescending { it.path },
            ).filter { before == null || it.downloadedAtMicros < before.downloadedAtMicros ||
                it.downloadedAtMicros == before.downloadedAtMicros && it.path < before.path }.take(limit)

        override suspend fun forget(ownerId: String, path: String) { if (ownerId == OWNER) rows.remove(path) }
        override suspend fun forgetAll(ownerId: String) { if (ownerId == OWNER) rows.clear() }
        override suspend fun markSaved(ownerId: String, path: String) {
            check(ownerId == OWNER)
            rows[path] = requireNotNull(rows[path]).copy(savedToDevice = true)
        }
    }

    private companion object {
        const val OWNER = "11111111-1111-1111-1111-111111111111"
        const val OTHER = "99999999-9999-9999-9999-999999999999"
        const val CONVERSATION = "22222222-2222-2222-2222-222222222222"
        const val SENDER = "33333333-3333-3333-3333-333333333333"
        const val CLIENT = "44444444-4444-4444-4444-444444444444"
        const val MESSAGE = "55555555-5555-5555-5555-555555555555"
    }
}
