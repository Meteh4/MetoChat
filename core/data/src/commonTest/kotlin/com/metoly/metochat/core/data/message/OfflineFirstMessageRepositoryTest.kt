@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.MlsApplicationDelivery
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsNativeIdentityCode
import com.metoly.metochat.core.data.e2ee.MlsNativeComparisonSnapshot
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationRemote
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupSenderKeyDistributor
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupMemberKeyPins
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMediaFileDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.media.EncryptedFiles
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.MlsMediaLocks
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.media.PersistentMediaFileRepository
import com.metoly.metochat.core.data.media.VideoDetails
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.CONVERSATION
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.ME
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.PEER
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.TARGET
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.repository.MlsDeviceSyncResult
import com.metoly.metochat.core.domain.message.repository.MlsEpochUpdateResult
import com.metoly.metochat.core.domain.message.EncryptedPollBallotCodec
import com.metoly.metochat.core.domain.message.PollBallotContext
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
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
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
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
    private val cryptoPlatform = CryptoPlatform()
    private val deviceKeys = FakeDeviceKeyRemoteDataSource()
    private val network = FakeNetworkMonitor()
    private val mlsRemote = FakeMlsRoutingRemoteDataSource()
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
        mlsMessages: MlsApplicationMessages? = null,
        clientIds: (() -> String)? = null,
        clock: Clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochSeconds(0)
        },
        // Historical fake-remote tests still exercise the old transport. Shipped DI uses false.
        legacyWriteFixturesEnabled: Boolean = true,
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
            outbox = OutboxWriter(outboxDao, owner, scope),
            owner = owner,
            network = network,
            applicationScope = scope,
            clock = clock,
            groupGate = groupGate,
            groupSession = groupSession,
            mlsRouting = MlsRoutingGate(mlsRemote, owner),
            mlsMessages = mlsMessages,
            newClientId = clientIds ?: { "client-${++nextClientId}" },
            cryptoDispatcher = StandardTestDispatcher(testScheduler),
            legacyWriteFixturesEnabled = legacyWriteFixturesEnabled,
        )
    }

    /** Real sealed-file opener + the actual domain forward action; fakes model only the native
     * store/relay, not attachment decryption or the repository's MLS routing/verification. */
    private fun TestScope.mlsForward(repository: OfflineFirstMessageRepository): ForwardMessageUseCase {
        val mediaFiles = PersistentMediaFileRepository(
            remote = media, files = files, records = FakeMediaFileDao(),
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(0)
            },
            crypto = cryptoPlatform, ioDispatcher = StandardTestDispatcher(testScheduler), owner = owner,
            mlsLocks = MlsMediaLocks(),
        )
        return ForwardMessageUseCase(
            repository, SendMessageUseCase(repository), DownloadMediaUseCase(mediaFiles),
            DecryptMessageUseCase(cryptoPlatform, repository),
        )
    }

    private fun TestScope.observe(repository: OfflineFirstMessageRepository) {
        backgroundScope.launch { repository.observeMessages(conversationId).collect { results += it } }
        runCurrent()
    }

    /** Watches another conversation of the same user, the way opening a second chat would. */
    private fun TestScope.watch(repository: OfflineFirstMessageRepository, conversationId: ConversationId) {
        backgroundScope.launch { repository.observeMessages(conversationId).collect { } }
        runCurrent()
    }

    private fun MessageTimeline.texts(): List<String> = messages.map { (it.content as MessageContent.Text).body }

    @Test
    fun unknownNativeIdsAndMlsRoutedRowsNeverReachLegacyStarOrDeleteRpcs() = runTest {
        val oldRow = remote.storeFromPeer("old chat")
        val repo = repository()
        observe(repo) // Populate only the legacy Room row, never a native MLS message.
        val nativeId = MessageId("88888888-8888-8888-8888-888888888888")
        val legacyId = MessageId(oldRow.id)
        val refused = AppResult.Failure(MessageError.ActionNotAllowed)
        assertEquals(refused, repo.setStarred(nativeId, true))
        assertEquals(refused, repo.deleteMessageForEveryone(nativeId))
        assertEquals(refused, repo.deleteMessagesForMe(listOf(legacyId, nativeId)))
        assertEquals(emptyList(), remote.starCalls)
        assertEquals(emptyList(), remote.deletionCalls)
        assertEquals(emptyList(), remote.hiddenIds)
        assertEquals(oldRow.id, messageDao.get(oldRow.id)?.id)

        mlsRemote.protectedConversations += CONVERSATION
        assertEquals(refused, repo.setStarred(legacyId, true))
        assertEquals(refused, repo.deleteMessageForEveryone(legacyId))
        assertEquals(refused, repo.deleteMessagesForMe(listOf(legacyId)))
        remote.starredIds += legacyId.value // A stale/hostile server must not display this row.
        assertEquals(refused, repo.loadStarredMessages(null))
        assertEquals(emptyList(), remote.starCalls)
        assertEquals(emptyList(), remote.deletionCalls)
        assertEquals(emptyList(), remote.hiddenIds)
    }

    @Test
    fun firstReleaseRefusesLegacyContentBeforeRoomStorageOrAnyUpload() = runTest {
        val oldRow = remote.storeFromPeer("historical message")
        val repository = repository(legacyWriteFixturesEnabled = false)
        observe(repository)
        files.files["picked/old.jpg"] = ByteArray(64)

        repository.sendMessage(conversationId, MessageDraft.Text("never send plaintext"))
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/old.jpg", "old.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(2, latest.outgoing.size)
        assertTrue(latest.outgoing.all { it.status == OutgoingMessageStatus.Failed(MessageError.EncryptionFailed) })
        assertTrue(outboxDao.rows.value.isEmpty(), "the first-release client must not persist legacy drafts")
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertEquals(AppResult.Failure(MessageError.EncryptionFailed), repository.editMessage(MessageId(oldRow.id), "new text"))
        assertEquals(AppResult.Failure(MessageError.EncryptionFailed), repository.setReaction(MessageId(oldRow.id), "heart"))
        assertEquals(AppResult.Failure(MessageError.EncryptionFailed),
            repository.voteOnPoll(conversationId, MessageId(oldRow.id), listOf("option")))
        assertEquals(AppResult.Failure(MessageError.EncryptionFailed),
            repository.forwardMessage(MessageId(oldRow.id), targetId))
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            repository.searchMessages(conversationId, "private term", null))
        assertTrue(remote.searchedQueries.isEmpty())
        assertEquals(AppResult.Success(null), repository.unfurlLink("https://example.com/private", conversationId))
        assertTrue(remote.unfurledUrls.isEmpty())
    }

    @Test
    fun knownLegacyRowsStillSupportStarAndDeleteWithoutMlsFallback() = runTest {
        val oldRow = remote.storeFromPeer("old chat")
        val repo = repository()
        observe(repo)
        val id = MessageId(oldRow.id)
        assertEquals(AppResult.Success(Unit), repo.setStarred(id, true))
        assertEquals(listOf(id.value to true), remote.starCalls)
        assertEquals(AppResult.Success(Unit), repo.deleteMessageForEveryone(id))
        assertEquals(listOf(id.value), remote.deletionCalls)
        assertEquals(AppResult.Success(Unit), repo.deleteMessagesForMe(listOf(id)))
        assertEquals(listOf(id.value), remote.hiddenIds)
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
    fun `pending MLS chat never sends text through a legacy RPC`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("private"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty(), "An MLS draft cannot enter Room before routing")
        assertTrue(repository.requiresSealedSend(conversationId))
        assertFalse(repository.hasActiveGroupEncryption(conversationId))
    }

    @Test
    fun `MLS device comparison uses the native owner tree only on the MLS route`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val phoneCode = "54321 ".repeat(8).trim()
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply {
            identityCodes = listOf(
                MlsNativeIdentityCode(ME, "alice-phone-01", "12345 ".repeat(8).trim(), false, true),
                MlsNativeIdentityCode(PEER, "bob-phone-01", phoneCode, false, false),
                MlsNativeIdentityCode(PEER, "bob-tablet-02", "67890 ".repeat(8).trim(), false, false),
            )
        }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val roster = listOf(
            MlsWireRecipientDto(ME, 1, "alice-phone-01", "own-key",
                "metochat:mls:v1:$ME:alice-phone-01"),
            MlsWireRecipientDto(PEER, 1, "bob-phone-01", "phone-key",
                "metochat:mls:v1:$PEER:bob-phone-01"),
            MlsWireRecipientDto(PEER, 1, "bob-tablet-02", "tablet-key",
                "metochat:mls:v1:$PEER:bob-tablet-02"),
        )
        native.localSnapshot = MlsNativeComparisonSnapshot(groupId, 1, 1, "alice-phone-01", roster,
            listOf(false, false, false))
        relay.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> false },
            owner, backgroundScope, verifiedForSend = { _, _ -> false },
        )
        val mlsRepository = repository(mlsMessages = mls)
        relay.current = relay.current?.copy(transitionPending = true)
        assertNull(mlsRepository.mlsDeviceIdentities(conversationId),
            "a reserved membership change must not display codes from the old local tree")
        assertFalse(mlsRepository.compareMlsDeviceIdentity(conversationId, UserId(PEER),
            "bob-phone-01", phoneCode))
        assertTrue(native.comparedIdentities.isEmpty(), "no native approval while the server is transitioning")
        relay.current = relay.current?.copy(transitionPending = false)
        assertEquals(3, mlsRepository.mlsDeviceIdentities(conversationId)?.size)
        assertTrue(mlsRepository.compareMlsDeviceIdentity(conversationId, UserId(PEER),
            "bob-phone-01", phoneCode))
        val after = mlsRepository.mlsDeviceIdentities(conversationId)!!
        assertTrue(after.single { it.deviceId == "bob-phone-01" }.independentlyChecked)
        assertFalse(after.single { it.deviceId == "bob-tablet-02" }.independentlyChecked)
        relay.current = relay.current?.copy(transitionPending = true)
        assertTrue(mlsRepository.revokeMlsDeviceIdentity(conversationId, UserId(PEER), "bob-phone-01"),
            "withdrawing a local receipt must not require a stable server answer")
        relay.current = relay.current?.copy(transitionPending = false)
        assertTrue(mlsRepository.mlsDeviceIdentities(conversationId)!!.none { it.independentlyChecked })

        mlsRemote.protectedConversations.clear()
        native.localGroup = false
        val legacy = repository(mlsMessages = mls)
        assertNull(legacy.mlsDeviceIdentities(conversationId))
        assertFalse(legacy.compareMlsDeviceIdentity(conversationId, UserId(PEER), "bob-phone-01", phoneCode))
        assertFalse(legacy.revokeMlsDeviceIdentity(conversationId, UserId(PEER), "bob-phone-01"))
        assertEquals(1, native.comparedIdentities.size)
        assertEquals(1, native.revokedIdentities.size)
    }

    @Test
    fun `installation sync refuses offline legacy and unknown routing without calling the native coordinator`() = runTest {
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply { localGroup = false }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> false },
            owner, backgroundScope, verifiedForSend = { _, _ -> false },
        )
        val repository = repository(mlsMessages = mls)
        network.isOnline.value = false
        assertEquals(MlsDeviceSyncResult.Offline, repository.syncMlsDevices(conversationId))
        assertEquals(MlsEpochUpdateResult.Offline, repository.rotateMlsEpoch(conversationId))
        assertEquals(MlsEpochUpdateResult.Offline, repository.rotateMlsEpoch(conversationId, retryOnly = true))
        assertFalse(repository.hasPendingMlsEpoch(conversationId))
        assertTrue(mlsRemote.checked.isEmpty(), "offline actions never fetch the routing table")
        network.isOnline.value = true
        assertEquals(MlsDeviceSyncResult.Unavailable, repository.syncMlsDevices(conversationId),
            "a definitely legacy chat cannot run an MLS Commit")
        assertEquals(MlsEpochUpdateResult.Unavailable, repository.rotateMlsEpoch(conversationId),
            "a legacy chat cannot authorize a native self-update")
        mlsRemote.failure = IllegalStateException("unavailable routing")
        assertEquals(MlsDeviceSyncResult.Unavailable, repository.syncMlsDevices(conversationId),
            "unknown routing must not be guessed as native MLS")
        assertEquals(MlsEpochUpdateResult.Unavailable, repository.rotateMlsEpoch(conversationId))
        mlsRemote.failure = null
        mlsRemote.protectedConversations += CONVERSATION
        native.localGroup = true
        assertEquals(MlsDeviceSyncResult.Unavailable, repository.syncMlsDevices(conversationId),
            "MLS without the native membership and Commit transports stops closed")
        assertEquals(MlsEpochUpdateResult.Unavailable, repository.rotateMlsEpoch(conversationId),
            "MLS without the native epoch and Commit transports stops closed")
        assertEquals(MlsEpochUpdateResult.Unavailable, repository.rotateMlsEpoch(conversationId, retryOnly = true),
            "the recovery button cannot stage a new Commit without an existing native intent")
        assertFalse(repository.hasPendingMlsEpoch(conversationId))
        assertTrue(relay.sent.isEmpty())
        assertTrue(remote.sentRequests.isEmpty())
    }

    @Test
    fun `MLS text uses the native history and never stores a plaintext Room message or draft`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("only MLS sees this"))
        runCurrent()

        assertEquals(listOf("only MLS sees this"), latest.texts())
        assertTrue(latest.outgoing.isEmpty())
        assertEquals(1, relay.sent.size)
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty(), "The legacy Room outbox must remain empty")
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty(), "Only native protected history holds MLS content")
    }

    @Test
    fun `MLS personal stars stay in native history and join the starred screen without legacy star writes`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("native-only star"))
        runCurrent()
        val id = latest.messages.single().id
        network.isOnline.value = false
        assertEquals(AppResult.Success(Unit), repository.setStarred(id, true))
        runCurrent()
        assertTrue(latest.messages.single().isStarred)
        assertTrue(remote.starCalls.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
        val offlinePage = assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(null)).data
        assertEquals(listOf(id), offlinePage.map { it.id }, "Native stars must be browsable offline")
        network.isOnline.value = true
        runCurrent()
        val page = assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(null)).data
        assertEquals(listOf(id), page.map { it.id })
        assertEquals("native-only star", (page.single().content as MessageContent.Text).body)
        assertTrue(page.single().isStarred)
        assertEquals(AppResult.Success(Unit), repository.setStarred(id, false))
        runCurrent()
        assertFalse(latest.messages.single().isStarred)
        assertEquals(emptyList(), assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(null)).data)
        assertTrue(remote.starCalls.isEmpty())
    }

    @Test
    fun `mixed starred pages include a legacy row beyond thirty equal time native stars`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply {
            groupConversations = setOf(CONVERSATION)
        }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val nativeIds = (1..30).map { number ->
            "99999999-9999-9999-9999-${number.toString().padStart(12, '0')}"
        }
        nativeIds.forEachIndexed { index, id ->
            val client = "88888888-8888-8888-8888-${(index + 1).toString().padStart(12, '0')}"
            relay.rows += relay.row(id, client, CONVERSATION, PEER)
            native.incomingContent[id] = SealedContent.encodeMls(
                MessageContent.Text("native $index"), SealedContent.Context(CONVERSATION, client))
        }
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        runCurrent()
        assertEquals(30, latest.messages.size)
        nativeIds.forEach { id -> assertEquals(AppResult.Success(Unit), repository.setStarred(MessageId(id), true)) }
        val legacy = remote.storeFromPeer("older same-time legacy star").copy(
            conversationId = TARGET, createdAt = Instant.parse("2026-12-08T12:00:00Z"))
        remote.stored[remote.stored.lastIndex] = legacy
        remote.starredIds += legacy.id
        val page = assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(null)).data
        assertEquals(nativeIds.reversed(), page.map { it.id.value })
        val last = page.last()
        val next = assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(
            MessageCursor(last.sentAt, last.id))).data
        assertEquals(listOf(legacy.id), next.map { it.id.value },
            "A legacy star sharing the boundary timestamp must be available on the next page")
        assertTrue(assertIs<AppResult.Success<List<Message>>>(repository.loadStarredMessages(
            MessageCursor(next.single().sentAt, next.single().id))).data.isEmpty())
        assertTrue(remote.starCalls.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
    }

    @Test
    fun `MLS delete for me hides locally offline but a mixed legacy batch does nothing`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("hide only on this device"))
        runCurrent()
        val nativeId = latest.messages.single().id
        val staleLegacyRow = remote.storeFromPeer("a stale Room row")
        messageDao.upsert(listOf(staleLegacyRow.toDomain().toEntity()))
        network.isOnline.value = false
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.deleteMessagesForMe(
            listOf(MessageId(staleLegacyRow.id), nativeId)))
        assertTrue(latest.messages.single().id == nativeId)
        assertTrue(remote.hiddenIds.isEmpty())
        assertNotNull(messageDao.get(staleLegacyRow.id))
        assertEquals(AppResult.Success(Unit), repository.deleteMessagesForMe(listOf(nativeId)))
        runCurrent()
        assertTrue(latest.messages.isEmpty())
        assertTrue(remote.hiddenIds.isEmpty())
        assertEquals(true, mls.hasAuthenticatedMessage(CONVERSATION, nativeId.value),
            "Read validation still has the original completed native record")
        assertTrue(native.authenticatedRecord(ME, CONVERSATION, nativeId.value)?.isHidden == true)
        assertNotNull(messageDao.get(staleLegacyRow.id), "A native delete must not alter legacy Room rows")
    }

    @Test
    fun `locally protected MLS group vetoes a false legacy route before Room or network`() = runTest {
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        // The relay still calls this conversation legacy. A local authenticated group wins.
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("veto plaintext"))
        runCurrent()
        assertEquals(listOf("veto plaintext"), latest.texts())
        assertEquals(1, relay.sent.size)
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())

        native.localGroupError = true
        // The routing service still says Legacy; a locked store is no permission to downgrade.
        repository.sendMessage(conversationId, MessageDraft.Text("locked store secret"))
        runCurrent()
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `offline MLS inline draft waits for connectivity without a Room plaintext outbox`() = runTest {
        network.isOnline.value = false
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("wait until online"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)
        assertTrue(relay.sent.isEmpty())
        assertEquals(0, native.prepareCalls)
        assertTrue(outboxDao.rows.value.isEmpty())
        network.isOnline.value = true
        runCurrent()
        assertEquals(listOf("wait until online"), latest.texts())
        assertEquals(1, relay.sent.size)
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS composer sends replies mentions locations and bundled stickers only through native history`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("first"))
        runCurrent()
        val quote = latest.messages.single().toReplyPreview()
        repository.sendMessage(conversationId, MessageDraft.Text("reply", mentions = listOf(UserId(PEER))), quote)
        runCurrent()
        repository.sendMessage(conversationId, MessageDraft.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        runCurrent()
        repository.sendMessage(conversationId, MessageDraft.BundledSticker("wave"))
        runCurrent()

        assertEquals(4, relay.sent.size)
        val opened = latest.messages
        assertEquals(quote, opened.single { it.content == MessageContent.Text("reply") }.replyTo)
        assertEquals(listOf(UserId(PEER)), opened.single { it.content == MessageContent.Text("reply") }.mentions)
        assertTrue(opened.any { it.content == MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun") })
        assertTrue(opened.any { it.content == MessageContent.Sticker(
            com.metoly.metochat.core.model.message.StickerArt.Bundled("wave")) })
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())

        val search = assertIs<AppResult.Success<*>>(repository.searchMessages(conversationId, "reply", null))
        assertTrue((search.data as com.metoly.metochat.core.model.paging.SearchPage<*, *>).items.isNotEmpty())
        assertTrue(remote.searchedQueries.isEmpty(), "Even the quote and search term stay off the old RPC")
    }

    @Test
    fun `MLS photo and uploaded sticker use sealed objects and native history without a Room draft`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var next = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "aaaaaaaa-aaaa-aaaa-aaaa-${(++next).toString().padStart(12, '0')}"
        })
        observe(repository)
        val photo = ByteArray(196) { it.toByte() }
        files.files["picked/secret.jpg"] = photo
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/secret.jpg", "secret.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()

        val firstPath = media.uploadedPaths.single()
        assertTrue(firstPath.startsWith("mls/$CONVERSATION/$MLS_OWNER/"))
        assertEquals("0.bin", firstPath.substringAfterLast('/'))
        assertEquals(listOf("application/octet-stream"), media.uploadedTypes)
        assertFalse(media.objects.getValue(firstPath).contentEquals(photo))
        val received = assertIs<MessageContent.Image>(latest.messages.single().content)
        val source = assertIs<MediaSource.Remote>(received.image.source)
        assertEquals(firstPath, source.path)
        assertEquals("jpg", source.fileExtension)
        val opened = kotlinx.io.Buffer()
        EncryptedFiles.open(cryptoPlatform, assertNotNull(source.key),
            kotlinx.io.Buffer().apply { write(media.objects.getValue(firstPath)) }, opened, source.sizeBytes)
        assertTrue(photo.contentEquals(opened.readByteArray()))
        assertEquals(photo.size.toLong(), source.sizeBytes)
        assertTrue(files.files.keys.none { it.startsWith("cache/downloads/mls-") })

        // A media quote keeps only authenticated metadata, never a raw URL/thumbnail.
        repository.sendMessage(conversationId, MessageDraft.Text("re: photo"), latest.messages.single().toReplyPreview())
        runCurrent()
        assertNull(latest.messages.first { it.content == MessageContent.Text("re: photo") }.replyTo?.thumbnail)
        assertEquals(1, media.uploadedPaths.size)

        val sticker = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x57, 0x45, 0x42, 0x50)
        files.files["picked/sticker.webp"] = sticker
        repository.sendMessage(conversationId, MessageDraft.UploadedSticker(
            LocalFile("picked/sticker.webp", "sticker.webp", sticker.size.toLong(), "image/webp"),
        ))
        runCurrent()
        assertEquals(2, media.uploadedPaths.size)
        assertEquals(3, relay.sent.size)
        assertTrue(latest.messages.any { (it.content as? MessageContent.Sticker)?.art is
            com.metoly.metochat.core.model.message.StickerArt.Uploaded })
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
    }

    @Test
    fun `MLS unverified media never makes a plaintext scratch or uploads a byte`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> false },
            owner, backgroundScope, verifiedForSend = { _, _ -> false },
        )
        val repository = repository(mlsMessages = mls, clientIds = {
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        })
        observe(repository)
        files.files["picked/private.pdf"] = ByteArray(32) { it.toByte() }
        repository.sendMessage(conversationId, MessageDraft.Document(
            LocalFile("picked/private.pdf", "private.pdf", 32, "application/pdf"),
        ))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.VerificationRequired), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(files.files.keys.none { it.startsWith("cache/downloads/mls-") })
        assertTrue(outboxDao.rows.value.isEmpty())
        assertEquals(0, native.prepareCalls)
        assertTrue(relay.sent.isEmpty())
    }

    @Test
    fun `MLS poll and replacement ballots use only the native outbox and local count`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val client = "44444444-4444-4444-4444-000000000001"
        val repository = repository(mlsMessages = mls, clientIds = { client },
            legacyWriteFixturesEnabled = false)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Poll("Lunch?", listOf("Yes", "No"), false))
        runCurrent()
        assertTrue(latest.outgoing.isEmpty())
        val poll = latest.messages.single()
        assertEquals(listOf("$client/0", "$client/1"),
            (poll.content as MessageContent.Poll).poll.options.map { it.id })
        assertEquals(listOf(0, 0), (poll.content as MessageContent.Poll).poll.options.map { it.votes })
        assertTrue((poll.content as MessageContent.Poll).poll.votesAvailable)
        assertEquals(AppResult.Failure(MessageError.InvalidPoll), repository.voteOnPoll(
            conversationId, poll.id, listOf("foreign-poll/0")))
        assertEquals(AppResult.Success(Unit), repository.voteOnPoll(conversationId, poll.id,
            listOf("$client/0")))
        runCurrent()
        assertEquals(listOf(1, 0), (latest.messages.single().content as MessageContent.Poll)
            .poll.options.map { it.votes })
        assertTrue((latest.messages.single().content as MessageContent.Poll).poll.options.first().selected)
        assertEquals(AppResult.Success(Unit), repository.voteOnPoll(conversationId, poll.id, emptyList()))
        runCurrent()
        assertEquals(listOf(0, 0), (latest.messages.single().content as MessageContent.Poll)
            .poll.options.map { it.votes })
        assertEquals(3, native.prepareCalls)
        assertEquals(3, relay.sent.size)
        assertTrue(remote.sentRequests.isEmpty())
        assertTrue(remote.votes.isEmpty())
        assertTrue(remote.encryptedBallots.isEmpty())
        assertTrue(remote.stored.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty(), "No poll question or choice enters the Room outbox")
    }

    @Test
    fun `MLS-from-birth group cannot be mistaken for the older sealed-group transport`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = true, epoch = 1) }
        val repository = repository(groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }))
        observe(repository)

        assertFalse(repository.hasActiveGroupEncryption(conversationId))
        repository.sendMessage(conversationId, MessageDraft.Text("group secret"))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentGroupRequests.isEmpty())
        assertTrue(remote.sentRequests.isEmpty())
        assertEquals(0, groupRemote.calls)
    }

    @Test
    fun `unknown routing cannot fetch or display legacy message history`() = runTest {
        val row = remote.storeFromPeer("Server claimed plaintext")
        mlsRemote.failure = IllegalStateException("Routing unavailable")
        val repository = repository()

        observe(repository)

        assertTrue(latest.messages.isEmpty())
        assertEquals(0, remote.fetchCount)
        assertNull(messageDao.get(row.id))
    }

    @Test
    fun `routing loss hides an old Room message without deleting historical data`() = runTest {
        val row = remote.storeFromPeer("Old legacy history")
        val repository = repository()
        observe(repository)
        assertEquals(row.id, latest.messages.single().id.value)
        mlsRemote.failure = IllegalStateException("Routing unavailable")

        remote.changes.emit(Unit)
        runCurrent()

        assertTrue(latest.messages.isEmpty())
        assertNotNull(messageDao.get(row.id))
    }

    @Test
    fun `storedMessage never exposes an old Room body after routing becomes uncertain or MLS`() = runTest {
        val row = remote.storeFromPeer("Cached historical body")
        val repository = repository()
        observe(repository)
        assertEquals(row.id, repository.storedMessage(MessageId(row.id))?.id?.value)

        mlsRemote.failure = IllegalStateException("Routing unavailable")
        assertNull(repository.storedMessage(MessageId(row.id)))
        mlsRemote.failure = null
        mlsRemote.protectedConversations += CONVERSATION
        assertNull(repository.storedMessage(MessageId(row.id)))
        assertNotNull(messageDao.get(row.id), "Historical cached data is not deleted")
    }

    @Test
    fun `legacy page arriving after an MLS cutover is never cached`() = runTest {
        val row = remote.storeFromPeer("A stale relay page")
        remote.duringFetch = { mlsRemote.protectedConversations += CONVERSATION }
        val repository = repository()

        observe(repository)

        assertTrue(remote.fetchCount > 0)
        assertNull(messageDao.get(row.id))
        assertTrue(timelines.all { it.messages.isEmpty() })
    }

    @Test
    fun `legacy change RPC cannot overwrite Room after MLS routing changes`() = runTest {
        val original = remote.storeFromPeer("Historical legacy body")
        remote.pendingChanges = listOf(original.copy(body = "Untrusted later update"))
        remote.duringFetchChanges = { mlsRemote.protectedConversations += CONVERSATION }
        val repository = repository()

        observe(repository)

        assertTrue(remote.changesRequests.isNotEmpty())
        val stored = messageDao.get(original.id)?.toDomain()
        assertEquals("Historical legacy body", (stored?.content as? MessageContent.Text)?.body)
        assertNull(metadata.get(OfflineFirstMessageRepository.CHANGES_CURSOR_PREFIX + CONVERSATION))
    }

    @Test
    fun `unknown MLS routing fails before even a raw attachment upload`() = runTest {
        mlsRemote.failure = IllegalStateException("MLS routing unavailable")
        val repository = repository()
        observe(repository)
        files.files["picked/private.pdf"] = ByteArray(100)

        repository.sendMessage(conversationId, MessageDraft.Document(
            LocalFile("picked/private.pdf", "private.pdf", 100, "application/pdf"),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty(), "An unknown route cannot persist a plaintext draft")
    }

    @Test
    fun `an offline queued draft is stopped when the conversation requires MLS on reconnect`() = runTest {
        network.isOnline.value = false
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply { localGroup = false }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("queued"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)

        mlsRemote.protectedConversations += CONVERSATION
        native.localGroup = true
        network.isOnline.value = true
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty(), "The stale legacy draft must be purged on cutover")
        repository.retryMessage(conversationId, latest.outgoing.single().clientId)
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(relay.sent.isEmpty(), "Retry may not retarget a legacy client ID as MLS")
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun `a protected forward is not copied by the server`() = runTest {
        remote.storeFromPeer("Private source")
        mlsRemote.protectedConversations += TARGET
        val repository = repository()
        observe(repository)
        val source = latest.messages.single()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(source.id, targetId))
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(remote.stored.none { it.conversationId == TARGET })
    }

    @Test
    fun `MLS text forward reencrypts an authenticated native message for the target chat`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "44444444-4444-4444-4444-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Original quote"))
        runCurrent()
        val quote = latest.messages.single().toReplyPreview()
        repository.sendMessage(conversationId, MessageDraft.Text(
            "Forward me privately", mentions = listOf(UserId(PEER)),
        ), quote)
        runCurrent()
        val original = latest.messages.single { it.content == MessageContent.Text("Forward me privately") }
        assertEquals(quote, original.replyTo)
        assertEquals(listOf(UserId(PEER)), original.mentions)
        assertEquals(original, repository.storedMessage(original.id))

        assertEquals(AppResult.Success(Unit), repository.forwardMessage(original.id, targetId))
        runCurrent()
        repository.sendMessage(conversationId, MessageDraft.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        runCurrent()
        val location = latest.messages.single { it.content is MessageContent.Location }
        assertEquals(AppResult.Success(Unit), repository.forwardMessage(location.id, targetId))
        repository.sendMessage(conversationId, MessageDraft.BundledSticker("wave"))
        runCurrent()
        val sticker = latest.messages.single { it.content is MessageContent.Sticker }
        assertEquals(AppResult.Success(Unit), repository.forwardMessage(sticker.id, targetId))
        runCurrent()

        assertEquals(listOf(CONVERSATION, CONVERSATION, TARGET, CONVERSATION, TARGET, CONVERSATION, TARGET),
            relay.sent.map { it.conversationId })
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch {
            repository.observeMessages(targetId).collect { targetResults += it }
        }
        runCurrent()
        val forwarded = targetResults.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages
        assertEquals(setOf(
            MessageContent.Text("Forward me privately"),
            MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"),
            MessageContent.Sticker(com.metoly.metochat.core.model.message.StickerArt.Bundled("wave")),
        ), forwarded.map { it.content }.toSet())
        assertTrue(forwarded.all { it.conversationId == targetId && it.replyTo == null && it.mentions.isEmpty() })
        val found = assertIs<AppResult.Success<com.metoly.metochat.core.model.paging.SearchPage<Message, MessageCursor>>>(
            repository.searchMessages(targetId, "Forward me", null),
        ).data.items.single()
        assertEquals(MessageContent.Text("Forward me privately"), found.content)
        assertEquals(TARGET, found.conversationId.value)
        assertTrue(remote.forwarded.isEmpty(), "The legacy relay never copies MLS content")
        assertTrue(outboxDao.rows.value.isEmpty(), "MLS forwards never enter the Room JSON outbox")
        assertTrue(messageDao.sortKeys(TARGET).isEmpty(), "The recipient group uses native history")
    }

    @Test
    fun `a retried MLS forward sends the exact same protected wire and client id`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "aaaaaaaa-aaaa-aaaa-aaaa-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Retry my forward"))
        runCurrent()
        val source = latest.messages.single()
        relay.onSend = { error("connection lost before reply") }

        assertEquals(AppResult.Failure(MessageError.Network), repository.forwardMessage(source.id, targetId))
        val firstAttempt = relay.sent.last()
        relay.onSend = {}
        assertEquals(AppResult.Success(Unit), repository.forwardMessage(source.id, targetId))

        assertEquals(firstAttempt, relay.sent.last(), "The pending native wire must be sent verbatim")
        assertEquals(2, native.prepareCalls, "Retry must not advance the MLS ratchet a second time")
        assertEquals(1, relay.rows.count { it.conversationId == TARGET })
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `a legacy message cannot be laundered into an MLS native forward`() = runTest {
        remote.storeFromPeer("legacy source")
        mlsRemote.protectedConversations += TARGET
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        val source = latest.messages.single()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(source.id, targetId))
        assertTrue(relay.sent.isEmpty())
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `a native MLS source never reaches the legacy forward RPC`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Do not downgrade"))
        runCurrent()
        val source = latest.messages.single()
        // The native fixture reports no local group for the legacy destination; the source
        // remains in the owner's authenticated, already-opened native window.
        native.localGroup = false

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(source.id, targetId))
        assertEquals(1, relay.sent.size)
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `a hidden MLS ID outside the native window cannot reach the legacy forward RPC`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply {
            groupConversations = setOf(CONVERSATION)
        }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls, clientIds = {
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        })
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("only native"))
        runCurrent()
        val hidden = latest.messages.single().id
        assertEquals(AppResult.Success(Unit), mls.hideForMe(listOf(hidden.value)))
        assertNull(mls.loadedMessage(hidden.value))

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(hidden, targetId))
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `a stale Room row in an MLS chat cannot authorize the legacy forward RPC`() = runTest {
        val stale = remote.storeFromPeer("before this chat became MLS-only")
        messageDao.upsert(listOf(stale.toDomain().toEntity()))
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId).apply {
            groupConversations = setOf(CONVERSATION)
        }
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            repository.forwardMessage(MessageId(stale.id), targetId))
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `MLS forward keeps the target send verification gate`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val allowed: suspend (String, String) -> Boolean = { _, chat -> chat == CONVERSATION }
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner, allowed),
            owner, backgroundScope, verifiedForSend = allowed,
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Do not bypass verification"))
        runCurrent()
        val source = latest.messages.single()

        assertEquals(AppResult.Failure(MessageError.VerificationRequired), repository.forwardMessage(source.id, targetId))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, relay.sent.size)
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `MLS media cannot forward its source chat object key or path to another chat`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "55555555-5555-5555-5555-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/photo.jpg"] = photo
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        val source = latest.messages.single()
        assertIs<MessageContent.Image>(source.content)

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), repository.forwardMessage(source.id, targetId))
        assertEquals(1, relay.sent.size, "Only the original MLS wire should leave the device")
        assertEquals(1, media.uploadedPaths.size, "Forward must not copy or expose the original media key")
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS photo forward downloads authenticated source and seals a fresh target object`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "55555555-5555-5555-5555-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/photo.jpg"] = photo
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", photo.size.toLong(), "image/jpeg")),
            "Only inside MLS",
        ))
        runCurrent()
        val source = latest.messages.single()
        val oldImage = assertIs<MessageContent.Image>(source.content).image
        val oldReference = assertIs<MediaSource.Remote>(oldImage.source)
        assertFalse(media.objects.getValue(oldReference.path).contentEquals(photo))
        assertEquals(1, media.uploadedPaths.size)

        assertEquals(AppResult.Success(Unit), mlsForward(repository)(source.id, targetId))
        runCurrent()
        assertEquals(2, relay.sent.size, "A new MLS application wire is sent to the target")
        assertEquals(2, media.uploadedPaths.size)
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch { repository.observeMessages(targetId).collect { targetResults += it } }
        runCurrent()
        val forwarded = targetResults.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single()
        val copy = assertIs<MessageContent.Image>(forwarded.content)
        val newReference = assertIs<MediaSource.Remote>(copy.image.source)
        assertEquals("Only inside MLS", copy.caption)
        assertNotEquals(oldReference.path, newReference.path)
        assertNotEquals(oldReference.key, newReference.key)
        assertEquals(TARGET, forwarded.conversationId.value)
        assertEquals("jpg", newReference.fileExtension)
        assertFalse(media.objects.getValue(newReference.path).contentEquals(photo),
            "Storage must receive ciphertext, not the forwarded plaintext")
        assertFalse(media.objects.getValue(oldReference.path).contentEquals(media.objects.getValue(newReference.path)),
            "The original ciphertext must never be copied verbatim")
        val opened = Buffer()
        EncryptedFiles.open(
            cryptoPlatform, assertNotNull(newReference.key),
            Buffer().apply { write(media.objects.getValue(newReference.path)) }, opened,
            expectedPlaintextBytes = photo.size.toLong(),
        )
        assertTrue(opened.readByteArray().contentEquals(photo))
        assertTrue(remote.forwarded.isEmpty(), "The legacy relay cannot copy MLS media")
        assertTrue(outboxDao.rows.value.isEmpty(), "No source key, filename or plaintext draft in Room")
        assertTrue(messageDao.sortKeys(TARGET).isEmpty(), "Target history lives in the native vault")
    }

    @Test
    fun `an authenticated peer MLS photo forwards as this owner's fresh ciphertext`() = runTest {
        owner.userId.value = MLS_OWNER
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "eeeeeeee-eeee-eeee-eeee-${(++nextId).toString().padStart(12, '0')}"
        })
        val peerClient = "ffffffff-ffff-ffff-ffff-ffffffffffff"
        val peerId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val peerPath = "mls/$CONVERSATION/$MLS_PEER/$peerClient/0.bin"
        val key = cryptoPlatform.newFileKey()
        val photo = ByteArray(160) { it.toByte() }
        val sealed = Buffer()
        EncryptedFiles.seal(cryptoPlatform, key, Buffer().apply { write(photo) }, sealed)
        media.objects[peerPath] = sealed.readByteArray()
        val row = relay.row(peerId, peerClient, CONVERSATION, MLS_PEER)
        relay.rows += row
        native.incomingContent[peerId] = SealedContent.encodeMls(
            MessageContent.Image(com.metoly.metochat.core.model.message.ImageAttachment(
                MediaSource.Remote(peerPath, key, photo.size.toLong(), "jpg"),
                sizeBytes = photo.size.toLong(), mimeType = "image/jpeg",
            ), "From a peer"),
            SealedContent.Context(CONVERSATION, peerClient),
        )
        observe(repository)
        val source = latest.messages.single()
        assertEquals(MLS_PEER, source.senderId.value)
        assertEquals(peerId, source.id.value)

        assertEquals(AppResult.Success(Unit), mlsForward(repository)(source.id, targetId))
        runCurrent()
        assertEquals(1, relay.sent.size)
        assertEquals(1, media.uploadedPaths.size)
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch { repository.observeMessages(targetId).collect { targetResults += it } }
        runCurrent()
        val forwarded = targetResults.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single()
        val content = assertIs<MessageContent.Image>(forwarded.content)
        val targetRef = assertIs<MediaSource.Remote>(content.image.source)
        assertEquals(MLS_OWNER, forwarded.senderId.value)
        assertEquals("From a peer", content.caption)
        assertTrue(targetRef.path.startsWith("mls/$TARGET/$MLS_OWNER/"))
        assertNotEquals(peerPath, targetRef.path)
        assertNotEquals(key, targetRef.key)
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS album forward rekeys every ordered photo for the destination`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "cccccccc-cccc-cccc-cccc-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        val images = (1..2).map { index ->
            val path = "picked/$index.jpg"
            files.files[path] = ByteArray(128) { index.toByte() }
            LocalFile(path, "$index.jpg", 128, "image/jpeg")
        }
        repository.sendMessage(conversationId, MessageDraft.Images(images, "Album caption"))
        runCurrent()
        val original = latest.messages.single()
        val source = assertIs<MessageContent.MultiImage>(original.content)
        val originalRefs = source.images.map { assertIs<MediaSource.Remote>(it.source) }
        assertEquals(2, media.uploadedPaths.size)

        assertEquals(AppResult.Success(Unit), mlsForward(repository)(original.id, targetId))
        runCurrent()
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch { repository.observeMessages(targetId).collect { targetResults += it } }
        runCurrent()
        val forwarded = assertIs<MessageContent.MultiImage>(targetResults
            .filterIsInstance<AppResult.Success<MessageTimeline>>().last().data.messages.single().content)
        val newRefs = forwarded.images.map { assertIs<MediaSource.Remote>(it.source) }
        assertEquals("Album caption", forwarded.caption)
        assertEquals(2, newRefs.size)
        assertEquals(4, media.uploadedPaths.size)
        assertEquals(2, newRefs.map { it.path }.distinct().size)
        for (index in newRefs.indices) {
            assertNotEquals(originalRefs[index].path, newRefs[index].path)
            assertNotEquals(originalRefs[index].key, newRefs[index].key)
            val opened = Buffer()
            EncryptedFiles.open(cryptoPlatform, assertNotNull(newRefs[index].key),
                Buffer().apply { write(media.objects.getValue(newRefs[index].path)) }, opened, 128L)
            assertTrue(opened.readByteArray().contentEquals(files.files.getValue(images[index].uri)))
        }
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS video forward regenerates and rekeys its poster without exposing the old object`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val poster = ByteArray(128) { 42.toByte() }
        val video = ByteArray(512) { (it % 251).toByte() }
        val repository = repository(
            mlsMessages = mls,
            videoInspector = FakeVideoInspector(VideoDetails(
                width = 320, height = 240, durationMillis = 2_000, thumbnailJpeg = poster,
            )),
            clientIds = { "dddddddd-dddd-dddd-dddd-${(++nextId).toString().padStart(12, '0')}" },
        )
        observe(repository)
        files.files["picked/clip.mp4"] = video
        repository.sendMessage(conversationId, MessageDraft.Video(
            LocalFile("picked/clip.mp4", "clip.mp4", video.size.toLong(), "video/mp4"), "A clip",
        ))
        runCurrent()
        val original = latest.messages.single()
        val old = assertIs<MessageContent.Video>(original.content).video
        val oldMedia = assertIs<MediaSource.Remote>(old.source)
        val oldPoster = assertIs<MediaSource.Remote>(old.thumbnail)
        assertEquals(2, media.uploadedPaths.size)

        assertEquals(AppResult.Success(Unit), mlsForward(repository)(original.id, targetId))
        runCurrent()
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch { repository.observeMessages(targetId).collect { targetResults += it } }
        runCurrent()
        val content = assertIs<MessageContent.Video>(targetResults
            .filterIsInstance<AppResult.Success<MessageTimeline>>().last().data.messages.single().content)
        val newMedia = assertIs<MediaSource.Remote>(content.video.source)
        val newPoster = assertIs<MediaSource.Remote>(content.video.thumbnail)
        assertEquals("A clip", content.caption)
        assertEquals("mp4", newMedia.fileExtension)
        assertEquals("jpg", newPoster.fileExtension)
        assertEquals(4, media.uploadedPaths.size)
        assertNotEquals(oldMedia.path, newMedia.path)
        assertNotEquals(oldMedia.key, newMedia.key)
        assertNotEquals(oldPoster.path, newPoster.path)
        assertNotEquals(oldPoster.key, newPoster.key)
        val openedPoster = Buffer()
        EncryptedFiles.open(cryptoPlatform, assertNotNull(newPoster.key),
            Buffer().apply { write(media.objects.getValue(newPoster.path)) }, openedPoster,
            expectedPlaintextBytes = poster.size.toLong())
        assertTrue(openedPoster.readByteArray().contentEquals(poster))
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS voice forward copies its downloaded recording without deleting original offline cache`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "88888888-8888-8888-8888-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        val voice = ByteArray(1024) { (it % 251).toByte() }
        val path = "${files.recordingsDirectory()}/original.m4a"
        files.files[path] = voice
        repository.sendMessage(conversationId, MessageDraft.VoiceNote(RecordedAudio(
            LocalFile(path, "original.m4a", voice.size.toLong(), "audio/mp4"),
            durationMillis = 2_000, waveform = listOf(1, 10, 50),
        )))
        runCurrent()
        val original = latest.messages.single()
        val oldAudio = assertIs<MessageContent.Audio>(original.content).audio
        val oldPath = assertIs<MediaSource.Remote>(oldAudio.source).path

        assertEquals(AppResult.Success(Unit), mlsForward(repository)(original.id, targetId))
        runCurrent()
        assertEquals(2, media.uploadedPaths.size)
        assertEquals(2, relay.sent.size)
        assertTrue(files.files.keys.any { it.startsWith("cache/downloads/mls-cache/") },
            "Preparing the forward must COPY the opened source, not move its offline copy")
        val targetResults = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch { repository.observeMessages(targetId).collect { targetResults += it } }
        runCurrent()
        val content = assertIs<MessageContent.Audio>(targetResults
            .filterIsInstance<AppResult.Success<MessageTimeline>>().last().data.messages.single().content)
        val newAudio = assertIs<MediaSource.Remote>(content.audio.source)
        assertEquals("m4a", newAudio.fileExtension)
        assertEquals(oldAudio.durationMillis, content.audio.durationMillis)
        assertEquals(oldAudio.waveform, content.audio.waveform)
        assertNotEquals(oldPath, newAudio.path)
        val opened = Buffer()
        EncryptedFiles.open(
            cryptoPlatform, assertNotNull(newAudio.key),
            Buffer().apply { write(media.objects.getValue(newAudio.path)) }, opened,
            expectedPlaintextBytes = voice.size.toLong(),
        )
        assertTrue(opened.readByteArray().contentEquals(voice))
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS media forward refuses unverified target before downloading source ciphertext`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val allowed: suspend (String, String) -> Boolean = { _, chat -> chat == CONVERSATION }
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner, allowed),
            owner, backgroundScope, verifiedForSend = allowed,
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "66666666-6666-6666-6666-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        files.files["picked/photo.jpg"] = ByteArray(128) { it.toByte() }
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", 128, "image/jpeg")),
        ))
        runCurrent()
        val source = latest.messages.single()

        assertEquals(AppResult.Failure(MessageError.VerificationRequired), mlsForward(repository)(source.id, targetId))
        assertEquals(1, media.uploadedPaths.size)
        assertEquals(1, relay.sent.size)
        assertTrue(files.files.keys.none { it.startsWith("cache/downloads/mls-cache/") },
            "No source object may be downloaded before target verification")
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS media cannot be forwarded from a stale window when exact native history is locked`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "bbbbbbbb-bbbb-bbbb-bbbb-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        files.files["picked/photo.jpg"] = ByteArray(128) { it.toByte() }
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", 128, "image/jpeg")),
        ))
        runCurrent()
        val source = latest.messages.single()
        native.authenticatedRecordError = true

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), mlsForward(repository)(source.id, targetId))
        assertEquals(1, media.uploadedPaths.size)
        assertEquals(1, relay.sent.size)
        assertTrue(files.files.keys.none { it.startsWith("cache/downloads/mls-cache/") })
        assertTrue(remote.forwarded.isEmpty())
    }

    @Test
    fun `tampered MLS source media fails to open and cannot produce a forward`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "99999999-9999-9999-9999-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        files.files["picked/photo.jpg"] = ByteArray(128) { it.toByte() }
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", 128, "image/jpeg")),
        ))
        runCurrent()
        val source = latest.messages.single()
        val path = assertIs<MediaSource.Remote>(assertIs<MessageContent.Image>(source.content).image.source).path
        media.objects.getValue(path)[10] = (media.objects.getValue(path)[10].toInt() xor 1).toByte()

        assertEquals(AppResult.Failure(MessageError.FileUnreadable), mlsForward(repository)(source.id, targetId))
        assertEquals(1, media.uploadedPaths.size)
        assertEquals(1, relay.sent.size)
        assertTrue(files.files.keys.none { it.startsWith("cache/downloads/mls-cache/") },
            "Failed authentication must remove all partial plaintext and sealed cache copies")
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS media forward aborts an account switch before queueing a plaintext draft`() = runTest {
        mlsRemote.protectedConversations += setOf(CONVERSATION, TARGET)
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        owner.userId.value = MLS_OWNER // MLS Storage paths require a UUID sender.
        val native = FakeMlsApplicationStore(MLS_OWNER, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(MLS_OWNER, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        var nextId = 0
        val repository = repository(mlsMessages = mls, clientIds = {
            "77777777-7777-7777-7777-${(++nextId).toString().padStart(12, '0')}"
        })
        observe(repository)
        val photo = ByteArray(128) { it.toByte() }
        files.files["picked/photo.jpg"] = photo
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/photo.jpg", "photo.jpg", photo.size.toLong(), "image/jpeg")),
        ))
        runCurrent()
        val source = latest.messages.single()
        val result = repository.forwardNativeMlsMedia(source.id, targetId) { content ->
            assertIs<MessageContent.Image>(content)
            owner.userId.value = PEER // A download or gallery permission prompt suspended here.
            AppResult.Success(MessageDraft.Images(listOf(LocalFile(
                "picked/photo.jpg", "photo.jpg", photo.size.toLong(), "image/jpeg",
            ))))
        }
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.SessionExpired), result)
        assertEquals(1, media.uploadedPaths.size)
        assertEquals(1, relay.sent.size)
        assertTrue(remote.forwarded.isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `MLS search query is never sent to the legacy server search`() = runTest {
        val repository = repository()
        assertIs<AppResult.Success<*>>(repository.searchMessages(conversationId, "public term", after = null))
        assertEquals(listOf("public term"), remote.searchedQueries)

        mlsRemote.protectedConversations += CONVERSATION
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            repository.searchMessages(conversationId, "private message text", after = null))
        assertEquals(listOf("public term"), remote.searchedQueries)
    }

    @Test
    fun `unavailable MLS routing fails closed before server search`() = runTest {
        mlsRemote.failure = IllegalStateException("No routing answer")
        val repository = repository()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            repository.searchMessages(conversationId, "private term", after = null))
        assertTrue(remote.searchedQueries.isEmpty())
    }

    @Test
    fun `designated direct E2EE search never exposes the query to the server`() = runTest {
        metadata.put(MetadataEntity(E2eeKeyManager.DESIGNATED_PREFIX + CONVERSATION, PEER))
        val repository = repository()

        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            repository.searchMessages(conversationId, "private term", after = null))
        assertTrue(remote.searchedQueries.isEmpty())
    }

    @Test
    fun localWebpStickerIsUploadedByteForByteThroughTheExistingMediaPath() = runTest {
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

        val request = remote.sentRequests.single()
        assertEquals(MessageKindDto.STICKER, request.kind)
        assertEquals(null, request.body)
        assertEquals(1, request.attachments.size)
        assertEquals(stickerBytes.toList(), media.objects.values.single().toList())
        assertTrue(latest.messages.single().content is MessageContent.Sticker)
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
        runCurrent()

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
        val request = remote.sentRequests.single()
        assertEquals(MessageKindDto.DOCUMENT, request.kind)
        assertEquals("Q3", request.body)
        assertEquals(path, request.attachments.single().path)
        assertEquals("report.pdf", request.attachments.single().fileName)
        val content = latest.messages.single().content as MessageContent.Document
        assertEquals(MediaSource.Remote(path), content.document.source)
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
        assertEquals(listOf("audio/ogg"), media.uploadedTypes)
        val request = remote.sentRequests.single()
        assertEquals(MessageKindDto.AUDIO_FILE, request.kind)
        assertEquals("Listen", request.body)
        assertEquals("Song.ogg", request.attachments.single().fileName)
        assertEquals(AUDIO_DURATION_MILLIS, request.attachments.single().durationMs)
        val content = latest.messages.single().content as MessageContent.AudioFile
        assertEquals(MediaSource.Remote(path), content.audio.source)
        assertEquals("Song.ogg", content.audio.fileName)
        assertEquals(AUDIO_DURATION_MILLIS, content.audio.durationMillis)
        assertEquals("Listen", content.caption)
        assertTrue(files.exists("picked/song.ogg"))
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

        val request = remote.sentRequests.single()
        assertEquals(MessageKindDto.MULTI_IMAGE, request.kind)
        assertEquals(listOf("0.jpg", "1.jpg", "2.jpg"), request.attachments.map { it.path.substringAfterLast('/') })
        assertEquals(3, (latest.messages.single().content as MessageContent.MultiImage).images.size)
        assertTrue(files.files.keys.none { it.startsWith(files.outboxDirectory("client-1")) })
    }

    @Test
    fun anUnverifiedFirstKeyCannotUploadMediaOrSendAndRequiresAUserRetry() = runTest {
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
        assertEquals(OutgoingMessageStatus.Failed(MessageError.VerificationRequired), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.stored.isEmpty())

        cryptoPlatform.setDeviceTrusted(
            DeviceFingerprint(UserId(PEER), "", cryptoPlatform.safetyNumberOf(key)!!), trusted = true,
        )
        runCurrent()
        assertTrue(remote.stored.isEmpty(), "verification never silently sends a queued draft")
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
        pinPeer(firstKey)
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
        pinPeer(firstKey)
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
    fun anEncryptedEditAndBallotAreBlockedUntilThePeerKeyIsVerifiedAgain() = runTest {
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

        val saved = LocalJson.decodeFromString(Delivery.serializer(),
            requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson)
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
        val saved = LocalJson.decodeFromString(Delivery.serializer(),
            requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson)
        assertNotNull(saved.sealedContent)
        assertEquals("old plaintext", remote.stored.single().body)

        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()
        assertEquals(listOf("client-1"), remote.sentClientIds, "never retry an incompatible row under the same id")

        // A subsequent page refresh must not hide the warning behind the older plaintext row.
        remote.changes.emit(Unit)
        runCurrent()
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
        assertFalse(repository.hasActiveGroupEncryption(conversationId))
        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/group.jpg", "group.jpg", 128, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(OutgoingMessageStatus.Failed(MessageError.EncryptionFailed), latest.outgoing.single().status)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(remote.sentClientIds.isEmpty())
        assertTrue(groupRemote.calls >= 2)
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
    fun aKnownDirectChatDoesNotNeedAGroupFlagToUseItsPreReleasePath() = runTest {
        val groupRemote = StubGroupRemote()
        val gate = GroupEncryptionGate(groupRemote, conversationKind = { "direct" })
        val repository = repository(groupGate = gate)
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("direct chat"))
        runCurrent()

        assertEquals("direct chat", remote.sentRequests.single().body)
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

        assertTrue(repository.hasActiveGroupEncryption(conversationId))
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
        val saved = LocalJson.decodeFromString(Delivery.serializer(),
            requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson)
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

        assertFalse(repository.requiresSealedSend(conversationId)) // Legacy text is still pre-release behavior.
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
    fun aDisabledGroupRetainsThePreReleaseTextPath() = runTest {
        val groupRemote = StubGroupRemote().apply { state = GroupEncryptionStateDto(enabled = false, epoch = 1) }
        val repository = repository(groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "group" }))
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Text("pre-release group text"))
        runCurrent()

        assertEquals("pre-release group text", remote.sentRequests.single().body)
        assertTrue(media.uploadedPaths.isEmpty())
        assertTrue(latest.outgoing.isEmpty())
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
        val attempted = LocalJson.decodeFromString(
            Delivery.serializer(), requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson,
        )
        assertTrue(attempted.sealedGroupIntent)
        assertTrue(attempted.mediaKeys.isNotEmpty())
    }

    @Test
    fun aKnownDirectChatCanStillUploadMediaWithTheGroupGatePresent() = runTest {
        val groupRemote = StubGroupRemote()
        val repository = repository(groupGate = GroupEncryptionGate(groupRemote, conversationKind = { "direct" }))
        observe(repository)
        files.files["picked/direct.jpg"] = ByteArray(64)

        repository.sendMessage(conversationId, MessageDraft.Images(
            listOf(LocalFile("picked/direct.jpg", "direct.jpg", 64, "image/jpeg")),
        ))
        runCurrent()

        assertEquals(listOf("image/jpeg"), media.uploadedTypes)
        assertEquals(1, remote.sentRequests.single().attachments.size)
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
        val attempted = LocalJson.decodeFromString(Delivery.serializer(), stored.deliveryJson)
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
        val attempted = LocalJson.decodeFromString(Delivery.serializer(), savedEntity.deliveryJson)
        assertNotNull(attempted.sealedContent)
        outboxDao.rows.value = outboxDao.rows.value + ("client-1" to savedEntity.copy(
            deliveryJson = LocalJson.encodeToString(Delivery.serializer(), attempted.copy(sealedContent = null)),
        ))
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
        assertTrue(attempted.deliveryJson.contains(firstKey), "recipient binding must be durable before the RPC")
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
        assertEquals(firstKey, LocalJson.decodeFromString(Delivery.serializer(),
            requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson).encryptedForPeerKey)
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
        val attempted = LocalJson.decodeFromString(Delivery.serializer(),
            requireNotNull(outboxDao.rows.value["client-1"]).deliveryJson)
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
        assertTrue(files.files.keys.none { it.startsWith(files.outboxDirectory("client-1")) })
    }

    /**
     * An edit of a message in an encrypted chat (ADR 0048 §2.3): the server has no body to write
     * into, so the device opens the row, puts the new text in and seals the whole content again —
     * same peer key, so the same two people can read it, and nobody else learns what changed.
     */
    @Test
    fun editingAnEncryptedMessageSendsANewCiphertextInsteadOfABody() = runTest {
        val peerKeyPair = cryptoPlatform.generateIdentityKeyPair()
        val peer = CryptoPlatform()
        peer.importKeyBundle(
            """{"version":1,"deviceId":"peer-device","publicKey":"${peerKeyPair.publicKey}",""" +
                """"privateKey":"${peerKeyPair.privateKey}","createdAt":"2026-10-26T00:00:00Z"}""",
        )
        pinPeer(peerKeyPair.publicKey)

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
        assertEquals(path, remote.sentRequests.single().attachments.single().path)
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
    }

    @Test
    fun locationIsSentWithoutUploads() = runTest {
        val repository = repository()
        observe(repository)

        repository.sendMessage(conversationId, MessageDraft.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        runCurrent()

        assertTrue(media.uploadedPaths.isEmpty())
        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), latest.messages.single().content)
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
    fun replyCarriesTheQuotedMessageToTheServerAndTheBubble() = runTest {
        val quoted = remote.storeFromPeer("Lunch?")
        val repository = repository()
        observe(repository)
        val reply = latest.messages.single().toReplyPreview()
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repository.sendMessage(conversationId, MessageDraft.Text("Yes"), replyTo = reply)
        runCurrent()
        assertEquals(reply, latest.outgoing.single().replyTo)

        gate.complete(Unit)
        runCurrent()
        assertEquals(quoted.id, remote.sentRequests.single().replyToId)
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
    fun deletingForEveryoneLeavesAPlaceholderAndDeletesTheFiles() = runTest {
        val repository = repository()
        observe(repository)
        files.files["picked/report.pdf"] = ByteArray(10)
        repository.sendMessage(conversationId, MessageDraft.Document(LocalFile("picked/report.pdf", "report.pdf", 10, null)))
        runCurrent()
        val message = latest.messages.single()
        val uploaded = remote.stored.single().attachments.map { it.storagePath }

        val result = repository.deleteMessageForEveryone(message.id)
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        assertEquals(MessageContent.Deleted, latest.messages.single().content)
        assertTrue(media.deletedPaths.containsAll(uploaded))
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
    fun `native MLS reactions update the shown message without touching the legacy reaction RPC`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> true },
            owner, backgroundScope, verifiedForSend = { _, _ -> true },
        )
        val repository = repository(mlsMessages = mls)
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("React through MLS"))
        runCurrent()
        val target = latest.messages.single().id
        assertEquals(AppResult.Success(Unit), repository.setReaction(target, "👍"))
        runCurrent()
        assertEquals(listOf(MessageReaction(UserId(ME), "👍")), latest.messages.single().reactions)
        assertEquals(AppResult.Success(Unit), repository.setReaction(target, null))
        runCurrent()
        assertTrue(latest.messages.single().reactions.isEmpty())
        assertEquals(3, relay.sent.size)
        assertTrue(remote.reactionAttempts.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `native MLS edit updates the shown message without invoking the plaintext edit RPC`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        var verified = true
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> verified },
            owner, backgroundScope, verifiedForSend = { _, _ -> verified },
        )
        val repository = repository(mlsMessages = mls, clock = object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-08T12:05:00Z")
        })
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Before edit"))
        runCurrent()
        val target = latest.messages.single().id
        verified = false
        assertEquals(AppResult.Failure(MessageError.VerificationRequired),
            repository.editMessage(target, "After edit"))
        verified = true
        assertEquals(AppResult.Success(Unit), repository.editMessage(target, "After edit"))
        runCurrent()
        assertEquals(listOf("After edit"), latest.texts())
        assertNotNull(latest.messages.single().editedAt)
        assertEquals(2, relay.sent.size)
        assertTrue(remote.editedBodies.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
    }

    @Test
    fun `native MLS delete for everyone makes a tombstone without the legacy delete RPC or Storage deletion`() = runTest {
        mlsRemote.protectedConversations += CONVERSATION
        val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
        val native = FakeMlsApplicationStore(ME, "alice-phone-01", groupId)
        val relay = FakeMlsApplicationRemote(ME, groupId)
        var verified = true
        val mls = MlsApplicationMessages(
            native, relay, MlsApplicationDelivery(native, relay, owner) { _, _ -> verified },
            owner, backgroundScope, verifiedForSend = { _, _ -> verified },
        )
        val repository = repository(mlsMessages = mls, clock = object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-08T12:05:00Z")
        })
        observe(repository)
        repository.sendMessage(conversationId, MessageDraft.Text("Confidential original"))
        runCurrent()
        val id = latest.messages.single().id
        verified = false
        assertEquals(AppResult.Failure(MessageError.VerificationRequired),
            repository.deleteMessageForEveryone(id))
        verified = true
        assertEquals(AppResult.Success(Unit), repository.deleteMessageForEveryone(id))
        runCurrent()
        assertEquals(MessageContent.Deleted, latest.messages.single().content)
        assertEquals(2, relay.sent.size)
        assertTrue(remote.deletionCalls.isEmpty())
        assertTrue(media.deletedPaths.isEmpty())
        assertTrue(messageDao.sortKeys(CONVERSATION).isEmpty())
        assertTrue(outboxDao.rows.value.isEmpty())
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
    fun `edit without a classified local message never sends text to the old RPC`() = runTest {
        val message = remote.storeFromPeer("Only on the server")
        val repository = repository()

        assertEquals(AppResult.Failure(MessageError.MessageNotFound),
            repository.editMessage(MessageId(message.id), "private edit text"))
        assertTrue(remote.editedBodies.isEmpty())
    }

    @Test
    fun `MLS edit never uses the plaintext legacy edit RPC`() = runTest {
        remote.storeFromPeer("A stale legacy row")
        val repository = repository()
        observe(repository)
        val id = latest.messages.single().id
        mlsRemote.protectedConversations += CONVERSATION

        assertEquals(AppResult.Failure(MessageError.EncryptionFailed),
            repository.editMessage(id, "private edit text"))
        assertTrue(remote.editedBodies.isEmpty())
    }

    @Test
    fun `reaction without a classified local message never sends an emoji to the old RPC`() = runTest {
        val message = remote.storeFromPeer("Not in the device database yet")
        val repository = repository()

        assertEquals(AppResult.Failure(MessageError.MessageNotFound),
            repository.setReaction(MessageId(message.id), "🔥"))
        assertTrue(remote.reactionAttempts.isEmpty())
    }

    @Test
    fun `MLS reaction never uses the plaintext legacy reaction RPC`() = runTest {
        remote.storeFromPeer("A stale legacy row")
        val repository = repository()
        observe(repository)
        val id = latest.messages.single().id
        mlsRemote.protectedConversations += CONVERSATION

        assertEquals(AppResult.Failure(MessageError.EncryptionFailed), repository.setReaction(id, "🔥"))
        assertTrue(remote.reactionAttempts.isEmpty())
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
        assertEquals(AppResult.Failure(MessageError.Network), repository.forwardMessage(id, targetId))
    }

    @Test
    fun forwardStoresTheCopyInTheWatchedTargetConversation() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        watch(repository, targetId)
        val source = latest.messages.single()

        val result = repository.forwardMessage(source.id, targetId)
        runCurrent()

        assertEquals(AppResult.Success(Unit), result)
        val copy = remote.stored.single { it.conversationId == TARGET }
        assertEquals("Look at this", copy.body)
        assertEquals(ME, copy.senderId)
        // The device watches the target, so the copy is on it at once, not at the next refresh.
        assertNotNull(messageDao.get(copy.id))
    }

    @Test
    fun aForwardIntoAChatTheDeviceDoesNotWatchArrivesWithItsPage() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        val source = latest.messages.single()

        assertEquals(AppResult.Success(Unit), repository.forwardMessage(source.id, targetId))
        runCurrent()

        // A lone row of a timeline the device has never paged would leave a gap in it: the copy
        // arrives with the page that opens the chat (§8.8).
        val copy = remote.stored.single { it.conversationId == TARGET }
        assertNull(messageDao.get(copy.id))
    }

    @Test
    fun aRetriedForwardAsksForTheSameMessageAgain() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        val source = latest.messages.single()
        remote.actionError = rejected

        assertEquals(AppResult.Failure(MessageError.Unknown), repository.forwardMessage(source.id, targetId))
        remote.actionError = null

        assertEquals(AppResult.Success(Unit), repository.forwardMessage(source.id, targetId))
        runCurrent()

        // One forward keeps its client id, so the server answers with the copy the first attempt
        // stored instead of storing a second one.
        val attempts = remote.forwarded.map { it.third }
        assertEquals(2, attempts.size)
        assertEquals(attempts.first(), attempts.last())
        assertEquals(1, remote.stored.count { it.conversationId == TARGET })
    }

    @Test
    fun forwardingTheSameMessageTwiceStoresTwoCopies() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        val source = latest.messages.single()

        repository.forwardMessage(source.id, targetId)
        repository.forwardMessage(source.id, targetId)
        runCurrent()

        // Two forwards are two messages: only the retry of one that failed reuses its id.
        val attempts = remote.forwarded.map { it.third }
        assertNotEquals(attempts.first(), attempts.last())
        assertEquals(2, remote.stored.count { it.conversationId == TARGET })
    }

    @Test
    fun aRefusedForwardLeavesTheStoredMessagesAlone() = runTest {
        remote.storeFromPeer("Look at this")
        val repository = repository()
        observe(repository)
        val source = latest.messages.single()
        remote.actionError = rejected

        assertEquals(AppResult.Failure(MessageError.Unknown), repository.forwardMessage(source.id, targetId))
        runCurrent()

        assertEquals(listOf("Look at this"), latest.texts())
        assertTrue(remote.stored.none { it.conversationId == TARGET })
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
    fun encryptedPollIsSealedAndVotesAreAuthenticatedAndTalliedLocally() = runTest {
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        cryptoPlatform.ensureIdentity()
        pinPeer(peer.identityOrNull()!!.publicKey)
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
        runCurrent()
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
        runCurrent()
        assertFalse((latest.messages.single().content as MessageContent.Poll).poll.votesAvailable)
        remote.encryptedBallots[peerIndex] = realPeerBallot

        remote.ballotFetchError = rejected
        remote.changes.emit(Unit)
        runCurrent()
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
        runCurrent()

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
        runCurrent()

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

    private companion object {
        const val MLS_OWNER = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee"
        const val MLS_PEER = "ffffffff-ffff-ffff-ffff-ffffffffffff"
        const val AUDIO_DURATION_MILLIS = 95_000L
    }
}
