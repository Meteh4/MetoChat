@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.media.ScratchFiles
import com.metoly.metochat.core.data.media.VideoDetails
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.CONVERSATION
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.ME
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.PEER
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.TARGET
import com.metoly.metochat.core.data.paging.REALTIME_REFRESH_DEBOUNCE_MILLIS
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.media.StorageRejectedException
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstMessageRepositoryTest {

    private val conversationId = ConversationId(CONVERSATION)
    private val targetId = ConversationId(TARGET)
    private val remote = FakeMessageRemoteDataSource()
    private val media = FakeMediaRemoteDataSource()
    private val files = FakeLocalFileStore()
    private val messageDao = FakeMessageDao()
    private val outboxDao = FakeOutboxDao()
    private val pagingStates = FakePagingStateDao()
    private val metadata = FakeMetadataDao()
    private val owner = FakeLocalDataOwner(ME)
    private val network = FakeNetworkMonitor()
    private val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()

    private val timelines: List<MessageTimeline>
        get() = results.mapNotNull { it.getOrNull() }

    private val latest: MessageTimeline get() = timelines.last()

    /** A rejection that is not a network failure, so it is not retried. */
    private val rejected = IllegalStateException("Rejected by the server")

    /** [scope] is the "application": canceling it is like the app being killed. */
    private fun TestScope.repository(
        scope: CoroutineScope = backgroundScope,
        imageCompressor: ImageCompressor = PassThroughImageCompressor,
        videoTranscoder: VideoTranscoder = NoVideoTranscoder,
        videoInspector: VideoInspector = FakeVideoInspector(),
        clock: Clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochSeconds(0)
        },
    ): OfflineFirstMessageRepository {
        var nextClientId = 0
        return OfflineFirstMessageRepository(
            remote = remote,
            media = media,
            preparer = MessagePreparer(
                files = files,
                imageCompressor = imageCompressor,
                videoInspector = videoInspector,
                audioInspector = { uri -> if (uri.isEmpty()) null else AUDIO_DURATION_MILLIS },
                ioDispatcher = StandardTestDispatcher(testScheduler),
                videoTranscoder = videoTranscoder,
            ),
            files = files,
            messages = messageDao,
            pagingStates = pagingStates,
            metadata = metadata,
            transactions = ImmediateTransactions,
            outbox = OutboxWriter(outboxDao, owner, scope),
            owner = owner,
            network = network,
            applicationScope = scope,
            clock = clock,
            newClientId = { "client-${++nextClientId}" },
        )
    }

    private fun TestScope.observe(repository: OfflineFirstMessageRepository) {
        backgroundScope.launch { repository.observeMessages(conversationId).collect { results += it } }
        runCurrent()
    }

    /** The production pager coalesces realtime bursts into a 200ms quiet window. */
    private fun TestScope.settleMessageChange() {
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS)
        runCurrent()
    }

    /** Watches another conversation of the same user, the way opening a second chat would. */
    private fun TestScope.watch(repository: OfflineFirstMessageRepository, conversationId: ConversationId) {
        backgroundScope.launch { repository.observeMessages(conversationId).collect { } }
        runCurrent()
    }

    private fun MessageTimeline.texts(): List<String> = messages.map { (it.content as MessageContent.Text).body }

    private fun Message.pollOptions(): List<MessagePollOption> = (content as MessageContent.Poll).poll.options

    /** The delivery record of a stored outbox row, decoded the way a resume after restart decodes it. */
    private fun storedDelivery(clientId: String = "client-1"): Delivery {
        val row = requireNotNull(outboxDao.rows.value[clientId]) { "no outbox row for $clientId" }
        return LocalJson.decodeFromString(Delivery.serializer(), row.deliveryJson)
    }

    @Test
    fun initialLoadShowsTheNewestMessages() = runTest {
        remote.storeFromPeer("Hi")
        val repository = repository()

        observe(repository)

        assertTrue(latest.isLoaded)
        assertEquals(listOf("Hi"), latest.texts())
        assertFalse(latest.hasOlderMessages)
    }

    @Test
    fun sentMessageShowsAtOnceAndIsNeverDuplicated() = runTest {
        val repository = repository()
        observe(repository)
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)

        gate.complete(Unit)
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertEquals(listOf(ClientMessageId("client-1")), latest.messages.map { it.clientId })
        timelines.forEach { timeline ->
            val shownTwice = timeline.outgoing.map { it.clientId }.intersect(timeline.messages.map { it.clientId }.toSet())
            assertTrue(shownTwice.isEmpty(), "A message was shown twice: $shownTwice")
        }
    }

    @Test
    fun messagesAreDeliveredInTheOrderTheyWereSent() = runTest {
        val repository = repository()
        observe(repository)
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repeat(3) { index -> repository.sendMessage(conversationId, MessageDraft.Text("Message $index")) }
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("client-1", "client-2", "client-3"), remote.sentClientIds)
        assertEquals(listOf("Message 2", "Message 1", "Message 0"), latest.texts())
    }

    @Test
    fun messageWrittenOfflineIsSentWhenTheConnectionReturns() = runTest {
        val repository = repository()
        observe(repository)
        network.isOnline.value = false
        runCurrent()

        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(setOf("client-1"), outboxDao.rows.value.keys, "Kept for the next app run")

        network.isOnline.value = true
        runCurrent()

        assertEquals(listOf("client-1"), remote.sentClientIds)
        assertTrue(latest.outgoing.isEmpty())
        assertEquals(listOf("Hello"), latest.texts())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun networkFailureIsRetriedInsteadOfFailingTheMessage() = runTest {
        val repository = repository()
        observe(repository)
        remote.sendError = HttpRequestTimeoutException("send_message", 10_000)

        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)

        remote.sendError = null
        advanceTimeBy(retryDelay(0) + 1.seconds)

        assertEquals(listOf("client-1"), remote.sentClientIds)
        assertEquals(listOf("Hello"), latest.texts())
    }

    @Test
    fun unsentMessagesOfAPreviousRunAreResumed() = runTest {
        network.isOnline.value = false
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        first.sendMessage(conversationId, MessageDraft.Text("Written offline"))
        runCurrent()
        assertEquals(1, outboxDao.rows.value.size)
        firstRun.cancel()
        runCurrent()

        // The app is started again (a new repository over the same database) and is online.
        network.isOnline.value = true
        val second = repository()
        observe(second)

        assertEquals(listOf("client-1"), remote.sentClientIds)
        assertEquals(listOf("Written offline"), latest.texts())
        assertTrue(latest.outgoing.isEmpty())
    }

    @Test
    fun failedMessageCanBeRetriedWithoutDuplicates() = runTest {
        val repository = repository()
        observe(repository)
        remote.sendError = rejected

        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)

        remote.sendError = null
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        repository.retryMessage(conversationId, ClientMessageId("client-1")) // Ignored: not failed any more.
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertEquals(1, latest.messages.size)
        assertEquals(listOf("client-1"), remote.sentClientIds)
    }

    @Test
    fun failedMessageCanBeDiscarded() = runTest {
        val repository = repository()
        observe(repository)
        remote.sendError = rejected
        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()

        repository.discardMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertTrue(latest.messages.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun changeSignalRefreshesTheMessages() = runTest {
        val repository = repository()
        observe(repository)

        remote.storeFromPeer("New")
        remote.changes.emit(Unit)
        settleMessageChange()

        assertEquals(listOf("New"), latest.texts())
    }

    @Test
    fun olderMessagesArePagedWithAKeysetCursor() = runTest {
        repeat(120) { remote.storeFromPeer("Message $it") }
        val repository = repository()
        observe(repository)
        assertEquals(OfflineFirstMessageRepository.PAGE_SIZE, latest.messages.size)
        assertTrue(latest.hasOlderMessages)

        assertEquals(AppResult.Success(Unit), repository.loadOlderMessages(conversationId))
        assertEquals(AppResult.Success(Unit), repository.loadOlderMessages(conversationId))
        runCurrent()

        assertEquals(120, latest.messages.size)
        assertEquals(120, latest.messages.map { it.id }.toSet().size)
        assertEquals(latest.messages.sortedByDescending { it.sentAt }, latest.messages)
        assertFalse(latest.hasOlderMessages)
    }

    @Test
    fun failedRefreshIsReportedOnceAndRetried() = runTest {
        remote.storeFromPeer("Hi")
        remote.fetchError = HttpRequestTimeoutException("get_messages", 10_000)
        val repository = repository()

        observe(repository)
        advanceTimeBy(retryDelay(0) + 1.seconds)
        assertEquals(1, results.count { it is AppResult.Failure })
        assertFalse(latest.isLoaded)

        remote.fetchError = null
        advanceTimeBy(retryDelay(1) + 1.seconds)

        assertEquals(AppResult.Failure(MessageError.Network), results.first { it is AppResult.Failure })
        assertTrue(latest.isLoaded)
        assertEquals(1, latest.messages.size)
    }

    @Test
    fun storedMessagesAreShownOffline() = runTest {
        remote.storeFromPeer("Hi")
        val repository = repository()
        val first = backgroundScope.launch { repository.observeMessages(conversationId).collect {} }
        runCurrent()
        first.cancel()
        runCurrent()

        network.isOnline.value = false
        observe(repository)

        assertEquals(listOf("Hi"), timelines.first().texts())
        assertTrue(timelines.first().isLoaded)
        assertTrue(results.none { it is AppResult.Failure }, "Being offline is not an error")
    }

    @Test
    fun reopeningAConversationReplaysItsCachedMessagesBeforeReadingAgain() = runTest {
        remote.storeFromPeer("Hi")
        val repository = repository()
        var cachedMessage: Message? = null
        val firstOpen = backgroundScope.launch {
            repository.observeMessages(conversationId).collect { result ->
                // The pager may emit an empty/offline snapshot before the remote page completes.
                // Cache the *loaded* row, not an intermediate empty emission.
                result.getOrNull()?.takeIf { it.isLoaded }?.messages?.singleOrNull()?.let { cachedMessage = it }
            }
        }
        runCurrent()
        val expected = assertNotNull(cachedMessage, "The first page was not cached before reopening")
        firstOpen.cancel()
        runCurrent()

        val reopened = assertNotNull(repository.observeMessages(conversationId).first().getOrNull())

        // The first emission reuses the previously decoded row: no Room read or refresh stands
        // between opening an already-known chat and showing its messages again.
        assertSame(expected, reopened.messages.single())
        assertTrue(reopened.isLoaded)
        assertEquals(listOf("Hi"), reopened.texts())
    }

    @Test
    fun documentIsUploadedBeforeTheMessageIsStored() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/report.pdf"] = ByteArray(1_000)
        val document = LocalFile(uri = "picked/report.pdf", name = "report.pdf", sizeBytes = 1_000, mimeType = "application/pdf")

        repository.sendMessage(conversationId, MessageDraft.Document(document, caption = "Q3"))
        runCurrent()

        val path = "$CONVERSATION/$ME/client-1/0.pdf"
        assertEquals(listOf(path), media.uploadedPaths)
        val stored = remote.stored.single()
        assertEquals(MessageKindDto.DOCUMENT, stored.kind)
        assertEquals("Q3", stored.body)
        assertEquals(1, stored.attachments.size)
        assertEquals(path, stored.attachments.single().storagePath)
        assertEquals("application/pdf", media.uploadedTypes.single())
        val content = assertIs<MessageContent.Document>(latest.messages.single().content)
        val source = assertIs<MediaSource.Remote>(content.document.source)
        assertEquals(path, source.path)
        assertEquals("report.pdf", content.document.fileName)
        assertEquals("Q3", content.caption)
        // The user's own file is not touched.
        assertTrue(files.exists("picked/report.pdf"))
    }

    @Test
    fun audioFileIsSentWithItsNameAndLength() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/song.ogg"] = ByteArray(2_000)
        // Some platforms report Ogg files as `application/ogg`: the stored type comes from the name.
        val audio = LocalFile(uri = "picked/song.ogg", name = "Song.ogg", sizeBytes = 2_000, mimeType = "application/ogg")

        repository.sendMessage(conversationId, MessageDraft.AudioFile(audio, caption = "Listen"))
        runCurrent()

        val path = "$CONVERSATION/$ME/client-1/0.ogg"
        assertEquals(listOf(path), media.uploadedPaths)
        assertEquals(listOf("application/ogg"), media.uploadedTypes)
        val stored = remote.stored.single()
        assertEquals(MessageKindDto.AUDIO_FILE, stored.kind)
        assertEquals("Listen", stored.body)
        assertEquals(1, stored.attachments.size)
        val content = assertIs<MessageContent.AudioFile>(latest.messages.single().content)
        val source = assertIs<MediaSource.Remote>(content.audio.source)
        assertEquals(path, source.path)
        assertEquals("Song.ogg", content.audio.fileName)
        assertEquals(AUDIO_DURATION_MILLIS, content.audio.durationMillis)
        assertEquals("Listen", content.caption)
        assertTrue(files.exists("picked/song.ogg"))
    }

    @Test
    fun uploadedStickerIsSentWithItsRealMimeType() = runTest {
        val repository = repository()
        observe(repository)
        val stickerBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x57, 0x45, 0x42, 0x50)
        val stickerFile = LocalFile(
            uri = "/local/sticker.webp",
            name = "sticker.webp",
            sizeBytes = stickerBytes.size.toLong(),
            mimeType = "image/webp",
        )
        files.files[stickerFile.uri] = stickerBytes

        repository.sendMessage(conversationId, MessageDraft.UploadedSticker(stickerFile))
        runCurrent()

        val stored = remote.stored.single()
        assertEquals(MessageKindDto.STICKER, stored.kind)
        assertNull(stored.body)
        assertEquals(1, stored.attachments.size)
        assertEquals(listOf("image/webp"), media.uploadedTypes)
        assertTrue(stickerBytes.contentEquals(media.objects.values.single()))
        val sticker = assertIs<MessageContent.Sticker>(latest.messages.single().content)
        assertIs<StickerArt.Uploaded>(sticker.art)
    }

    @Test
    fun uploadProgressIsShownWhileSending() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/report.pdf"] = ByteArray(1_000)
        media.uploadGate = CompletableDeferred()

        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/report.pdf", "report.pdf", 1_000, null)))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Uploading(0.5f), latest.outgoing.single().status)
        media.uploadGate?.complete(Unit)
        runCurrent()
        assertTrue(latest.outgoing.isEmpty())
    }

    @Test
    fun photosAreSentAsAnAlbumAndTheirScratchCopiesRemoved() = runTest {
        val repository = repository()
        observe(repository)
        val photos = (1..3).map { index ->
            files.files["picked/$index.jpg"] = ByteArray(100) { index.toByte() }
            LocalFile("picked/$index.jpg", "$index.jpg", 100, "image/jpeg")
        }

        repository.sendMessage(conversationId, MessageDraft.Images(photos))
        runCurrent()

        val stored = remote.stored.single()
        assertEquals(MessageKindDto.MULTI_IMAGE, stored.kind)
        assertEquals(3, stored.attachments.size)
        val album = assertIs<MessageContent.MultiImage>(latest.messages.single().content)
        assertEquals(listOf("0.jpg", "1.jpg", "2.jpg"), album.images.map {
            (it.source as MediaSource.Remote).path.substringAfterLast('/')
        })
        assertEquals(3, media.uploadedPaths.size)
        assertTrue(files.files.keys.none { it.startsWith(files.outboxRoot()) })
    }

    @Test
    fun anUnavailableOutboxPreventsTheMessageRpc() = runTest {
        outboxDao.failWrites = true
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("must be durable before it goes out"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(remote.stored.isEmpty())
    }

    @Test
    fun anUnavailableOutboxPreventsAMediaUpload() = runTest {
        outboxDao.failWrites = true
        val repository = repository()
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/storage.jpg"] = photo

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/storage.jpg", "storage.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.stored.isEmpty())
    }

    @Test
    fun photosAreReducedToTheQualityChosenForEachOfThem() = runTest {
        val compressions = mutableListOf<Pair<Int, Int>>()
        val repository = repository(
            imageCompressor = { bytes, _, maxDimension, quality ->
                compressions += maxDimension to quality
                bytes
            },
        )
        observe(repository)
        val photos = (1..2).map { index ->
            files.files["picked/$index.jpg"] = ByteArray(100) { index.toByte() }
            LocalFile("picked/$index.jpg", "$index.jpg", 100, "image/jpeg")
        }

        repository.sendMessage(
            conversationId,
            MessageDraft.Images(photos, qualities = mapOf(photos[1].uri to MediaQuality.High)),
        )
        runCurrent()

        assertEquals(
            listOf(MessageLimits.MAX_IMAGE_DIMENSION, MessageLimits.MAX_HD_IMAGE_DIMENSION),
            compressions.map { it.first },
        )
        // The HD copy is also encoded with less loss.
        assertTrue(compressions[1].second > compressions[0].second)
    }

    @Test
    fun videoIsTranscodedAsEditedAndTheCopyIsSent() = runTest {
        val transcoder = FakeVideoTranscoder(files)
        // 4K at 50 Mbit/s: re-encoded for the standard level.
        val details = VideoDetails(width = 3840, height = 2160, durationMillis = 10_000)
        val repository = repository(videoTranscoder = transcoder, videoInspector = FakeVideoInspector(details))
        observe(repository)
        files.files["picked/clip.mov"] = ByteArray(1_000)
        val video = LocalFile("picked/clip.mov", "clip.mov", MessageLimits.MAX_FILE_BYTES + 1, "video/quicktime")
        val edits = VideoEdits(trimStartMillis = 1_000, trimEndMillis = 4_000, muted = true)
        media.uploadGate = CompletableDeferred()

        repository.sendMessage(conversationId, MessageDraft.Video(video, edits = edits))
        runCurrent()

        assertEquals(listOf(Triple("picked/clip.mov", edits, true)), transcoder.calls)
        // The bubble already shows the copy that is sent.
        val content = latest.outgoing.single().content as MessageContent.Video
        assertEquals(500L, content.video.sizeBytes)
        assertEquals("video/mp4", content.video.mimeType)
        media.uploadGate?.complete(Unit)
        runCurrent()
        val path = "$CONVERSATION/$ME/client-1/0.mp4"
        assertEquals(listOf(path), media.uploadedPaths)
        assertEquals(MessageKindDto.VIDEO, remote.stored.single().kind)
        val sentVideo = assertIs<MessageContent.Video>(latest.messages.single().content)
        assertEquals(path, (sentVideo.video.source as MediaSource.Remote).path)
    }

    @Test
    fun videoWithinItsLevelAndUneditedIsSentAsPicked() = runTest {
        val transcoder = FakeVideoTranscoder(files)
        val details = VideoDetails(width = 1280, height = 720, durationMillis = 10_000)
        val repository = repository(videoTranscoder = transcoder, videoInspector = FakeVideoInspector(details))
        observe(repository)
        files.files["picked/clip.mp4"] = ByteArray(1_000)

        repository.sendMessage(conversationId, MessageDraft.Video(LocalFile("picked/clip.mp4", "clip.mp4", 1_000, "video/mp4")))
        runCurrent()

        assertTrue(transcoder.calls.isEmpty())
        assertEquals(listOf("$CONVERSATION/$ME/client-1/0.mp4"), media.uploadedPaths)
        assertEquals(listOf("video/mp4"), media.uploadedTypes)
    }

    @Test
    fun locationIsSentWithoutUploads() = runTest {
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        runCurrent()

        assertTrue(media.uploadedPaths.isEmpty())
        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), latest.messages.single().content)
        assertEquals(41.2867, remote.stored.single().latitude)
        assertEquals(36.33, remote.stored.single().longitude)
        assertEquals("Samsun", remote.stored.single().locationLabel)
        assertEquals(1, remote.sentRequests.size)
    }

    @Test
    fun missingFileFailsTheMessage() = runTest {
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/gone.pdf", "gone.pdf", 10, null)))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.FileUnreadable), latest.outgoing.single().status)
        assertTrue(remote.sentRequests.isEmpty())
    }

    @Test
    fun discardedMediaMessageDeletesItsUploads() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/a.pdf"] = ByteArray(10)
        remote.sendError = rejected
        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/a.pdf", "a.pdf", 10, null)))
        runCurrent()
        assertEquals(1, media.uploadedPaths.size)

        repository.discardMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertEquals(media.uploadedPaths, media.deletedPaths)
        assertTrue(latest.outgoing.isEmpty())
    }

    @Test
    fun retryDoesNotUploadFinishedFilesAgain() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/a.pdf"] = ByteArray(10)
        remote.sendError = rejected
        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/a.pdf", "a.pdf", 10, null)))
        runCurrent()

        remote.sendError = null
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertEquals(1, media.uploadedPaths.size)
        assertEquals(1, latest.messages.size)
    }

    @Test
    fun directReplySurvivesAckAndComesBackFromTheServer() = runTest {
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Lunch?"))
        runCurrent()
        val quoted = latest.messages.single()
        val reply = quoted.toReplyPreview()
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repository.sendMessage(conversationId, MessageDraft.Text("Yes"), replyTo = reply)
        runCurrent()
        assertEquals(reply, latest.outgoing.single().replyTo)

        gate.complete(Unit)
        runCurrent()
        val stored = remote.stored.single { it.clientId == "client-2" }
        assertEquals(reply.messageId.value, remote.sentRequests.last().replyToId)
        assertEquals(reply.messageId.value, stored.replyToId)
        assertEquals("Yes", stored.body)
        assertEquals(reply, latest.messages.single { it.clientId.value == "client-2" }.replyTo)

        // A page from the server carries the quoted text as well.
        val fetched = remote.fetchMessages(CONVERSATION, before = null, limit = 50).first { it.id == stored.id }
        assertEquals("Lunch?", fetched.replyTo?.body)

        assertTrue(repository.editMessage(MessageId(stored.id), "Absolutely") is AppResult.Success)
        assertEquals("Absolutely", remote.stored.single { it.id == stored.id }.body)
        assertEquals(
            MessageContent.Text("Absolutely"),
            latest.messages.single { it.clientId.value == "client-2" }.content,
        )
        assertEquals(reply, latest.messages.single { it.clientId.value == "client-2" }.replyTo)
    }

    @Test
    fun aReplyOutboxResumesWithTheSameTargetAfterRestart() = runTest {
        remote.storeFromPeer("Question?")
        val firstRun = Job(backgroundScope.coroutineContext[Job]) // The app is killed mid-flight.
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        observe(first)
        val reply = latest.messages.single().toReplyPreview()
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        first.sendMessage(conversationId, MessageDraft.Text("Answer"), replyTo = reply)
        runCurrent()
        val saved = storedDelivery()
        assertEquals(reply, saved.replyTo)
        firstRun.cancel()
        runCurrent()
        remote.sendGate = null
        gate.complete(Unit)

        val restarted = repository()
        observe(restarted)
        val stored = remote.stored.single { it.senderId == ME }
        assertEquals("Answer", stored.body)
        assertEquals(reply.messageId.value, remote.sentRequests.single().replyToId)
        assertEquals(reply, latest.messages.single { it.senderId.value == ME }.replyTo)
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun directPollReplyKeepsItsQuoteAfterADeviceRefresh() = runTest {
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Which day?"))
        runCurrent()
        val target = latest.messages.single()
        val quote = target.toReplyPreview()

        repository.sendMessage(conversationId, MessageDraft.Poll("Vote", listOf("Monday", "Tuesday"), false), replyTo = quote)
        runCurrent()
        val sent = remote.stored.single { it.clientId == "client-2" }
        assertEquals(quote.messageId.value, sent.replyToId)
        assertIs<MessageContent.Poll>(latest.messages.first { it.id.value == sent.id }.content)
        remote.changes.emit(Unit)
        runCurrent()
        assertEquals(quote, latest.messages.first { it.id.value == sent.id }.replyTo)
    }

    @Test
    fun groupPollReplyKeepsItsQuoteAfterADeviceRefresh() = runTest {
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Which day?"))
        runCurrent()
        val target = latest.messages.single()
        val quote = target.toReplyPreview()

        repository.sendMessage(conversationId, MessageDraft.Poll("Vote", listOf("Monday", "Tuesday"), false), replyTo = quote)
        runCurrent()
        val sent = remote.stored.single { it.clientId == "client-2" }
        assertEquals(quote.messageId.value, sent.replyToId)
        assertIs<MessageContent.Poll>(latest.messages.first { it.id.value == sent.id }.content)
        remote.changes.emit(Unit)
        runCurrent()
        assertEquals(quote, latest.messages.first { it.id.value == sent.id }.replyTo)
    }

    @Test
    fun editingUpdatesTheStoredMessage() = runTest {
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Helo"))
        runCurrent()
        val id = latest.messages.single().id

        val result = repository.editMessage(id, "Hello")
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("Hello"), latest.texts())
        assertTrue(latest.messages.single().editedAt != null)
    }

    @Test
    fun deletingAMessageForEveryoneLeavesAPlaceholder() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/report.pdf"] = ByteArray(10)
        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/report.pdf", "report.pdf", 10, null)))
        runCurrent()
        val message = latest.messages.single()

        val result = repository.deleteMessageForEveryone(message.id)
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(MessageContent.Deleted, latest.messages.single().content)
        assertNull(remote.stored.single().body)
    }

    @Test
    fun deletingForMeRemovesTheMessagesFromTheDevice() = runTest {
        remote.storeFromPeer("One")
        remote.storeFromPeer("Two")
        val repository = repository()
        observe(repository)
        val one = latest.messages.last().id

        val result = repository.deleteMessagesForMe(listOf(one))
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("Two"), latest.texts())
        assertEquals(listOf(one.value), remote.hiddenIds)
    }

    @Test
    fun reactionsAreStored() = runTest {
        remote.storeFromPeer("Look")
        val repository = repository()
        observe(repository)
        val id = latest.messages.single().id

        repository.setReaction(id, "👍")
        runCurrent()

        assertEquals(listOf(MessageReaction(UserId(ME), "👍")), latest.messages.single().reactions)

        repository.setReaction(id, null)
        runCurrent()

        assertEquals(emptyList(), latest.messages.single().reactions)
    }

    @Test
    fun actionsNeedAConnection() = runTest {
        remote.storeFromPeer("Look")
        val repository = repository()
        observe(repository)
        val id = latest.messages.single().id
        network.isOnline.value = false

        assertEquals(AppResult.Failure(MessageError.Network), repository.setReaction(id, "👍"))
        assertEquals(AppResult.Failure(MessageError.Network), repository.deleteMessagesForMe(listOf(id)))
    }

    @Test
    fun serverSideForwardStoresTheCopy() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        watch(repository, targetId)
        val source = latest.messages.single()

        assertEquals(AppResult.Success(Unit), repository.forwardMessage(source.id, targetId))
        assertEquals(1, remote.forwarded.size)
        assertEquals(1, remote.stored.count { it.conversationId == TARGET })
        assertEquals(listOf("Look at this"), latest.texts())
    }

    @Test
    fun aRefusedEditKeepsTheStoredMessage() = runTest {
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Hello"))
        runCurrent()
        remote.actionError = rejected

        val result = repository.editMessage(latest.messages.single().id, "Changed")
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.Unknown), result)
        assertEquals(listOf("Hello"), latest.texts())
    }

    @Test
    fun voteShowsAtOnceAndGoesToTheServer() = runTest {
        remote.storePollFromPeer("Lunch?", "Pizza", "Sushi")
        val repository = repository()
        observe(repository)
        val poll = latest.messages.single()
        val pizza = poll.pollOptions().first().id

        repository.voteOnPoll(conversationId, poll.id, listOf(pizza))
        runCurrent()

        assertEquals(listOf(poll.id.value to listOf(pizza)), remote.votes)
        val options = latest.messages.single().pollOptions()
        assertEquals(listOf(1, 0), options.map { it.votes })
        assertEquals(listOf(true, false), options.map { it.selected })
    }

    @Test
    fun aRefusedVoteBringsTheStoredPollBack() = runTest {
        remote.storePollFromPeer("Lunch?", "Pizza", "Sushi")
        val repository = repository()
        observe(repository)
        val poll = latest.messages.single()
        remote.actionError = rejected

        val result = repository.voteOnPoll(conversationId, poll.id, listOf(poll.pollOptions().first().id))
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.Unknown), result)
        assertEquals(poll, latest.messages.single())
    }

    @Test
    fun changesOfStoredMessagesAreSyncedAfterARefresh() = runTest {
        val first = remote.storeFromPeer("First")
        val second = remote.storeFromPeer("Second")
        val repository = repository()
        observe(repository)

        // Changed on the server after this device stored them (the newest page still shows the old rows).
        remote.pendingChanges = listOf(
            first.copy(body = "First, edited", editedAt = Instant.fromEpochSeconds(50)),
            remote.storeFromPeer("Not on the device").also { remote.stored.remove(it) },
        )
        remote.pendingRemovedIds = listOf(second.id)
        remote.changes.emit(Unit)
        settleMessageChange()

        assertEquals(listOf("First, edited"), latest.texts())
        assertEquals(1, messageDao.rows.value.size)
        assertTrue(metadata.rows.value.keys.any { it.startsWith(OfflineFirstMessageRepository.CHANGES_CURSOR_PREFIX) })
    }

    @Test
    fun theChangeCursorStepsBackByTheOverlap() = runTest {
        val repository = repository()
        observe(repository)
        val storedCursor = metadata.rows.value.entries.single {
            it.key.startsWith(OfflineFirstMessageRepository.CHANGES_CURSOR_PREFIX)
        }.value

        remote.changes.emit(Unit)
        settleMessageChange()

        assertEquals(Instant.parse(storedCursor) - OfflineFirstMessageRepository.CHANGES_OVERLAP, remote.changesRequests.last())
    }

    @Test
    fun settingReactionsRecordsAccountScopedRecentEmojisAcrossRestarts() = runTest {
        val message = remote.storeFromPeer("Hi")
        val repository = repository()
        observe(repository)
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { repository.observeRecentReactions().collect { seen += it } }
        runCurrent()
        assertEquals(listOf(emptyList()), seen)

        repository.setReaction(MessageId(message.id), "🔥")
        repository.setReaction(MessageId(message.id), "🎉")
        repository.setReaction(MessageId(message.id), "🔥")
        repository.setReaction(MessageId(message.id), null)
        runCurrent()

        assertEquals(listOf("🔥", "🎉"), seen.last())

        // Offline reactions fail before reaching the server and do not record a recent entry.
        network.isOnline.value = false
        assertEquals(AppResult.Failure(MessageError.Network), repository.setReaction(MessageId(message.id), "🚀"))
        assertEquals(listOf("🔥", "🎉"), seen.last())

        // Re-creating the repository reads the persisted order from Room metadata.
        val restarted = repository()
        val restored = mutableListOf<List<String>>()
        backgroundScope.launch { restarted.observeRecentReactions().collect { restored += it } }
        runCurrent()
        assertEquals(listOf("🔥", "🎉"), restored.last())

        // Another signed-in account starts clean and never sees the previous owner's reactions.
        owner.userId.value = null
        runCurrent()
        assertEquals(emptyList(), seen.last())

        owner.userId.value = "another-user"
        runCurrent()
        assertEquals(emptyList(), seen.last())
    }

    @Test
    fun optimisticReactionShowsImmediatelyAndRollsBackWhenServerRejects() = runTest {
        val message = remote.storeFromPeer("Hi")
        val repository = repository()
        observe(repository)

        repository.setReaction(MessageId(message.id), "🔥")
        runCurrent()

        assertEquals(listOf(MessageReaction(UserId(ME), "🔥")), latest.messages.single().reactions)

        remote.actionError = rejected
        val result = repository.setReaction(MessageId(message.id), "🎉")
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.Unknown), result)
        assertEquals(listOf(MessageReaction(UserId(ME), "🔥")), latest.messages.single().reactions)
    }

    private fun scratchPaths(): List<String> = files.files.keys.filter { it.startsWith(files.outboxRoot()) }

    private fun aPickedPhoto(): LocalFile {
        files.files["picked/1.jpg"] = ByteArray(100) { 1 }
        return LocalFile("picked/1.jpg", "1.jpg", 100, "image/jpeg")
    }

    @Test
    fun aFailedMediaSendKeepsItsWorkDirectoryForTheRetry() = runTest {
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        media.uploadError = rejected

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)
        assertTrue(
            scratchPaths().isNotEmpty(),
            "a failure a retry can change keeps the copy it will reuse: ${scratchPaths()}",
        )
    }

    @Test
    fun theRetryRemovesTheWorkDirectoryOnceTheSendSucceeds() = runTest {
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        media.uploadError = rejected

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()
        assertTrue(scratchPaths().isNotEmpty())

        media.uploadError = null
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertEquals(emptyList(), scratchPaths(), "a delivered send leaves nothing under the outbox root")
    }

    @Test
    fun discardingAFailedMediaSendRemovesItsWorkDirectory() = runTest {
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        media.uploadError = rejected

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()
        assertTrue(scratchPaths().isNotEmpty())

        repository.discardMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertEquals(emptyList(), scratchPaths(), "a discarded send leaves nothing under the outbox root")
    }

    @Test
    fun anOwnerSwitchRemovesTheWorkDirectoryOfACancelledSend() = runTest {
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        // The upload never returns, so the send is mid-flight when the owner changes underneath it.
        media.uploadGate = CompletableDeferred()

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()
        assertTrue(scratchPaths().isNotEmpty(), "the send is mid-flight: ${scratchPaths()}")

        owner.userId.value = null
        runCurrent()

        assertEquals(
            emptyList(),
            scratchPaths(),
            "a cancelled send leaves nothing behind for the next owner: ${scratchPaths()}",
        )
    }

    @Test
    fun aPermanentFailureDeletesTheWorkDirectory() = runTest {
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        // Storage refuses the object for a reason no retry changes: the mapper turns this into FileTooLarge, not into the retryable Unknown.
        media.uploadError = StorageRejectedException(StorageRejectedException.Reason.TooLarge, "media/1.jpg")

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()

        assertEquals(
            OutgoingMessageStatus.Failed(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)),
            latest.outgoing.single().status,
        )
        assertEquals(emptyList(), scratchPaths(), "a failure no retry can fix must not hold the copy")
    }

    @Test
    fun anOwnerChangeSweepsAWorkDirectoryNobodyClaims() = runTest {
        // A clock that has moved on: the sweep's window is measured against it, not against a timestamp written into the fake.
        val late = Instant.fromEpochSeconds(30L * 24 * 60 * 60)
        val repository = repository(clock = object : Clock {
            override fun now(): Instant = late
        })
        observe(repository)
        val abandoned = ScratchFiles.directoryFor(files.outboxRoot(), ME, "client-abandoned")
        files.files["$abandoned/photo.jpg"] = ByteArray(10)
        files.modifiedAtMillis["$abandoned/photo.jpg"] = 0

        owner.userId.value = null
        runCurrent()
        owner.userId.value = ME
        runCurrent()

        assertEquals(
            emptyList(),
            files.files.keys.filter { it.startsWith(abandoned) },
            "a work directory nobody claims and nobody touched for a month is swept on the next owner",
        )
    }

    private companion object {
        const val AUDIO_DURATION_MILLIS = 95_000L
    }
}
