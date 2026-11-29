@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupSenderKeyDistributor
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmission
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmissionUnavailable
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupMemberKeyPins
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.e2ee.OutboxOpen
import com.metoly.metochat.core.data.e2ee.MessageMetadataProtector
import com.metoly.metochat.core.data.e2ee.OutboxPayloadProtector
import com.metoly.metochat.core.data.e2ee.OutboxStoredPayload
import com.metoly.metochat.core.data.e2ee.ProtectedRecordStore
import com.metoly.metochat.core.data.e2ee.RecordTestVault
import com.metoly.metochat.core.data.e2ee.VaultForTest
import com.metoly.metochat.core.data.e2ee.WrappingKeyVault
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.media.EncryptedFiles
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.media.ScratchFiles
import com.metoly.metochat.core.data.media.VideoDetails
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.paging.REALTIME_REFRESH_DEBOUNCE_MILLIS
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.CONVERSATION
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.ME
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.PEER
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.TARGET
import com.metoly.metochat.core.domain.message.EncryptedPollBallotCodec
import com.metoly.metochat.core.domain.message.PollBallotContext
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
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.media.StorageRejectedException
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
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
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.readByteArray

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
    private val recordVault = RecordTestVault.store()
    private val recordStore = ProtectedRecordStore(WrappingKeyVault(VaultForTest(recordVault), recordVault), CryptoPlatform())
    private val outboxProtector = OutboxPayloadProtector(recordStore)
    private val metadataProtector = MessageMetadataProtector(recordStore)
    private val cryptoPlatform = CryptoPlatform()
    private val deviceKeys = FakeDeviceKeyRemoteDataSource()
    private val network = FakeNetworkMonitor()
    private val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()

    private val timelines: List<MessageTimeline>
        get() = results.mapNotNull { it.getOrNull() }

    private val latest: MessageTimeline get() = timelines.last()

    /** A rejection that is not a network failure, so it is not retried. */
    private val rejected = IllegalStateException("Rejected by the server")

    /**
     * The E2EE manager of the test: a real [CryptoPlatform] over a device key store that is thrown
     * away with the test, and a key directory that is never asked (these tests use plaintext
     * conversations, which the manager leaves alone).
     */
    private fun e2eeManager(scope: CoroutineScope) = E2eeKeyManager(
        crypto = cryptoPlatform,
        deviceKeys = deviceKeys,
        conversationOf = { null },
        metadata = metadata,
        owner = owner,
        applicationScope = scope,
    )

    private fun groupSession(remote: StubGroupRemote) = GroupMessageCipherSession(
        distributor = GroupSenderKeyDistributor(
            crypto = cryptoPlatform,
            remote = remote,
            store = PersistentGroupKeySessionStore(InMemoryCryptoKeyStore()),
            pins = PersistentGroupMemberKeyPins(InMemoryCryptoKeyStore()),
            envelopes = GroupSenderKeyEnvelopeCodec(cryptoPlatform),
            selfUserId = { ME },
        ),
        selfUserId = { ME },
    )

    private suspend fun pinPeer(publicKey: String, verified: Boolean = true) {
        deviceKeys.peerKeys.value = deviceKeys.peerKeys.value + (PEER to publicKey)
        metadata.put(MetadataEntity(E2eeKeyManager.PEER_ACCOUNT_PREFIX + conversationId.value, PEER))
        metadata.put(MetadataEntity(E2eeKeyManager.PEER_KEY_PREFIX + conversationId.value, publicKey))
        // Sign-in assigns the identity to the local data owner before any safety-number check.
        // Without this marker E2eeKeyManager.prepareIdentity() correctly treats the identity as
        // belonging to an unknown account and replaces it, invalidating the fixture's verification.
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        cryptoPlatform.ensureIdentity()
        if (verified) {
            val number = requireNotNull(cryptoPlatform.safetyNumberOf(publicKey))
            cryptoPlatform.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", number), trusted = true)
        }
    }

    /** [scope] is the "application": canceling it is like the app being killed. */
    private fun TestScope.repository(
        scope: CoroutineScope = backgroundScope,
        imageCompressor: ImageCompressor = PassThroughImageCompressor,
        videoTranscoder: VideoTranscoder = NoVideoTranscoder,
        videoInspector: VideoInspector = FakeVideoInspector(),
        groupGate: GroupEncryptionGate? = null,
        groupSession: GroupMessageCipherSession? = null,
        mlsReceiveAdmission: MlsReceiveAdmission =
            if (groupSession == null) MlsReceiveAdmissionUnavailable else object : MlsReceiveAdmission {
                override suspend fun <T> withReadyReceive(operation: suspend () -> T): T? = operation()
            },
        clock: Clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochSeconds(0)
        },
    ): OfflineFirstMessageRepository {
        var nextClientId = 0
        return OfflineFirstMessageRepository(
            remote = remote,
            media = media,
            crypto = cryptoPlatform,
            e2ee = e2eeManager(scope),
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
            outbox = OutboxWriter(outboxDao, owner, outboxProtector, scope),
            metadataProtector = metadataProtector,
            owner = owner,
            network = network,
            applicationScope = scope,
            clock = clock,
            groupGate = groupGate,
            groupSession = groupSession,
            mlsReceiveAdmission = mlsReceiveAdmission,
            newClientId = { "client-${++nextClientId}" },
            cryptoDispatcher = StandardTestDispatcher(testScheduler),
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

    /** A verified QR-era peer: ordinary send tests must not depend on the deleted plaintext path. */
    private suspend fun verifyDirectChat() {
        pinPeer(cryptoPlatform.generateIdentityKeyPair().publicKey)
    }

    /** Test-only opening of this device's sealed self-copy; no plaintext row is manufactured. */
    private fun Message.openedContent(): MessageContent = when (val contentToOpen = content) {
        is MessageContent.Encrypted -> {
            val plaintext = cryptoPlatform.decryptSession(
                EncryptedMessage(contentToOpen.ciphertext, contentToOpen.nonce, contentToOpen.senderKeyId),
                expectedSenderKeys = null,
                expectedSelfCopy = senderId.value == ME,
            )
            when (val opened = SealedContent.open(plaintext, SealedContent.Context(conversationId.value, clientId.value))) {
                is SealedContent.Opened.Content -> opened.content
                is SealedContent.Opened.RawText -> MessageContent.Text(opened.text)
                is SealedContent.Opened.Refused -> error("The sealed test message did not authenticate")
            }
        }
        else -> contentToOpen
    }

    private fun MessageTimeline.texts(): List<String> = messages.map { (it.openedContent() as MessageContent.Text).body }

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
        verifyDirectChat()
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
    fun localWebpStickerIsSealedBeforeStorageUpload() = runTest {
        verifyDirectChat()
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
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertTrue(remote.sentRequests.isEmpty())
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        assertFalse(stickerBytes.contentEquals(media.objects.values.single()))
        assertIs<MessageContent.Sticker>(latest.messages.single().openedContent())
    }

    @Test
    fun messagesAreDeliveredInTheOrderTheyWereSent() = runTest {
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertTrue(stored.attachments.isEmpty())
        assertEquals("application/octet-stream", media.uploadedTypes.single())
        val content = assertIs<MessageContent.Document>(latest.messages.single().openedContent())
        val source = assertIs<MediaSource.Remote>(content.document.source)
        assertEquals(path, source.path)
        assertNotNull(source.key)
        assertEquals("report.pdf", content.document.fileName)
        assertEquals("Q3", content.caption)
        // The user's own file is not touched.
        assertTrue(files.exists("picked/report.pdf"))
    }

    @Test
    fun audioFileIsSentWithItsNameAndLength() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        files.files["picked/song.ogg"] = ByteArray(2_000)
        // Some platforms report Ogg files as `application/ogg`: the stored type comes from the name.
        val audio = LocalFile(uri = "picked/song.ogg", name = "Song.ogg", sizeBytes = 2_000, mimeType = "application/ogg")

        repository.sendMessage(conversationId, MessageDraft.AudioFile(audio, caption = "Listen"))
        runCurrent()

        val path = "$CONVERSATION/$ME/client-1/0.ogg"
        assertEquals(listOf(path), media.uploadedPaths)
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        val stored = remote.stored.single()
        assertEquals(MessageKindDto.AUDIO_FILE, stored.kind)
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertTrue(stored.attachments.isEmpty())
        val content = assertIs<MessageContent.AudioFile>(latest.messages.single().openedContent())
        val source = assertIs<MediaSource.Remote>(content.audio.source)
        assertEquals(path, source.path)
        assertNotNull(source.key)
        assertEquals("Song.ogg", content.audio.fileName)
        assertEquals(AUDIO_DURATION_MILLIS, content.audio.durationMillis)
        assertEquals("Listen", content.caption)
        assertTrue(files.exists("picked/song.ogg"))
    }

    @Test
    fun uploadProgressIsShownWhileSending() = runTest {
        verifyDirectChat()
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
        verifyDirectChat()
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
        assertTrue(stored.isEncrypted)
        assertTrue(stored.attachments.isEmpty())
        val album = assertIs<MessageContent.MultiImage>(latest.messages.single().openedContent())
        assertEquals(listOf("0.jpg", "1.jpg", "2.jpg"), album.images.map {
            (it.source as MediaSource.Remote).path.substringAfterLast('/')
        })
        assertTrue(album.images.all { (it.source as MediaSource.Remote).key != null })
        assertEquals(3, media.uploadedPaths.size)
        assertTrue(files.files.keys.none { it.startsWith(files.outboxRoot()) })
    }

    @Test
    fun anUnverifiedFirstKeyUploadsOnlyEncryptedMediaAndSendsWithoutAComparison() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val key = peer.identityOrNull()!!.publicKey
        pinPeer(key, verified = false)
        val repository = repository()
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/unverified.jpg"] = photo

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/unverified.jpg", "unverified.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        assertTrue(latest.outgoing.isEmpty())
        assertTrue(remote.stored.single().isEncrypted)
        assertNull(remote.stored.single().body)
        assertTrue(remote.stored.single().attachments.isEmpty())
        assertEquals(1, media.uploadedPaths.size)
        assertEquals(TrustDecision.Unknown, cryptoPlatform.trustDevice(
            DeviceFingerprint(UserId(PEER), "", cryptoPlatform.safetyNumberOf(key)!!),
        ), "sending must not mark a first-use key verified")
    }

    @Test
    fun aMissingFirstKeyFailsBeforeAnyUploadAndRequiresAnExplicitRetry() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.DESIGNATED_PREFIX + conversationId.value, PEER))
        val repository = repository()
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/no-key.jpg"] = photo

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/no-key.jpg", "no-key.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.VerificationRequired), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.stored.isEmpty())
        assertEquals(PEER, metadata.get(E2eeKeyManager.DESIGNATED_PREFIX + conversationId.value))

        val key = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to key)
        runCurrent()
        assertTrue(remote.stored.isEmpty(), "a newly published key cannot silently release a failed draft")
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()
        assertTrue(remote.stored.single().isEncrypted)
        assertEquals(1, media.uploadedPaths.size)
    }

    @Test
    fun anUnavailableOutboxPreventsTheEncryptedRpc() = runTest {
        val key = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(key)
        outboxDao.failWrites = true
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("never leave without a durable binding"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(remote.stored.isEmpty())
    }

    @Test
    fun anUnavailableOutboxPreventsAnEncryptedMediaUpload() = runTest {
        val key = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(key)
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
    fun rotationDuringPhotoPreparationPreventsAnyStorageUpload() = runTest {
        val firstKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(firstKey, verified = false)
        val nextKey = CryptoPlatform().ensureIdentity().publicKey
        val repository = repository(imageCompressor = { bytes, _, _, _ ->
            deviceKeys.peerKeys.value = mapOf(PEER to nextKey)
            bytes
        })
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/rotated.jpg"] = photo

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/rotated.jpg", "rotated.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.VerificationRequired), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.stored.isEmpty())
        assertEquals(nextKey, metadata.rows.value[E2eeKeyManager.CHANGED_PREFIX + conversationId.value])
    }

    @Test
    fun aDirectoryRotationBetweenUiRefreshesCannotReceiveTheNextEncryptedSend() = runTest {
        val firstKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(firstKey, verified = false)
        val nextKey = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to nextKey)
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("only after comparing again"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.VerificationRequired), latest.outgoing.single().status)
        assertEquals(nextKey, metadata.rows.value[E2eeKeyManager.CHANGED_PREFIX + conversationId.value])
        assertTrue(remote.stored.isEmpty())

        pinPeer(nextKey) // Models the user's independent comparison and acceptance of the candidate.
        metadata.delete(E2eeKeyManager.CHANGED_PREFIX + conversationId.value)
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()
        assertTrue(remote.stored.single().isEncrypted)
    }

    @Test
    fun anEncryptedEditAndBallotStopAfterTheSafetyNumberIsRejected() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val key = peer.identityOrNull()!!.publicKey
        pinPeer(key)
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Poll("Where?", listOf("Here", "There"), multiple = false))
        runCurrent()
        val poll = latest.messages.single()
        val option = poll.pollOptions().first().id
        assertTrue(remote.stored.single().isEncrypted)
        cryptoPlatform.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", cryptoPlatform.safetyNumberOf(key)!!), false)

        assertEquals(AppResult.Failure(MessageError.VerificationRequired),
            repository.editMessage(poll.id, "changed"))
        assertTrue(remote.editedCiphertexts.isEmpty())
        assertEquals(AppResult.Failure(MessageError.VerificationRequired),
            repository.voteOnPoll(conversationId, poll.id, listOf(option)))
        assertTrue(remote.encryptedBallots.isEmpty())
    }

    @Test
    fun anEncryptedOutboxRetryAfterRestartUsesTheExactPersistedCiphertext() = runTest {
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(peerKey)
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate
        first.sendMessage(conversationId, MessageDraft.Text("same ciphertext after restart"))
        runCurrent()

        val saved = storedDelivery()
        val sealed = assertNotNull(saved.sealedContent, "ciphertext must be durable before the RPC")
        assertEquals(peerKey, saved.encryptedForPeerKey)
        firstRun.cancel()
        runCurrent()
        remote.sendGate = null
        gate.complete(Unit)

        val second = repository()
        observe(second)
        assertEquals(1, remote.stored.size)
        assertEquals(sealed.ciphertext, remote.stored.single().ciphertext)
        assertEquals(sealed.nonce, remote.stored.single().nonce)
        assertEquals(sealed.senderKeyId, remote.stored.single().senderKeyId)
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun aPlaintextDuplicateCannotConfirmAnEncryptedDirectSend() = runTest {
        pinPeer(CryptoPlatform().ensureIdentity().publicKey)
        val repository = repository()
        observe(repository)
        // Simulate a lost response to an earlier, pre-release plaintext attempt with this id.
        remote.stored += MessageDto(
            id = "00000000-0000-0000-0000-000000000001",
            conversationId = CONVERSATION,
            senderId = ME,
            clientId = "client-1",
            body = "old plaintext",
            createdAt = Instant.fromEpochSeconds(1),
        )

        repository.sendMessage(conversationId, MessageDraft.Text("sealed attempt"))
        runCurrent()

        assertEquals(listOf("client-1"), remote.sentClientIds)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        val saved = storedDelivery()
        assertNotNull(saved.sealedContent)
        assertEquals("old plaintext", remote.stored.single().body)

        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()
        assertEquals(listOf("client-1"), remote.sentClientIds, "never retry an incompatible row under the same id")

        // A subsequent page refresh must not hide the warning behind the older plaintext row.
        remote.changes.emit(Unit)
        settleMessageChange()
        assertEquals("old plaintext", (latest.messages.single().content as MessageContent.Text).body)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)

        val restarted = repository()
        observe(restarted)
        assertEquals("old plaintext", (latest.messages.single().content as MessageContent.Text).body)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        assertEquals(listOf("client-1"), remote.sentClientIds, "a failed attempt must not auto-retry after restart")
    }

    @Test
    fun aDifferentEncryptedDuplicateCannotConfirmAnEncryptedDirectSend() = runTest {
        pinPeer(CryptoPlatform().ensureIdentity().publicKey)
        val repository = repository()
        observe(repository)
        remote.stored += MessageDto(
            id = "00000000-0000-0000-0000-000000000001",
            conversationId = CONVERSATION,
            senderId = ME,
            clientId = "client-1",
            ciphertext = "different ciphertext",
            nonce = "different nonce",
            senderKeyId = "different key",
            isEncrypted = true,
            createdAt = Instant.fromEpochSeconds(1),
        )

        repository.sendMessage(conversationId, MessageDraft.Text("sealed attempt"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        assertNotNull(outboxDao.rows.value["client-1"])
        assertEquals(1, remote.sentClientIds.size)
    }

    @Test
    fun anUnknownGroupFlagNeverUploadsPlaintextMediaOrForwardsOnTheServer() = runTest {
        val groupRemote = StubGroupRemote() // A failed RPC or missing group row gives no answer.
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { "group" })
        val repository = repository(groupGate = gate)
        observe(repository)
        files.files["picked/group.jpg"] = ByteArray(128) { it.toByte() }

        assertTrue(repository.requiresSealedSend(conversationId))
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/group.jpg", "group.jpg", 128, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        // A guarded rollout read establishes that the group is unavailable; it never authorizes a
        // Storage upload or a plaintext message RPC. Implementations may retry the state read.
        assertTrue(groupRemote.calls >= 1)
    }

    @Test
    fun anUnknownGroupFlagNeverWritesPlaintextText() = runTest {
        val gate = GroupEncryptionGate(StubGroupRemote(), conversationKind = { "group" })
        val repository = repository(groupGate = gate)
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("keep this off the server"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
    }

    @Test
    fun anUnknownLocalConversationKindCannotAuthorizeAPlaintextMediaUpload() = runTest {
        val groupRemote = StubGroupRemote()
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { null })
        val repository = repository(groupGate = gate)
        observe(repository)
        files.files["picked/unknown.jpg"] = ByteArray(64)

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/unknown.jpg", "unknown.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(0, groupRemote.calls)
    }

    @Test
    fun aKnownDirectChatWithoutVerifiedE2eeDoesNotUsePlaintext() = runTest {
        val groupRemote = StubGroupRemote()
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { "direct" })
        val repository = repository(groupGate = gate)
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("direct chat"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(0, groupRemote.calls)
    }

    @Test
    fun theExactSealedGroupResponseConfirmsAndRemovesTheOutbox() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val ownKey = cryptoPlatform.ensureIdentity().publicKey
        val groupRemote = StubGroupRemote().apply {
            state = GroupEncryptionStateDto(enabled = true, epoch = 1)
            snapshot = listOf(GroupKeySnapshotMemberDto(1, ME, ownKey))
        }
        val repository = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote),
        )
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("sealed group text"))
        runCurrent()

        assertEquals(1, remote.sentGroupRequests.size)
        assertTrue(remote.stored.single().isEncrypted)
        assertNotNull(remote.stored.single().signature)
        assertTrue(latest.outgoing.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun aSealedGroupLocationTransmitsOnlyCiphertextAndOpensOnTheDevice() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val ownKey = cryptoPlatform.ensureIdentity().publicKey
        val groupRemote = StubGroupRemote().apply {
            state = GroupEncryptionStateDto(enabled = true, epoch = 1)
            snapshot = listOf(GroupKeySnapshotMemberDto(1, ME, ownKey))
        }
        val repository = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote),
        )
        observe(repository)
        val location = MessageContent.Location(GeoPoint(41.2867, 36.33), "Meeting place")

        repository.sendMessage(conversationId, MessageDraft.Location(location.point, location.label))
        runCurrent()

        assertEquals(1, remote.sentGroupRequests.size)
        assertEquals(MessageKindDto.LOCATION, remote.sentGroupRequests.single().kind)
        assertTrue(remote.sentRequests.isEmpty())
        val stored = remote.stored.single()
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertNull(stored.latitude)
        assertNull(stored.longitude)
        assertNull(stored.locationLabel)
        assertNotNull(stored.ciphertext)
        assertEquals(location, repository.openGroupContent(stored.toDomain()))
        assertTrue(latest.outgoing.isEmpty())
    }

    @Test
    fun aPlaintextDuplicateCannotConfirmASealedGroupSend() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val ownKey = cryptoPlatform.ensureIdentity().publicKey
        val groupRemote = StubGroupRemote().apply {
            state = GroupEncryptionStateDto(enabled = true, epoch = 1)
            snapshot = listOf(GroupKeySnapshotMemberDto(1, ME, ownKey))
        }
        val repository = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote),
        )
        observe(repository)
        remote.stored += MessageDto(
            id = "00000000-0000-0000-0000-000000000001",
            conversationId = CONVERSATION,
            senderId = ME,
            clientId = "client-1",
            body = "legacy group text",
            createdAt = Instant.fromEpochSeconds(1),
        )

        repository.sendMessage(conversationId, MessageDraft.Text("group ciphertext"))
        runCurrent()

        assertEquals(1, remote.sentGroupRequests.size)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        val saved = storedDelivery()
        assertTrue(saved.sealedGroupIntent)
        assertNotNull(saved.sealedContent)
        assertEquals("legacy group text", remote.stored.single().body)
    }

    @Test
    fun aDisabledGroupCannotUploadPlaintextMediaEvenBeforeItsFlagChanges() = runTest {
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = false, epoch = 1) }
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { "group" })
        val repository = repository(groupGate = gate)
        observe(repository)
        files.files["picked/disabled.jpg"] = ByteArray(64)

        assertTrue(repository.requiresSealedSend(conversationId)) // Disabled groups cannot fall back to plaintext.
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/disabled.jpg", "disabled.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(media.objects.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertNotNull(outboxDao.rows.value["client-1"], "the failed draft remains available for a safe retry")

        // Uploaded stickers use a different preparer branch but must obey the same Storage gate.
        val stickerBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x57, 0x45, 0x42, 0x50)
        files.files["picked/disabled.webp"] = stickerBytes
        repository.sendMessage(conversationId, MessageDraft.UploadedSticker(
            LocalFile("picked/disabled.webp", "disabled.webp", stickerBytes.size.toLong(), "image/webp"),
        ))
        runCurrent()

        assertEquals(2, latest.outgoing.size)
        assertTrue(latest.outgoing.all { it.status == OutgoingMessageStatus.Failed(MessageError.EncryptionFailed) })
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(media.objects.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
    }

    @Test
    fun aDisabledGroupCannotSendPlaintextText() = runTest {
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = false, epoch = 1) }
        val repository = repository(groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }))
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("pre-release group text"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(media.uploadedPaths.isEmpty())
    }

    @Test
    fun aDisabledGroupMediaRetryAfterRolloutAndRestartUploadsOnlyCiphertext() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        cryptoPlatform.ensureIdentity()
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = false, epoch = 1) }
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(
            scope = CoroutineScope(backgroundScope.coroutineContext + firstRun),
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
        )
        observe(first)
        files.files["picked/rollout.jpg"] = ByteArray(96)
        first.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/rollout.jpg", "rollout.jpg", 96, "image/jpeg")),
        ))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        firstRun.cancel()
        runCurrent()

        groupRemote.state = GroupEncryptionStateDto(enabled = true, epoch = 2)
        val second = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote), // Empty membership snapshot refuses the final seal.
        )
        observe(second)
        second.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        assertEquals(1, media.objects.size)
        assertTrue(remote.sentClientIds.isEmpty())
        val attempted = storedDelivery()
        assertTrue(attempted.sealedGroupIntent)
        assertTrue(attempted.mediaKeys.isNotEmpty())
    }

    @Test
    fun aDirectChatWithoutAnE2eePinNeverUploadsPlaintextMediaWithTheGroupGatePresent() = runTest {
        val groupRemote = StubGroupRemote()
        val repository = repository(groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "direct" }))
        observe(repository)
        files.files["picked/direct.jpg"] = ByteArray(64)

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/direct.jpg", "direct.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(0, groupRemote.calls)
    }

    @Test
    fun anEnabledGroupWithoutAGroupCipherNeverUploadsMedia() = runTest {
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = true, epoch = 1) }
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { "group" })
        val repository = repository(groupGate = gate)
        observe(repository)
        files.files["picked/no-cipher.jpg"] = ByteArray(64)

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/no-cipher.jpg", "no-cipher.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
    }

    @Test
    fun aGroupAttemptKeepsItsSealedIntentAcrossRolloutRollbackAndRestart() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        cryptoPlatform.ensureIdentity()
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = true, epoch = 1) }
        val session = groupSession(groupRemote) // Empty membership snapshot refuses the final seal.
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(
            scope = CoroutineScope(backgroundScope.coroutineContext + firstRun),
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = session,
        )
        observe(first)
        files.files["picked/intent.jpg"] = ByteArray(96)
        first.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/intent.jpg", "intent.jpg", 96, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        val stored = requireNotNull(outboxDao.rows.value["client-1"])
        val attempted = storedDelivery()
        assertTrue(attempted.sealedGroupIntent)
        assertTrue(remote.sentClientIds.isEmpty())
        firstRun.cancel()
        runCurrent()

        groupRemote.state = GroupEncryptionStateDto(enabled = false, epoch = 2)
        val second = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = session,
        )
        observe(second)
        second.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        assertTrue(remote.sentClientIds.isEmpty(), "a disabled server flag must not downgrade a persisted sealed attempt")
        assertEquals(1, groupRemote.calls) // The retry needs its durable intent, not a new flag.
    }

    @Test
    fun aPreUpgradeAttemptWithoutPersistedCiphertextCannotBeRetried() = runTest {
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(peerKey)
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate
        first.sendMessage(conversationId, MessageDraft.Text("may already have reached the server"))
        runCurrent()

        val savedEntity = requireNotNull(outboxDao.rows.value["client-1"])
        val attempted = storedDelivery()
        assertNotNull(attempted.sealedContent)
        val resealed = assertNotNull(
            outboxProtector.seal(
                ME,
                "client-1",
                storedPayload().copy(
                    deliveryJson = LocalJson.encodeToString(Delivery.serializer(), attempted.copy(sealedContent = null)),
                ),
            ),
        )
        outboxDao.rows.value = outboxDao.rows.value + ("client-1" to savedEntity.copy(contentJson = resealed))
        firstRun.cancel()
        runCurrent()
        remote.sendGate = null
        gate.complete(Unit)

        val second = repository()
        observe(second)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        val emissions = results.size
        second.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()
        assertEquals(emissions, results.size) // Never show a misleading Sending transition.
        assertEquals(OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
    }

    @Test
    fun aDurablyAttemptedClientIdCannotBeRetargetedToANewVerifiedPeerKeyAfterRestart() = runTest {
        val firstKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(firstKey)
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate
        first.sendMessage(conversationId, MessageDraft.Text("not safe to retarget"))
        runCurrent()
        val attempted = assertNotNull(outboxDao.rows.value["client-1"])
        assertTrue(storedPayload().deliveryJson.contains(firstKey), "recipient binding must be durable before the RPC")
        firstRun.cancel()
        runCurrent()
        gate.complete(Unit)
        remote.sendGate = null

        // The old RPC might have succeeded before the process died. Even with a *verified* new
        // key, the same client id cannot be re-encrypted or sent to a different recipient.
        val nextKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(nextKey)
        val second = repository()
        observe(second)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.KeyChangedDuringSend), latest.outgoing.single().status)
        assertTrue(remote.stored.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(firstKey, storedDelivery().encryptedForPeerKey)
    }

    @Test
    fun aRestoredSenderIdentityCannotReuseAnAttemptedClientId() = runTest {
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        pinPeer(peerKey)
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate
        first.sendMessage(conversationId, MessageDraft.Text("do not replay from another identity"))
        runCurrent()
        val originalSender = cryptoPlatform.identityOrNull()!!.keyId
        val attempted = storedDelivery()
        assertEquals(originalSender, attempted.encryptedSenderKeyId)
        firstRun.cancel()
        runCurrent()
        gate.complete(Unit)
        remote.sendGate = null

        val replacement = CryptoPlatform().also { it.ensureIdentity() }
        cryptoPlatform.importKeyBundle(replacement.exportKeyBundle())
        pinPeer(peerKey) // The new pair is separately verified, but this client id belongs to the old one.
        val second = repository()
        observe(second)
        assertEquals(OutgoingMessageStatus.Failed(MessageError.KeyChangedDuringSend), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
    }

    /**
     * The whole point of ADR 0048 §2.6: in an encrypted chat the photo does not go to Storage as a
     * photo. The object is ciphertext under a neutral type, and the only thing that can open it —
     * the key — travels inside the sealed message, which is verified here by decrypting the sent
     * row as the peer would.
     */
    @Test
    fun aPhotoInAnEncryptedChatIsUploadedAsCiphertextAndOpensWithTheSealedKey() = runTest {
        val peerKeyPair = cryptoPlatform.generateIdentityKeyPair()
        val peer = CryptoPlatform()
        peer.importKeyBundle(
            """{"version":1,"deviceId":"peer-device","publicKey":"${peerKeyPair.publicKey}",""" +
                """"privateKey":"${peerKeyPair.privateKey}","createdAt":"2026-10-26T00:00:00Z"}""",
        )
        // A pinned peer key is what makes a conversation E2EE; no network is involved.
        pinPeer(peerKeyPair.publicKey)

        val repository = repository()
        observe(repository)
        val photo = ByteArray(200) { index -> index.toByte() }
        files.files["picked/1.jpg"] = photo

        repository.sendMessage(
            conversationId,
            MessageDraft.Images(listOf(LocalFile("picked/1.jpg", "1.jpg", photo.size.toLong(), "image/jpeg"))),
        )
        runCurrent()

        // Storage holds something that is not the photo, under a type that names nothing.
        val path = media.uploadedPaths.single()
        assertEquals("application/octet-stream", media.uploadedTypes.single())
        val stored = media.objects.getValue(path)
        assertFalse(stored.contentEquals(photo))
        // One GCM tag per chunk, and nothing else: the size gives away no more than that.
        assertTrue(stored.size >= photo.size + 16)

        // The row the server keeps is ciphertext.
        val sent = remote.stored.single()
        assertTrue(sent.isEncrypted)
        assertNull(sent.body)

        // The peer opens it exactly as the app would, and finds the object plus the key.
        val plaintext = peer.decryptSession(
            EncryptedMessage(
                ciphertext = assertNotNull(sent.ciphertext),
                nonce = assertNotNull(sent.nonce),
                senderKeyId = assertNotNull(sent.senderKeyId),
            ),
            expectedSenderKeys = null,
        )
        val openedContent = assertIs<SealedContent.Opened.Content>(
            SealedContent.open(plaintext, SealedContent.Context(conversationId.value, sent.clientId)),
        )
        val image = assertNotNull(openedContent.content as? MessageContent.Image)
        val source = assertNotNull(image.image.source as? MediaSource.Remote)
        assertEquals(path, source.path)
        val fileKey = assertNotNull(source.key, "the key has to travel inside the sealed content")

        // Only that key opens the stored object, and it yields the original bytes.
        val opened = Buffer()
        EncryptedFiles.open(
            crypto = cryptoPlatform,
            key = fileKey,
            source = Buffer().apply { write(stored) },
            sink = object : RawSink {
                override fun write(source: Buffer, byteCount: Long) = opened.write(source, byteCount)
                override fun flush() = Unit
                override fun close() = Unit
            },
        )
        assertTrue(opened.readByteArray().contentEquals(photo))

        // The ciphertext scratch copy is gone; the picked file stays for the outgoing bubble only
        // until the message is stored, and the work directory is cleaned with it.
        assertTrue(files.files.keys.none { it.startsWith(files.outboxRoot()) })
    }

    /**
     * An edit of a message in an encrypted chat (ADR 0048 §2.3): the server has no body to write
     * into, so the device opens the row, puts the new text in and seals the whole content again —
     * same peer key, so the same two people can read it, and nobody else learns what changed.
     */
    @Test
    fun editingWithAnUnverifiedFirstKeySendsNewCiphertextInsteadOfABody() = runTest {
        val peerKeyPair = cryptoPlatform.generateIdentityKeyPair()
        val peer = CryptoPlatform()
        peer.importKeyBundle(
            """{"version":1,"deviceId":"peer-device","publicKey":"${peerKeyPair.publicKey}",""" +
                """"privateKey":"${peerKeyPair.privateKey}","createdAt":"2026-10-26T00:00:00Z"}""",
        )
        pinPeer(peerKeyPair.publicKey, verified = false)

        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("eski metin"))
        runCurrent()

        val sent = remote.stored.single()
        val before = assertNotNull(sent.ciphertext)

        val result = repository.editMessage(MessageId(sent.id), "yeni metin")
        runCurrent()
        assertTrue(result is AppResult.Success)

        // No body reached the server; a new ciphertext did, and it is not the old one.
        val edited = remote.stored.single()
        assertNull(edited.body)
        val after = assertNotNull(edited.ciphertext)
        assertNotEquals(before, after)
        assertEquals(listOf(after), remote.editedCiphertexts)

        // What the peer opens is the whole content again, with the new text in it.
        val plaintext = peer.decryptSession(
            EncryptedMessage(ciphertext = after, nonce = assertNotNull(edited.nonce), senderKeyId = assertNotNull(edited.senderKeyId)),
            expectedSenderKeys = null,
        )
        val openedContent = assertIs<SealedContent.Opened.Content>(
            SealedContent.open(plaintext, SealedContent.Context(conversationId.value, edited.clientId)),
        )
        assertEquals(MessageContent.Text("yeni metin"), openedContent.content)
    }

    @Test
    fun photosAreReducedToTheQualityChosenForEachOfThem() = runTest {
        verifyDirectChat()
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
        verifyDirectChat()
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
        assertTrue(remote.stored.single().isEncrypted)
        val sealedVideo = assertIs<MessageContent.Video>(latest.messages.single().openedContent())
        assertEquals(path, (sealedVideo.video.source as MediaSource.Remote).path)
        assertNotNull((sealedVideo.video.source as MediaSource.Remote).key)
    }

    @Test
    fun videoWithinItsLevelAndUneditedIsSentAsPicked() = runTest {
        verifyDirectChat()
        val transcoder = FakeVideoTranscoder(files)
        val details = VideoDetails(width = 1280, height = 720, durationMillis = 10_000)
        val repository = repository(videoTranscoder = transcoder, videoInspector = FakeVideoInspector(details))
        observe(repository)
        files.files["picked/clip.mp4"] = ByteArray(1_000)

        repository.sendMessage(conversationId, MessageDraft.Video(LocalFile("picked/clip.mp4", "clip.mp4", 1_000, "video/mp4")))
        runCurrent()

        assertTrue(transcoder.calls.isEmpty())
        assertEquals(listOf("$CONVERSATION/$ME/client-1/0.mp4"), media.uploadedPaths)
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        assertTrue(remote.stored.single().isEncrypted)
    }

    @Test
    fun locationIsSentWithoutUploads() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        runCurrent()

        assertTrue(media.uploadedPaths.isEmpty())
        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), latest.messages.single().openedContent())
        assertNull(remote.stored.single().latitude)
        assertNull(remote.stored.single().longitude)
    }

    @Test
    fun aSealedDirectLocationKeepsCoordinatesOutOfTheRpc() = runTest {
        val peer = CryptoPlatform()
        pinPeer(peer.ensureIdentity().publicKey)
        val repository = repository()
        observe(repository)
        val location = MessageContent.Location(GeoPoint(41.2867, 36.33), "Meeting place")

        repository.sendMessage(conversationId, MessageDraft.Location(location.point, location.label))
        runCurrent()

        assertTrue(remote.sentRequests.isEmpty())
        val stored = remote.stored.single()
        assertEquals(MessageKindDto.LOCATION, stored.kind)
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertNull(stored.latitude)
        assertNull(stored.longitude)
        assertNull(stored.locationLabel)
        val plaintext = peer.decryptSession(
            EncryptedMessage(
                ciphertext = assertNotNull(stored.ciphertext),
                nonce = assertNotNull(stored.nonce),
                senderKeyId = assertNotNull(stored.senderKeyId),
            ),
            expectedSenderKeys = null,
        )
        val opened = assertIs<SealedContent.Opened.Content>(
            SealedContent.open(plaintext, SealedContent.Context(conversationId.value, stored.clientId)),
        )
        assertEquals(location, opened.content)
        assertTrue(latest.outgoing.isEmpty())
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
        verifyDirectChat()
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
        verifyDirectChat()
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
    fun directReplySurvivesAckAndThePeerOpensItsSealedQuote() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        pinPeer(requireNotNull(peer.identityOrNull()).publicKey)
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Lunch?"))
        runCurrent()
        val quoted = latest.messages.single()
        val reply = quoted.copy(content = MessageContent.Text("Lunch?")).toReplyPreview()
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repository.sendMessage(conversationId, MessageDraft.Text("Yes"), replyTo = reply)
        runCurrent()
        assertEquals(reply, latest.outgoing.single().replyTo)

        gate.complete(Unit)
        runCurrent()
        val stored = remote.stored.single { it.clientId == "client-2" }
        assertEquals(reply.messageId.value, remote.sentDirectRequests.last().replyToId)
        assertEquals(reply.messageId.value, stored.replyToId)
        assertEquals(reply, latest.messages.single { it.clientId.value == "client-2" }.replyTo)
        assertTrue(stored.isEncrypted)
        assertNull(stored.body)
        assertTrue(remote.sentRequests.isEmpty())
        // A page from the server carries only the quoted id/kind: no sealed quote text is public.
        val fetched = remote.fetchMessages(CONVERSATION, before = null, limit = 50).first { it.id == stored.id }
        assertNull(fetched.replyTo?.body)

        val plain = peer.decryptSession(
            EncryptedMessage(assertNotNull(stored.ciphertext), assertNotNull(stored.nonce), assertNotNull(stored.senderKeyId)),
            expectedSenderKeys = listOf(requireNotNull(cryptoPlatform.identityOrNull()).publicKey),
        )
        val opened = assertIs<SealedContent.Opened.Content>(
            SealedContent.open(plain, SealedContent.Context(CONVERSATION, stored.clientId)),
        )
        assertEquals(MessageContent.Text("Yes"), opened.content)
        assertEquals(reply, opened.replyTo)

        assertTrue(repository.editMessage(MessageId(stored.id), "Absolutely") is AppResult.Success)
        val edited = remote.stored.single { it.id == stored.id }
        val editedPlain = peer.decryptSession(
            EncryptedMessage(assertNotNull(edited.ciphertext), assertNotNull(edited.nonce), assertNotNull(edited.senderKeyId)),
            expectedSenderKeys = listOf(requireNotNull(cryptoPlatform.identityOrNull()).publicKey),
        )
        val openedEdit = assertIs<SealedContent.Opened.Content>(
            SealedContent.open(editedPlain, SealedContent.Context(CONVERSATION, stored.clientId)),
        )
        assertEquals(MessageContent.Text("Absolutely"), openedEdit.content)
        assertEquals(reply, openedEdit.replyTo)
    }

    @Test
    fun aReplyOutboxResumesWithTheSameTargetAndSealedSnapshotAfterRestart() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        pinPeer(requireNotNull(peer.identityOrNull()).publicKey)
        remote.storeFromPeer("Question?")
        val firstRun = Job(backgroundScope.coroutineContext[Job])
        val first = repository(CoroutineScope(backgroundScope.coroutineContext + firstRun))
        observe(first)
        val reply = latest.messages.single().toReplyPreview()
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        first.sendMessage(conversationId, MessageDraft.Text("Answer"), replyTo = reply)
        runCurrent()
        val saved = storedDelivery()
        assertEquals(reply, saved.replyTo)
        val sealed = assertNotNull(saved.sealedContent)
        firstRun.cancel()
        runCurrent()
        remote.sendGate = null
        gate.complete(Unit)

        val restarted = repository()
        observe(restarted)
        val stored = remote.stored.single { it.senderId == ME }
        assertEquals(sealed.ciphertext, stored.ciphertext)
        assertEquals(reply.messageId.value, remote.sentDirectRequests.single().replyToId)
        assertEquals(reply, latest.messages.single { it.senderId.value == ME }.replyTo)
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun aGroupReplyKeepsItsLinkAndQuoteInsideTheSignedCiphertext() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val ownKey = cryptoPlatform.ensureIdentity().publicKey
        val groupRemote = StubGroupRemote().apply {
            state = GroupEncryptionStateDto(enabled = true, epoch = 1)
            snapshot = listOf(GroupKeySnapshotMemberDto(1, ME, ownKey))
        }
        val repository = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote),
        )
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Question?"))
        runCurrent()
        val quoted = latest.messages.single()
        val question = assertNotNull(repository.openGroupContent(quoted))
        val reply = quoted.copy(content = question).toReplyPreview()

        repository.sendMessage(conversationId, MessageDraft.Text("Answer"), replyTo = reply)
        runCurrent()
        val stored = remote.stored.single { it.clientId == "client-2" }
        assertEquals(reply.messageId.value, remote.sentGroupRequests.last().replyToId)
        assertEquals(reply.messageId.value, stored.replyToId)
        assertTrue(stored.isEncrypted)
        assertNotNull(stored.signature)
        assertNull(stored.body)
        assertEquals(reply, latest.messages.first { it.clientId.value == "client-2" }.replyTo)
        val fetched = remote.fetchMessages(CONVERSATION, before = null, limit = 50).first { it.id == stored.id }
        assertNull(fetched.replyTo?.body)
        val opened = assertNotNull(repository.openGroupMessage(stored.toDomain()))
        assertEquals(MessageContent.Text("Answer"), opened.content)
        assertEquals(reply, opened.replyTo)

        assertTrue(repository.editMessage(MessageId(stored.id), "Updated answer") is AppResult.Success)
        val edited = remote.stored.single { it.id == stored.id }
        val reopened = assertNotNull(repository.openGroupMessage(edited.toDomain()))
        assertEquals(MessageContent.Text("Updated answer"), reopened.content)
        assertEquals(reply, reopened.replyTo)
    }

    @Test
    fun directPollReplyKeepsItsQuoteAfterADeviceRefresh() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Which day?"))
        runCurrent()
        val target = latest.messages.single()
        val quote = target.copy(content = MessageContent.Text("Which day?")).toReplyPreview()

        repository.sendMessage(conversationId, MessageDraft.Poll("Vote", listOf("Monday", "Tuesday"), false), replyTo = quote)
        runCurrent()
        val sent = remote.stored.single { it.clientId == "client-2" }
        assertEquals(quote.messageId.value, sent.replyToId)
        assertIs<MessageContent.Poll>(latest.messages.first { it.id.value == sent.id }.content)
        remote.changes.emit(Unit) // Replace the locally confirmed row with the server's generic quote.
        runCurrent()
        assertEquals(quote, latest.messages.first { it.id.value == sent.id }.replyTo)
    }

    @Test
    fun groupPollReplyKeepsItsQuoteAfterADeviceRefresh() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val ownKey = cryptoPlatform.ensureIdentity().publicKey
        val groupRemote = StubGroupRemote().apply {
            state = GroupEncryptionStateDto(enabled = true, epoch = 1)
            snapshot = listOf(GroupKeySnapshotMemberDto(1, ME, ownKey))
        }
        val repository = repository(
            groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }),
            groupSession = groupSession(groupRemote),
        )
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Which day?"))
        runCurrent()
        val target = latest.messages.single()
        val content = assertNotNull(repository.openGroupContent(target))
        val quote = target.copy(content = content).toReplyPreview()

        repository.sendMessage(conversationId, MessageDraft.Poll("Vote", listOf("Monday", "Tuesday"), false), replyTo = quote)
        runCurrent()
        val sent = remote.stored.single { it.clientId == "client-2" }
        assertEquals(quote.messageId.value, sent.replyToId)
        assertIs<MessageContent.Poll>(latest.messages.first { it.id.value == sent.id }.content)
        remote.changes.emit(Unit)
        runCurrent()
        assertEquals(quote, latest.messages.first { it.id.value == sent.id }.replyTo)
    }

    /**
     * ADR 0084 option A.
     *
     * A message whose exact ciphertext is still in the durable outbox must not be edited:
     * re-sealing would queue a second envelope at the current epoch while the original is
     * still retried, and P04-024 protects precisely the "retry the same bytes" path.
     */
    @Test
    fun editingIsRefusedWhileTheCiphertextIsStillInTheDurableOutbox() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        val sendGate = CompletableDeferred<Unit>()
        remote.sendGate = sendGate

        repository.sendMessage(conversationId, MessageDraft.Text("Original"))
        runCurrent()
        val durableOutboxRow = assertNotNull(outboxDao.rows.value["client-1"], "ciphertext is durable")

        // Model a server-confirmed message whose durable retry record has not yet been cleared.
        // The edit policy must keep blocking until those exact bytes leave the outbox.
        sendGate.complete(Unit)
        runCurrent()
        val stored = latest.messages.single()
        remote.sendGate = null
        outboxDao.upsert(durableOutboxRow)

        val result = repository.editMessage(stored.id, "Changed")
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), result)
        assertEquals(listOf("Original"), latest.texts(), "the durable envelope was not re-sealed")
        assertEquals(setOf("client-1"), outboxDao.rows.value.keys, "the original retry row remains intact")
    }

    @Test
    fun editingIsRefusedWhenTheDurableOutboxRowCannotBeDecoded() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        val sendGate = CompletableDeferred<Unit>()
        remote.sendGate = sendGate
        repository.sendMessage(conversationId, MessageDraft.Text("Original"))
        runCurrent()
        val durable = assertNotNull(outboxDao.rows.value["client-1"])
        sendGate.complete(Unit)
        runCurrent()
        val stored = latest.messages.single()
        remote.sendGate = null
        for (corrupt in listOf(
            durable.copy(contentJson = "sealed1:invalid"),
            durable.copy(contentJson = "not-json", deliveryJson = "not-json"),
        )) {
            outboxDao.upsert(corrupt)
            assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.editMessage(stored.id, "Changed"))
            assertEquals(corrupt, outboxDao.rows.value["client-1"])
            assertEquals(listOf("Original"), latest.texts())
        }
    }

    @Test
    fun editingWorksOnceTheDurableOutboxRowIsGone() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("Original"))
        runCurrent()
        val stored = latest.messages.single()
        assertTrue(outboxDao.rows.value.isEmpty(), "confirmed, nothing left to protect")

        val result = repository.editMessage(stored.id, "Changed")
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(listOf("Changed"), latest.texts())
    }

    fun editingUpdatesTheStoredMessage() = runTest {
        verifyDirectChat()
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
    fun deletingAnEncryptedMessageForEveryoneLeavesAPlaceholder() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        files.files["picked/report.pdf"] = ByteArray(10)
        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/report.pdf", "report.pdf", 10, null)))
        runCurrent()
        val message = latest.messages.single()
        assertTrue(remote.stored.single().isEncrypted)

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
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(id, targetId))
    }

    @Test
    fun legacyServerSideForwardCannotBypassTheQrSendPath() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        watch(repository, targetId)
        val source = latest.messages.single()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(source.id, targetId))
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(remote.stored.none { it.conversationId == TARGET })
        assertEquals(listOf("Look at this"), latest.texts())
    }

    @Test
    fun aRefusedEditKeepsTheStoredMessage() = runTest {
        verifyDirectChat()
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
    fun unverifiedFirstKeyStillSealsPollsAndAuthenticatedBallots() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        cryptoPlatform.ensureIdentity()
        pinPeer(peer.identityOrNull()!!.publicKey, verified = false)
        metadata.put(MetadataEntity(E2eeKeyManager.DESIGNATED_PREFIX + conversationId.value, PEER))
        val repository = repository()
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Poll("Lunch?", listOf("Pizza", "Sushi"), multiple = false))
        runCurrent()

        val stored = remote.stored.single()
        assertTrue(stored.isEncrypted)
        assertEquals(MessageKindDto.POLL, stored.kind)
        assertNull(stored.body)
        assertTrue(remote.sentRequests.isEmpty())
        val poll = latest.messages.single()
        assertEquals("Lunch?", (poll.content as MessageContent.Poll).poll.question)
        assertTrue((poll.content as MessageContent.Poll).poll.votesAvailable)
        val option = poll.pollOptions().first().id
        assertEquals(AppResult.Success(Unit), repository.voteOnPoll(conversationId, poll.id, listOf(option)))
        runCurrent()
        assertTrue(remote.votes.isEmpty())
        assertEquals(listOf(1, 0), latest.messages.single().pollOptions().map { it.votes })
        assertEquals(listOf(true, false), latest.messages.single().pollOptions().map { it.selected })

        val context = PollBallotContext(conversationId.value, poll.id.value, PEER)
        val peerBallot = assertNotNull(EncryptedPollBallotCodec(peer).seal(context, listOf(option), cryptoPlatform.identityOrNull()!!.publicKey))
        remote.encryptedBallots += EncryptedPollBallotDto(poll.id.value, PEER, peerBallot.ciphertext, peerBallot.nonce, peerBallot.senderKeyId)
        remote.changes.emit(Unit)
        settleMessageChange()
        assertEquals(listOf(2, 0), latest.messages.single().pollOptions().map { it.votes })
        assertEquals(AppResult.Success(Unit), repository.voteOnPoll(conversationId, poll.id, emptyList()))
        runCurrent()
        assertEquals(listOf(1, 0), latest.messages.single().pollOptions().map { it.votes })
        assertTrue(latest.messages.single().pollOptions().none { it.selected })

        // A row claiming the peer but sealed by another key cannot be counted.
        val peerIndex = remote.encryptedBallots.indexOfFirst { it.voterId == PEER }
        val realPeerBallot = remote.encryptedBallots[peerIndex]
        remote.encryptedBallots[peerIndex] = realPeerBallot.copy(senderKeyId = cryptoPlatform.identityOrNull()!!.keyId)
        remote.changes.emit(Unit)
        settleMessageChange()
        assertFalse((latest.messages.single().content as MessageContent.Poll).poll.votesAvailable)
        remote.encryptedBallots[peerIndex] = realPeerBallot

        remote.ballotFetchError = rejected
        remote.changes.emit(Unit)
        settleMessageChange()
        assertFalse((latest.messages.single().content as MessageContent.Poll).poll.votesAvailable)
    }

    private fun Message.pollOptions(): List<MessagePollOption> = (content as MessageContent.Poll).poll.options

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
        val stored = remote.storeFromPeer("Ship it")
        val repository = repository()
        observe(repository)
        val gate = CompletableDeferred<Unit>()
        remote.reactionGate = gate

        var outcome: AppResult<Unit, MessageError>? = null
        backgroundScope.launch { outcome = repository.setReaction(MessageId(stored.id), "🔥") }
        runCurrent()

        // Frame 0: visible locally before the network call completes.
        assertEquals(listOf(MessageReaction(UserId(ME), "🔥")), latest.messages.single().reactions)

        // Server rejects: local optimistic reaction rolls back cleanly.
        remote.actionError = rejected
        gate.complete(Unit)
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.Unknown), outcome)
        assertEquals(emptyList(), latest.messages.single().reactions)
    }

    // ---- P01-021 / P01-022: what the work directory does when a send does not finish ----

    /** Every file a send wrote under the outbox root, however it was addressed. */
    private fun scratchPaths(): List<String> = files.files.keys.filter { it.startsWith(files.outboxRoot()) }

    private fun aPickedPhoto(): LocalFile {
        files.files["picked/1.jpg"] = ByteArray(100) { 1 }
        return LocalFile("picked/1.jpg", "1.jpg", 100, "image/jpeg")
    }

    @Test
    fun aFailedMediaSendKeepsItsWorkDirectoryForTheRetry() = runTest {
        verifyDirectChat()
        val repository = repository()
        observe(repository)
        val photo = aPickedPhoto()
        media.uploadError = rejected

        repository.sendMessage(conversationId, MessageDraft.Images(listOf(photo)))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.Unknown), latest.outgoing.single().status)
        assertTrue(
            scratchPaths().isNotEmpty(),
            "a failure a retry can change keeps the sealed copy it will reuse: ${scratchPaths()}",
        )
    }

    @Test
    fun theRetryRemovesTheWorkDirectoryOnceTheSendSucceeds() = runTest {
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        verifyDirectChat()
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
        assertEquals(emptyList(), scratchPaths(), "a failure no retry can fix must not hold the plaintext: ${scratchPaths()}")
    }

    @Test
    fun anOwnerChangeSweepsAWorkDirectoryNobodyClaims() = runTest {
        verifyDirectChat()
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

    private class StubGroupRemote : GroupKeyRemoteDataSource {
        var state: GroupEncryptionStateDto? = null
        var snapshot: List<GroupKeySnapshotMemberDto> = emptyList()
        var calls = 0

        override suspend fun fetchState(groupId: String): GroupEncryptionStateDto? {
            calls++
            return state
        }

        override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> = snapshot
        override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) = Unit
        override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> = emptyList()
    }

    /** The sealed payload of a stored outbox row, opened the way a retry opens it. */
    private suspend fun storedPayload(clientId: String = "client-1"): OutboxStoredPayload {
        val row = requireNotNull(outboxDao.rows.value[clientId]) { "no outbox row for $clientId" }
        val opened = outboxProtector.open(ME, clientId, row.contentJson)
        return (opened as? OutboxOpen.Sealed)?.payload ?: error("the outbox row is not sealed: $opened")
    }

    private suspend fun storedDelivery(clientId: String = "client-1"): Delivery =
        LocalJson.decodeFromString(Delivery.serializer(), storedPayload(clientId).deliveryJson)

    private companion object {
        const val AUDIO_DURATION_MILLIS = 95_000L
    }
}
