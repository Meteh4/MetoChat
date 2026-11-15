@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.PEER
import com.metoly.metochat.core.data.e2ee.MessageMetadataProtector
import com.metoly.metochat.core.data.e2ee.OutboxPayloadProtector
import com.metoly.metochat.core.data.e2ee.ProtectedRecordStore
import com.metoly.metochat.core.data.e2ee.RecordTestVault
import com.metoly.metochat.core.data.e2ee.VaultForTest
import com.metoly.metochat.core.data.e2ee.WrappingKeyVault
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
import com.metoly.metochat.core.model.user.UserId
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
    private val recordVault = RecordTestVault.store()
    private val recordStore = ProtectedRecordStore(WrappingKeyVault(VaultForTest(recordVault), recordVault), CryptoPlatform())
    private val outboxProtector = OutboxPayloadProtector(recordStore)
    private val metadataProtector = MessageMetadataProtector(recordStore)
    private val cryptoPlatform = CryptoPlatform()
    private val deviceKeys = FakeDeviceKeyRemoteDataSource()
    private val network = FakeNetworkMonitor()
    private val timelines = mutableListOf<MessageTimeline>()

    private fun e2eeManager(scope: CoroutineScope) = E2eeKeyManager(
        crypto = cryptoPlatform,
        deviceKeys = deviceKeys,
        conversationOf = { null },
        metadata = metadata,
        owner = owner,
        applicationScope = scope,
    )

    private fun TestScope.createRepository(): OfflineFirstMessageRepository =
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
            outbox = OutboxWriter(outboxDao, owner, outboxProtector, backgroundScope),
            metadataProtector = metadataProtector,
            owner = owner,
            network = network,
            applicationScope = backgroundScope,
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(0)
            },
            newClientId = { "client-link-1" },
        )

    /** Link-preview sends use the same pinned direct-chat boundary as the message repository tests. */
    private suspend fun verifyDirectChat() {
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to peerKey)
        metadata.put(MetadataEntity(E2eeKeyManager.PEER_ACCOUNT_PREFIX + CONVERSATION, PEER))
        metadata.put(MetadataEntity(E2eeKeyManager.PEER_KEY_PREFIX + CONVERSATION, peerKey))
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        cryptoPlatform.ensureIdentity()
        val safetyNumber = requireNotNull(cryptoPlatform.safetyNumberOf(peerKey))
        cryptoPlatform.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", safetyNumber), trusted = true)
    }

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
    fun `sending with dismissed preview suppresses background unfurl while optimistic preview populates immediately`() = runTest {
        verifyDirectChat()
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

        // TEMP PROBE for AUDIT-297 — reverted by the commit that carries the real fix; do not ship.
        // Three mechanisms can leave `messages` empty at the assertion below, and their cures differ,
        // so this prints which one it is instead of letting the next change guess: (a) the delivery job
        // had not finished its confirm yet (outgoing still holds the row as Sending), (b) the confirmed
        // row is in Room but outside the pager's window (outgoing empty, window flags off), (c) the
        // confirm path refused the echo (outgoing holds it as Failed with a typed reason).
        val probeFrame = timelines.last()
        error(
            "PROBE timelines=${timelines.size}" +
                " messages=${probeFrame.messages.size}" +
                " outgoing=${probeFrame.outgoing.map { it.clientId.value to it.status.toString() }}" +
                " isLoaded=${probeFrame.isLoaded} hasOlder=${probeFrame.hasOlderMessages}" +
                " fetches=${remote.fetchCount} serverRows=${remote.stored.size}" +
                " sent=${remote.sentClientIds}" +
                // The discriminator: is the confirmed row in the local store at all, and under which
                // conversation? Absent -> the "stored first" write did not land. Present with another
                // conversationId -> the row is written but the window filters it out. Present and
                // correct -> the emission never reached the timeline, which is a harness question.
                " frames=${timelines.map { it.messages.size to it.outgoing.size }}" +
                " dao=${messageDao.rows.value.map { (_, row) -> row.conversationId to row.sentAtMicros }}",
        )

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
        verifyDirectChat()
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

        // Sealed sends do not expose the composer flag to the server; the repository applies it
        // locally by skipping the background unfurl trigger.
        assertEquals(1, remote.sentDirectRequests.size)
        assertTrue(remote.unfurledMessageIds.isEmpty())
    }
}
