@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.NoGroupRemote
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
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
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
        private val active = MutableStateFlow(true)
        override val isAppInForeground: StateFlow<Boolean> = active
        override fun setAppInForeground(isInForeground: Boolean) { active.value = isInForeground }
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
        packageSupply: MlsExistingDevicePackageSupply? = null,
        autoDevices: MlsDeviceAutoReconciler? = null,
        clock: Clock = Clock.System,
    ) = MlsWelcomeLifecycle(
        native = store,
        receiver = MlsInitialWelcomeReceiver(remote, store, owner),
        activation = MlsInitialActivation(remote, application, store, owner),
        intents = intentStore, owner = owner, identity = identity, network = network,
        liveUpdates = foreground, ioDispatcher = dispatcher,
        pendingMessages = pendingMessages, directChats = directChats,
        packageSupply = packageSupply, autoDevices = autoDevices, clock = clock,
    )

    @Test
    fun foregroundPassStartsDeviceOnlyReconciliationWithoutOpeningAChat() = runTest {
        val visited = mutableListOf<String>()
        val conversations = object : ConversationRemoteDataSource by FakeConversationRemote() {
            override suspend fun fetchMyConversations(
                before: ConversationCursorDto?, limit: Int, archived: Boolean,
            ): List<ConversationPreviewDto> = if (archived) emptyList() else listOf(
                ConversationPreviewDto(fixture.conversation, Instant.parse("2026-11-03T12:00:00Z")),
            )
        }
        val groups = object : GroupRemoteDataSource by NoGroupRemote() {
            override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
                emptyList()
        }
        val devices = MlsDeviceAutoReconciler(owner, conversations, groups,
            hasLocalGroup = { user, id -> user == fixture.bob && id == fixture.conversation },
            reconcileDevices = { id -> visited += id; MlsEpochRotationOutcome.AlreadyCurrent },
        )
        val coordinator = lifecycle(native, autoDevices = devices)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(listOf(fixture.conversation), visited)
        assertEquals(true, coordinator.synchronizeOnce()) // Archive page, no second device Commit.
        assertEquals(true, coordinator.synchronizeOnce()) // Group page, no second device Commit.
        assertEquals(listOf(fixture.conversation), visited)
    }

    @Test
    fun unreadableBootstrapQueueDoesNotStarveIndependentDeviceReconciliation() = runTest {
        val visited = mutableListOf<String>()
        val conversations = object : ConversationRemoteDataSource by FakeConversationRemote() {
            override suspend fun fetchMyConversations(
                before: ConversationCursorDto?, limit: Int, archived: Boolean,
            ): List<ConversationPreviewDto> = if (archived) emptyList() else listOf(
                ConversationPreviewDto(fixture.conversation, Instant.parse("2026-11-03T12:00:00Z")),
            )
        }
        val brokenBootstrap = object : MlsBootstrapIntentStore by intents {
            override suspend fun pending(ownerId: String, senderDeviceId: String): List<MlsPendingBootstrap> =
                error("Room bootstrap queue cannot be read")
        }
        val devices = MlsDeviceAutoReconciler(owner, conversations, NoGroupRemote(),
            hasLocalGroup = { user, id -> user == fixture.bob && id == fixture.conversation },
            reconcileDevices = { id -> visited += id; MlsEpochRotationOutcome.AlreadyCurrent })
        assertEquals(false, lifecycle(native, intentStore = brokenBootstrap,
            autoDevices = devices).synchronizeOnce())
        assertEquals(listOf(fixture.conversation), visited,
            "bootstrap refusal must not silently authorize it or starve other native groups")
    }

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
        val local = FakeMlsApplicationStore(fixture.alice, fixture.aliceDevice, fixture.groupId)
            .apply { localGroup = false }
        val store = FakeMlsSessionStore(initial, local, fixture.alice, fixture.aliceDevice)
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
            Dispatchers.Default, births, application = application,
            incoming = MlsInitialWelcomeReceiver(remote, store, owner))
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
    fun foregroundReplenishesSpentPackagesWithoutStarvingIncomingWelcomes() = runTest {
        val store = native
        val clock = object : Clock {
            var current = Instant.parse("2026-12-04T12:00:00Z")
            override fun now(): Instant = current
        }
        val calls = mutableListOf<Instant>()
        var result: MlsEnrollmentOutcome = MlsEnrollmentOutcome.Available(25)
        val supply = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome {
                assertEquals(fixture.bob, ownerId)
                assertEquals(fixture.bobDevice, deviceId)
                calls += now
                return result
            }
        }
        val coordinator = lifecycle(store, packageSupply = supply, clock = clock)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(1, calls.size)
        clock.current += 14.minutes
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(1, calls.size, "a healthy supply is not polled on each 15-second tick")

        // A lost publication response keeps exact native packages pending. Its one-minute
        // retry must not prevent this installation from joining a different valid chat.
        result = MlsEnrollmentOutcome.RetryExactPackages
        clock.current += 1.minutes
        val prepared = fixture.prepared()
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last()))
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements)
        assertEquals(1, initial.acceptCalls)
        assertEquals(2, calls.size)
        result = MlsEnrollmentOutcome.Available(25)
        clock.current += 30.seconds
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(2, calls.size, "do not spin on a failed package publication")
        clock.current += 30.seconds
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(3, calls.size)
        assertEquals(1, initial.acceptCalls, "a package retry never replays an ACKed Welcome")

        network.isOnline.value = false
        clock.current += 15.minutes
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(3, calls.size)
        network.isOnline.value = true
        store.enrolled = false
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(3, calls.size, "an absent vault never triggers signer enrollment")
    }

    @Test
    fun returningToForegroundOrOnlineRechecksPackagesWithoutWaitingFifteenMinutes() = runTest {
        var checks = 0
        val supply = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome {
                checks++
                return MlsEnrollmentOutcome.Available(25)
            }
        }
        lifecycle(native, packageSupply = supply,
            dispatcher = StandardTestDispatcher(testScheduler)).start(backgroundScope)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, checks, "an uninterrupted foreground tick should keep the healthy cache")

        foreground.setAppInForeground(false)
        runCurrent()
        foreground.setAppInForeground(true)
        runCurrent()
        assertEquals(2, checks, "a newly reopened app must check packages claimed in background")
        network.isOnline.value = false
        runCurrent()
        network.isOnline.value = true
        runCurrent()
        assertEquals(3, checks, "reconnect must also retry immediately, not after fifteen minutes")
    }

    @Test
    fun directAccountSwitchCancelsOldForegroundWorkAndStartsTheNewOwnerImmediately() = runTest {
        val bobStore = native
        val store = object : MlsNativeSessionStore by bobStore {
            override suspend fun isEnrolled(ownerId: String, deviceId: String): Boolean =
                ownerId == fixture.bob && deviceId == fixture.bobDevice ||
                    ownerId == fixture.alice && deviceId == fixture.aliceDevice
        }
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val supply = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome {
                started += ownerId
                if (ownerId == fixture.bob) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled += ownerId
                    }
                }
                return MlsEnrollmentOutcome.Available(25)
            }
        }
        lifecycle(store, packageSupply = supply,
            dispatcher = StandardTestDispatcher(testScheduler)).start(backgroundScope)
        runCurrent()
        assertEquals(listOf(fixture.bob), started)
        assertEquals(emptyList(), cancelled)
        owner.userId.value = fixture.alice // Both are online: the old Boolean active flag stayed true.
        runCurrent()
        assertEquals(listOf(fixture.bob), cancelled)
        assertEquals(listOf(fixture.bob, fixture.alice), started)
    }

    @Test
    fun hungPackagePublicationTimesOutWithoutBlockingAnIndependentWelcome() = runTest {
        val prepared = fixture.prepared()
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last()))
        val clock = object : Clock {
            var current = Instant.parse("2026-12-04T12:00:00Z")
            override fun now(): Instant = current
        }
        var calls = 0
        val supply = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome {
                calls++
                if (calls == 1) awaitCancellation()
                return MlsEnrollmentOutcome.Available(25)
            }
        }
        val reconciled = mutableListOf<String>()
        val conversations = object : ConversationRemoteDataSource by FakeConversationRemote() {
            override suspend fun fetchMyConversations(
                before: ConversationCursorDto?, limit: Int, archived: Boolean,
            ): List<ConversationPreviewDto> = if (archived) emptyList() else listOf(
                ConversationPreviewDto(fixture.conversation, clock.now()),
            )
        }
        val devices = MlsDeviceAutoReconciler(owner, conversations, NoGroupRemote(),
            hasLocalGroup = { user, id -> user == fixture.bob && id == fixture.conversation },
            reconcileDevices = { id -> reconciled += id; MlsEpochRotationOutcome.AlreadyCurrent })
        val coordinator = lifecycle(native, packageSupply = supply, autoDevices = devices, clock = clock)
        val first = async { coordinator.synchronizeOnce() }
        runCurrent()
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(false, first.isCompleted)
        assertEquals(1, calls)
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements,
            "an already-published Welcome must be joined and ACKed before replenishment hangs")
        assertEquals(1, initial.acceptCalls)
        assertEquals(listOf(fixture.conversation), reconciled,
            "a retained signer must reconcile newly enrolled devices before replenishment hangs")
        advanceTimeBy(45_000)
        runCurrent()
        assertEquals(false, first.await())
        assertEquals(45_000L, testScheduler.currentTime)

        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(1, calls, "a timed-out publication cannot spin on each foreground tick")
        clock.current += 1.minutes
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(2, calls)
        assertEquals(1, initial.acceptCalls, "a retry cannot re-ACK the joined conversation")
    }

    @Test
    fun replenishmentExceptionDoesNotStarveInboxButAnAccountSwitchStopsIt() = runTest {
        val prepared = fixture.prepared()
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last()))
        val unavailable = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome = error("Network failed while publishing packages")
        }
        assertEquals(false, lifecycle(native, packageSupply = unavailable).synchronizeOnce())
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements,
            "package publication failure must not starve a different Welcome")

        val nextConversation = "22222222-2222-2222-2222-222222222222"
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last())
            .copy(conversationId = nextConversation))
        val switching = object : MlsExistingDevicePackageSupply {
            override suspend fun refreshExisting(
                ownerId: String, deviceId: String, now: Instant,
            ): MlsEnrollmentOutcome {
                owner.userId.value = fixture.alice
                return MlsEnrollmentOutcome.Available(25)
            }
        }
        val coordinator = lifecycle(native, packageSupply = switching)
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(listOf(fixture.bobDevice, fixture.bobDevice), remote.acknowledgements,
            "both existing Welcomes are joined for Bob before package replenishment changes owner")
        assertEquals(fixture.alice, owner.userId.value)
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last())
            .copy(conversationId = "33333333-3333-3333-3333-333333333333"))
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(2, remote.acknowledgements.size,
            "a later sweep must never read the previous account's inbox")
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
