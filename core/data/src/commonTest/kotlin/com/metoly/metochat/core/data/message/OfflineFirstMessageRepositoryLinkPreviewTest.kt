@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.CONVERSATION
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.ME
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstMessageRepositoryLinkPreviewTest {

    private val conversationId = ConversationId(CONVERSATION)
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
    private val timelines = mutableListOf<MessageTimeline>()

    private fun e2eeManager(scope: CoroutineScope) = E2eeKeyManager(
        crypto = cryptoPlatform,
        deviceKeys = deviceKeys,
        conversationOf = { null },
        metadata = metadata,
        owner = owner,
        applicationScope = scope,
    )

    private fun TestScope.createRepository(
        groupGate: GroupEncryptionGate? = null,
        legacyWriteFixturesEnabled: Boolean = true,
    ): OfflineFirstMessageRepository =
        OfflineFirstMessageRepository(
            remote = remote,
            media = media,
            crypto = cryptoPlatform,
            e2ee = e2eeManager(backgroundScope),
            preparer = MessagePreparer(
                files = files,
                imageCompressor = PassThroughImageCompressor,
                videoInspector = FakeVideoInspector(),
                audioInspector = { 1_000L },
                ioDispatcher = StandardTestDispatcher(testScheduler),
                videoTranscoder = NoVideoTranscoder,
            ),
            files = files,
            messages = messageDao,
            pagingStates = pagingStates,
            metadata = metadata,
            transactions = ImmediateTransactions,
            outbox = OutboxWriter(outboxDao, owner, backgroundScope),
            owner = owner,
            network = network,
            applicationScope = backgroundScope,
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(0)
            },
            groupGate = groupGate,
            mlsRouting = MlsRoutingGate(mlsRemote, owner),
            newClientId = { "client-link-1" },
            legacyWriteFixturesEnabled = legacyWriteFixturesEnabled,
        )

    @Test
    fun `unfurlLink caches server result in memory and clears cache on sign-out`() = runTest {
        val repository = createRepository()
        remote.unfurlResponses["https://kotlinlang.org"] = LinkPreviewDto(
            url = "https://kotlinlang.org/",
            domain = "kotlinlang.org",
            title = "Kotlin Programming Language",
        )

        val first = repository.unfurlLink("https://kotlinlang.org", conversationId)
        val second = repository.unfurlLink("https://kotlinlang.org", conversationId)

        assertEquals(listOf("https://kotlinlang.org"), remote.unfurledUrls)
        assertEquals("Kotlin Programming Language", (first as AppResult.Success).data?.title)
        assertEquals(first, second)

        owner.userId.value = "other-user"
        runCurrent()
        repository.unfurlLink("https://kotlinlang.org", conversationId)
        assertEquals(2, remote.unfurledUrls.size)
    }

    @Test
    fun `repository never sends an encrypted chat URL to the preview server even after a cache hit`() = runTest {
        val repository = createRepository()
        val url = "https://kotlinlang.org/private"
        remote.unfurlResponses[url] = LinkPreviewDto(url = url, domain = "kotlinlang.org", title = "Public card")
        assertEquals("Public card", (repository.unfurlLink(url, conversationId) as AppResult.Success).data?.title)
        assertEquals(listOf(url), remote.unfurledUrls)

        metadata.put(MetadataEntity(E2eeKeyManager.DESIGNATED_PREFIX + conversationId.value, "peer"))
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        metadata.delete(E2eeKeyManager.DESIGNATED_PREFIX + conversationId.value)
        metadata.put(MetadataEntity(E2eeKeyManager.PEER_KEY_PREFIX + conversationId.value, "pinned-public-key"))
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        assertEquals(listOf(url), remote.unfurledUrls)
    }

    @Test
    fun `MLS-from-birth URL never reaches the server even after a legacy preview cache hit`() = runTest {
        val repository = createRepository()
        val url = "https://kotlinlang.org/private"
        remote.unfurlResponses[url] = LinkPreviewDto(url = url, domain = "kotlinlang.org", title = "Public card")
        assertEquals("Public card", (repository.unfurlLink(url, conversationId) as AppResult.Success).data?.title)
        mlsRemote.protectedConversations += CONVERSATION
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        assertEquals(listOf(url), remote.unfurledUrls)
        assertTrue(mlsRemote.checked.size >= 2)
    }

    @Test
    fun `group preview never sends a URL even during legacy-to-encrypted rollout`() = runTest {
        var state: GroupEncryptionStateDto? = null
        val remoteGroup = object : GroupKeyRemoteDataSource {
            override suspend fun fetchState(groupId: String): GroupEncryptionStateDto? = state
            override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> = emptyList()
            override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) = Unit
            override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> = emptyList()
        }
        val repository = createRepository(GroupEncryptionGate(remoteGroup, conversationKind = { "group" }))
        val url = "https://kotlinlang.org/private"
        remote.unfurlResponses[url] = LinkPreviewDto(url = url, domain = "kotlinlang.org", title = "Public card")

        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        state = GroupEncryptionStateDto(enabled = false, epoch = 1)
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        state = GroupEncryptionStateDto(enabled = true, epoch = 2)
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, conversationId))
        assertTrue(remote.unfurledUrls.isEmpty())
        assertEquals(AppResult.Success(null), repository.unfurlLink(url, null))

        // A known plaintext direct chat still gets a preview; it needs no group-state RPC.
        val direct = createRepository(GroupEncryptionGate(remoteGroup, conversationKind = { "direct" }))
        assertEquals("Public card", (direct.unfurlLink(url, conversationId) as AppResult.Success).data?.title)
        assertEquals(listOf(url), remote.unfurledUrls)
    }

    @Test
    fun `sending with dismissed preview suppresses background unfurl while optimistic preview populates immediately`() = runTest {
        val repository = createRepository()
        backgroundScope.launch {
            repository.observeMessages(conversationId).collect { result ->
                result.getOrNull()?.let { timelines += it }
            }
        }
        runCurrent()

        // Gate the send to inspect optimistic state while in flight:
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate
        val preview = LinkPreview(
            url = "https://kotlinlang.org/",
            domain = "kotlinlang.org",
            title = "Kotlin",
        )
        repository.sendMessage(
            conversationId,
            MessageDraft.Text(
                text = "https://kotlinlang.org",
                suppressLinkPreview = false,
                linkPreview = preview,
            ),
        )
        runCurrent()
        assertEquals(preview, timelines.last().outgoing.single().linkPreview)

        val expectedId = FakeMessageRemoteDataSource.uuid(1)
        remote.messageUnfurlResponses[expectedId] = LinkPreviewDto(
            url = "https://kotlinlang.org/",
            domain = "kotlinlang.org",
            title = "Kotlin Programming Language",
        )
        gate.complete(Unit)
        runCurrent()

        // Zero-flicker commit invariant (G-03): optimistic card stays visible at t=0ms before server unfurl lands.
        assertEquals("Kotlin", timelines.last().messages.single().linkPreview?.title)

        advanceTimeBy(3_000)
        runCurrent()

        assertEquals("Kotlin Programming Language", timelines.last().messages.single().linkPreview?.title)

        // Deleting for everyone wipes local link_preview immediately:
        repository.deleteMessageForEveryone(MessageId(expectedId))
        runCurrent()
        assertNull(timelines.last().messages.single().linkPreview)
    }

    @Test
    fun `suppressLinkPreview forwards flag to send_message and skips background unfurl trigger`() = runTest {
        val repository = createRepository()
        backgroundScope.launch {
            repository.observeMessages(conversationId).collect { result ->
                result.getOrNull()?.let { timelines += it }
            }
        }
        runCurrent()

        repository.sendMessage(
            conversationId,
            MessageDraft.Text(
                text = "https://kotlinlang.org",
                suppressLinkPreview = true,
            ),
        )
        advanceTimeBy(3_000)
        runCurrent()

        assertTrue(remote.sentRequests.single().suppressLinkPreview)
        assertTrue(remote.unfurledMessageIds.isEmpty())
    }
}
