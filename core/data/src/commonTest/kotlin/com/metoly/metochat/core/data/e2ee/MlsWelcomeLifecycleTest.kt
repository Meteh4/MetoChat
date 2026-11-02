@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Lifecycle tests only: fake native stores do not establish cryptographic correctness. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsWelcomeLifecycleTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.bob)
    private val remote = FakeMlsWelcomeRemote()
    private val initial = FakeMlsNativeStore()
    private val intents = FakeMlsBootstrapIntentStore()
    private val application = FakeApplication()
    private val network = FakeNetworkMonitor(true)
    private val foreground = object : LiveUpdatesRepository {
        override val isAppInForeground: StateFlow<Boolean> = MutableStateFlow(true)
        override fun setAppInForeground(isInForeground: Boolean) = Unit
    }
    private val deviceId get() = if (owner.userId.value == fixture.bob) fixture.bobDevice else fixture.aliceDevice
    private val identity = object : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            deviceId, "Test phone", DevicePlatform.ANDROID,
        )
    }
    private val native get() = FakeMlsSessionStore(initial,
        FakeMlsApplicationStore(owner.userId.value.orEmpty(), deviceId, fixture.groupId),
        owner.userId.value.orEmpty(), deviceId)

    private fun lifecycle(store: MlsNativeSessionStore,
        pendingMessages: MlsApplicationMessages? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        intentStore: MlsBootstrapIntentStore = intents,
        directChats: MlsConversationProvisioner? = null,
    ) = MlsWelcomeLifecycle(
        native = store,
        receiver = MlsInitialWelcomeReceiver(remote, store, owner),
        activation = MlsInitialActivation(remote, application, store, owner),
        intents = intentStore, owner = owner, identity = identity, network = network,
        liveUpdates = foreground, ioDispatcher = dispatcher,
        pendingMessages = pendingMessages, directChats = directChats,
    )

    @Test
    fun recipientOnlyAcknowledgesAfterNativeJoinAndRetriesAnUnknownReceipt() = runTest {
        val row = fixture.prepared()
        remote.inbox = listOf(fixture.received(row, row.recipients.last()))
        val coordinator = lifecycle(native)
        remote.rejectAck = true
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(1, initial.acceptCalls)
        remote.rejectAck = false
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(listOf(fixture.bobDevice, fixture.bobDevice), remote.acknowledgements)
        assertEquals(2, initial.acceptCalls)
    }

    @Test
    fun failedInvitationOnFirstPageDoesNotStarveTheNextPageOrGetDurablySkipped() = runTest {
        val prepared = fixture.prepared()
        val invitations = (51 downTo 1).map { index ->
            fixture.received(prepared, prepared.recipients.last()).copy(
                conversationId = "${index.toString().padStart(8, '0')}-1111-1111-1111-111111111111",
                packageRef = if (index == 51) "invalid-ref" else "ref-bob",
            )
        }
        remote.inbox = invitations
        val coordinator = lifecycle(native)
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(50, initial.acceptCalls) // Including the one beyond the bad Welcome's page.
        assertEquals(50, remote.acknowledgements.size)
        assertEquals(false, coordinator.synchronizeOnce()) // Retry the unacknowledged first chat.
        assertEquals(50, initial.acceptCalls) // Successful chats are gone from the server inbox.
        assertEquals(50, remote.acknowledgements.size)
    }

    @Test
    fun aMissingSenderIntentDoesNotPreventAnIndependentPreparedGroupFromActivating() = runTest {
        owner.userId.value = fixture.alice
        val prepared = fixture.prepared()
        initial.existing = MlsProtectedWelcome(fixture.alice, prepared)
        remote.confirmed = remote.row(prepared)
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, prepared.roster)
        val missingConversation = "22222222-2222-2222-2222-222222222222"
        var completed = false
        val twoIntents = object : MlsBootstrapIntentStore by intents {
            override suspend fun pending(ownerId: String, senderDeviceId: String) = listOf(
                MlsPendingBootstrap(missingConversation, fixture.bootstrap),
                MlsPendingBootstrap(fixture.conversation, fixture.bootstrap),
            )
            override suspend fun complete(
                ownerId: String, conversationId: String, senderDeviceId: String, bootstrapId: String,
            ): Boolean {
                completed = conversationId == fixture.conversation && bootstrapId == fixture.bootstrap
                return completed
            }
        }
        assertEquals(false, lifecycle(native, intentStore = twoIntents).synchronizeOnce())
        assertEquals(true, completed)
        assertEquals(listOf(fixture.aliceDevice), remote.activated)
        assertEquals(emptyList(), remote.claims) // A bad intent cannot start a NEW KeyPackage claim.
    }

    @Test
    fun foregroundRecoversDirectBirthWhoseRpcReplyWasLostBeforeRoomBootstrap() = runTest {
        owner.userId.value = fixture.alice
        val store = native
        val births = object : MlsDirectBirthIntentStore {
            var peer: String? = null
            override suspend fun reserve(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
                if (ownerId != fixture.alice || senderDeviceId != fixture.aliceDevice) return false
                peer = peerId
                return true
            }
            override suspend fun pending(ownerId: String, senderDeviceId: String): List<String> =
                if (ownerId == fixture.alice && senderDeviceId == fixture.aliceDevice) listOfNotNull(peer)
                else emptyList()
            override suspend fun complete(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
                if (ownerId != fixture.alice || senderDeviceId != fixture.aliceDevice || peer != peerId) {
                    return false
                }
                peer = null
                return true
            }
        }
        var requests = 0
        val creation = object : MlsConversationCreationRemoteDataSource {
            override suspend fun createDirect(friendId: String): String {
                assertEquals(fixture.bob, friendId)
                requests++
                if (requests == 1) error("Server committed, reply lost")
                return fixture.conversation
            }
            override suspend fun createGroup(memberIds: List<String>): String = error("not legacy")
            override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String =
                error("not named")
        }
        val provisioner = MlsConversationProvisioner(creation, store,
            MlsInitialGroupCreator(FakeMlsDirectory(), remote, store, intents, owner),
            MlsInitialActivation(remote, application, store, owner), intents, owner, identity,
            Dispatchers.Default, births)
        assertEquals(MlsCreationOutcome.RemoteUnavailable, provisioner.createDirect(fixture.bob))
        assertEquals(fixture.bob, births.peer)
        assertEquals(null, intents.saved)
        remote.onPublish = { remote.confirmed = remote.row(requireNotNull(initial.existing).prepared) }
        remote.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
        }
        assertEquals(true, lifecycle(store, directChats = provisioner).synchronizeOnce())
        assertEquals(2, requests)
        assertEquals(null, births.peer)
        assertEquals(null, intents.saved)
        assertEquals(1, initial.prepareCalls)
    }

    @Test
    fun originalSenderRetriesExactDurableBootstrapAfterOtherDevicesJoin() = runTest {
        owner.userId.value = fixture.alice
        val prepared = fixture.prepared()
        initial.existing = MlsProtectedWelcome(fixture.alice, prepared)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)
        remote.confirmed = remote.row(prepared)
        val coordinator = lifecycle(native)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId) // Other devices not ready.
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, prepared.roster)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(null, intents.saved)
        assertEquals(emptyList(), remote.claims) // No re-encryption, no new KeyPackage claim.
        assertEquals(emptyList(), remote.published)
    }

    @Test
    fun invalidIncomingWelcomeDoesNotBlockSeparateSenderActivation() = runTest {
        owner.userId.value = fixture.alice
        val prepared = fixture.prepared()
        initial.existing = MlsProtectedWelcome(fixture.alice, prepared)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)
        remote.confirmed = remote.row(prepared)
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last())) // Not for Alice.
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, prepared.roster)
        assertEquals(false, lifecycle(native).synchronizeOnce())
        assertEquals(null, intents.saved) // Independent owner/device activation still progresses.
        assertEquals(emptyList(), remote.acknowledgements)
    }

    @Test
    fun foregroundTickRetriesOnlyThePreviouslyCommittedNativeOutbox() = runTest {
        val clientId = "99999999-9999-9999-9999-999999999999"
        val messagesNative = FakeMlsApplicationStore(fixture.bob, fixture.bobDevice, fixture.groupId)
        val messagesRemote = FakeMlsApplicationRemote(fixture.bob, fixture.groupId).apply {
            current = MlsConversationStateDto(true, fixture.groupId, 1, 1, listOf(
                com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto(fixture.bob, 1,
                    fixture.bobDevice, "pinned-test-key", "test")))
        }
        val content = SealedContent.encodeMls(MessageContent.Text("durably prepared"),
            SealedContent.Context(fixture.conversation, clientId))
        messagesNative.prepareContent(fixture.bob, fixture.conversation, clientId, content,
            requireNotNull(messagesRemote.current))
        val verified: suspend (String, String) -> Boolean = { user, chat ->
            user == fixture.bob && chat == fixture.conversation
        }
        val messages = MlsApplicationMessages(messagesNative, messagesRemote,
            MlsApplicationDelivery(messagesNative, messagesRemote, owner, verified),
            owner, backgroundScope, verifiedForSend = verified)
        var connectedToRelay = false
        messagesRemote.onSend = { if (!connectedToRelay) error("simulated lost reply") }
        lifecycle(native, pendingMessages = messages,
            dispatcher = StandardTestDispatcher(testScheduler)).start(backgroundScope)
        runCurrent()
        assertEquals(1, messagesNative.pending(fixture.bob).size)
        assertEquals(1, messagesNative.prepareCalls)
        connectedToRelay = true
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(emptyList(), messagesNative.pending(fixture.bob))
        assertEquals(1, messagesNative.prepareCalls, "a tick must NEVER stage another native wire")
        assertEquals(2, messagesRemote.sent.size)
        assertEquals(messagesRemote.sent.first(), messagesRemote.sent.last(), "the exact wire is retried")
    }

    @Test
    fun missingEnrollmentOrNetworkNeverProcessesInboxOrActivates() = runTest {
        val row = fixture.prepared()
        remote.inbox = listOf(fixture.received(row, row.recipients.last()))
        val store = native
        store.enrolled = false
        val coordinator = lifecycle(store)
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(emptyList(), remote.acknowledgements)
        store.enrolled = true
        network.isOnline.value = false
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(0, initial.acceptCalls)
    }

    private class FakeApplication : MlsApplicationRemoteDataSource {
        var current: MlsConversationStateDto? = null
        override suspend fun state(conversationId: String): MlsConversationStateDto? = current
        override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto = error("unused")
        override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? = error("unused")
        override suspend fun fetch(
            conversationId: String, beforeCreatedAt: Instant?, beforeId: String?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
        override suspend fun fetchAfter(
            conversationId: String, afterDeliveryOrder: Long?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
    }
}
