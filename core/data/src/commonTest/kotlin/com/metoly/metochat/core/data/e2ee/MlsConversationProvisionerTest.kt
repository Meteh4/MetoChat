@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import com.metoly.metochat.core.network.e2ee.MlsWelcomeRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** These fake stores exercise ordering only. They do not implement MLS or establish device trust. */
internal class MlsConversationProvisionerTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val creation = FakeCreation()
    private val directory = FakeMlsDirectory()
    private val welcome = FakeMlsWelcomeRemote()
    private val initial = FakeMlsNativeStore()
    private val localMessages = FakeMlsApplicationStore(
        fixture.alice, fixture.aliceDevice, fixture.groupId,
    ).apply { localGroup = false }
    private val native = FakeMlsSessionStore(initial, localMessages)
    private val application = FakeActivationState()
    private val intents = FakeMlsBootstrapIntentStore()
    private val births = FakeDirectBirths()
    private val identity = object : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            fixture.aliceDevice, "Test phone", DevicePlatform.ANDROID,
        )
    }

    private fun nativeGroupCanOpen() {
        val prepared = requireNotNull(initial.existing).prepared
        localMessages.localGroup = true
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            prepared.groupId, 1, prepared.membershipRevision, fixture.aliceDevice,
            prepared.roster, List(prepared.roster.size) { false },
        )
    }

    private fun provisioner(
        store: MlsNativeSessionStore? = native,
        withCoordinators: Boolean = true,
        setup: MlsRegisteredDeviceSetup? = null,
    ) = MlsConversationProvisioner(
        creation = creation,
        native = store,
        creator = if (store != null && withCoordinators) MlsInitialGroupCreator(
            directory, welcome, store, intents, owner,
        ) else null,
        activation = if (store != null && withCoordinators) MlsInitialActivation(
            welcome, application, store, owner,
        ) else null,
        intents = intents, owner = owner, identity = identity,
        ioDispatcher = kotlinx.coroutines.Dispatchers.Default, directBirths = births,
        registeredDevice = setup,
        application = application,
        incoming = if (store != null && withCoordinators) MlsInitialWelcomeReceiver(welcome, store, owner) else null,
    )

    @Test
    fun missingOrLockedNativeStoreNeverCreatesAConversation() = runTest {
        assertEquals(MlsCreationOutcome.Unavailable, provisioner(store = null).createDirect(fixture.bob))
        native.enrolled = false
        assertEquals(MlsCreationOutcome.Unavailable, provisioner().createDirect(fixture.bob))
        native.enrolled = true
        assertEquals(MlsCreationOutcome.Unavailable,
            provisioner(withCoordinators = false).createDirect(fixture.bob))
        assertEquals(emptyList(), creation.requests)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun immediateChatCreationWaitsForRegisteredOnboardingBeforeBirth() = runTest {
        native.enrolled = false
        val calls = mutableListOf<Pair<String, String>>()
        val setup = object : MlsRegisteredDeviceSetup {
            override suspend fun ensureForChat(ownerId: String, deviceId: String): MlsEnrollmentOutcome {
                calls += ownerId to deviceId
                assertEquals(emptyList(), creation.requests)
                native.enrolled = true
                return MlsEnrollmentOutcome.Available(25)
            }
        }
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
            nativeGroupCanOpen()
        }

        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner(setup = setup).createDirect(fixture.bob))
        assertEquals(listOf(fixture.alice to fixture.aliceDevice), calls)
        assertEquals(listOf(fixture.bob), creation.requests)
    }

    @Test
    fun uncertainOrIncompleteOnboardingNeverStartsRemoteBirth() = runTest {
        native.enrolled = false
        val setup = object : MlsRegisteredDeviceSetup {
            var outcome: MlsEnrollmentOutcome = MlsEnrollmentOutcome.RemoteUnavailable
            override suspend fun ensureForChat(ownerId: String, deviceId: String): MlsEnrollmentOutcome = outcome
        }
        val provisioner = provisioner(setup = setup)
        assertEquals(MlsCreationOutcome.RemoteUnavailable, provisioner.createDirect(fixture.bob))
        setup.outcome = MlsEnrollmentOutcome.Available(25)
        assertEquals(MlsCreationOutcome.Unavailable, provisioner.createDirect(fixture.bob))
        setup.outcome = MlsEnrollmentOutcome.SessionChanged
        assertEquals(MlsCreationOutcome.SessionChanged, provisioner.createDirect(fixture.bob))
        assertEquals(emptyList(), creation.requests)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun pendingWelcomeDoesNotReportASendableConversation() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), creation.requests)
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), welcome.claims)
        assertEquals(1, initial.prepareCalls)
        assertEquals(1, welcome.activated.size)
        // Retrying an idempotent born-MLS conversation must reuse its durable Welcome.
        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(1, initial.prepareCalls)
        assertEquals(2, welcome.claims.size)
    }

    @Test
    fun exactPublishedAndActivatedNativeGroupMayOpenComposer() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
            nativeGroupCanOpen()
        }
        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(4, initial.loadCalls) // Existing check, creation, activation, and post-activation reopen.
        assertEquals(2, welcome.claims.size)
        assertEquals(1, initial.prepareCalls)
        assertEquals(null, intents.saved) // No redundant activation attempts on cold start.
    }

    @Test
    fun initiatorReopensAnActiveDirectAfterRestartWithoutRepublishingTheWelcome() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
            nativeGroupCanOpen()
        }
        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(1, welcome.published.size)
        assertEquals(1, welcome.activated.size)

        // A fresh coordinator has no list/Room chat cache, but the same owner-bound native
        // group and activated relay persist. Initial-Welcome RPCs need not remain available.
        welcome.failPublish = true
        welcome.confirmed = null
        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(1, welcome.published.size)
        assertEquals(1, welcome.activated.size)
        assertEquals(1, initial.prepareCalls)
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))

        // A matching relay flag alone never permits opening a different native group.
        native.comparisonSnapshot = requireNotNull(native.comparisonSnapshot)
            .copy(groupId = "different-native-group")
        welcome.onPublish = {}
        assertEquals(MlsCreationOutcome.RemoteUnavailable,
            provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
    }

    @Test
    fun activatedDirectAtLaterEpochOpensBeforeReadingItsStaleInitialWelcome() = runTest {
        val original = MlsProtectedWelcome(fixture.alice, fixture.prepared())
        initial.existing = original
        // The initial epoch-1 outbox is still durable, but current directory pins/epoch have
        // moved on. Native rightly refuses to use that Welcome as a new bootstrap retry.
        initial.loadFailure = IllegalStateException("iOS MLS native status 7")
        localMessages.localGroup = true
        val successor = original.prepared.roster.map { member ->
            if (member.userId == fixture.bob) member.copy(revision = 2) else member
        } + original.prepared.roster.last().copy(
            revision = 2, deviceId = "bob-new-phone-02",
            signatureKey = "signature-bob-new-phone-02",
            credentialIdentity = "metochat:mls:v1:${fixture.bob}:bob-new-phone-02",
        )
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            fixture.groupId, 2, 4, fixture.aliceDevice, successor, List(successor.size) { false },
        )
        application.current = MlsConversationStateDto(true, fixture.groupId, 2, 4, successor)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)

        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(0, initial.loadCalls)
        assertEquals(original, initial.existing) // No native outbox, pin or ratchet is erased.
        assertEquals(null, intents.saved)
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(emptyList(), welcome.published)
        assertEquals(emptyList(), welcome.activated)
    }

    @Test
    fun pendingSuccessorDoesNotReplayOldWelcomeOrClaimReadiness() = runTest {
        val original = MlsProtectedWelcome(fixture.alice, fixture.prepared())
        initial.existing = original
        initial.loadFailure = IllegalStateException("iOS MLS native status 7")
        localMessages.localGroup = true
        // The relay still advertises its prior epoch until the new installation ACKs.
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
            original.prepared.roster, transitionPending = true)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)

        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(0, initial.loadCalls)
        assertEquals(original, initial.existing)
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId)
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(emptyList(), welcome.published)
    }

    @Test
    fun mismatchedCurrentTreeCannotBypassARefusedInitialWelcome() = runTest {
        val original = MlsProtectedWelcome(fixture.alice, fixture.prepared())
        initial.existing = original
        initial.loadFailure = IllegalStateException("iOS MLS native status 7")
        localMessages.localGroup = true
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            "wrong-native-group", 2, 4, fixture.aliceDevice, original.prepared.roster,
            List(original.prepared.roster.size) { false },
        )
        application.current = MlsConversationStateDto(true, fixture.groupId, 2, 4,
            original.prepared.roster)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)

        assertEquals(MlsCreationOutcome.Unavailable, provisioner().createDirect(fixture.bob))
        assertEquals(1, initial.loadCalls)
        assertEquals(original, initial.existing)
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId)
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun disabledInitialWelcomeStillRetriesItsExactPreparedWire() = runTest {
        val original = MlsProtectedWelcome(fixture.alice, fixture.prepared())
        initial.existing = original
        localMessages.localGroup = true
        application.current = MlsConversationStateDto(false, fixture.groupId, 1, 4,
            original.prepared.roster)
        welcome.confirmed = welcome.row(original.prepared)

        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(original, initial.existing)
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId)
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(listOf(original.prepared), welcome.published)
    }

    @Test
    fun enabledRelayNeverOpensAComposerWithoutTheInitiatorsNativeGroup() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
        }
        val setup = provisioner()
        assertEquals(MlsCreationOutcome.Unavailable, setup.createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(1, initial.prepareCalls)
        assertEquals(emptyList(), welcome.acknowledgements,
            "No recipient receipt is required to activate the sender")

        // A temporarily unavailable local opener may later reopen the SAME native attempt;
        // never claim another KeyPackage or fabricate a new Welcome to repair a lost vault.
        nativeGroupCanOpen()
        assertEquals(MlsCreationOutcome.Ready(fixture.conversation), setup.createDirect(fixture.bob))
        assertEquals(1, initial.prepareCalls)
        assertEquals(2, welcome.claims.size)
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
    }

    @Test
    fun anAlreadyActivatedNativeRecipientReopensTheSameDirectChatWithoutAnotherClaim() = runTest {
        val roster = fixture.prepared().roster
        localMessages.localGroup = true
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            fixture.groupId, 1, 4, fixture.aliceDevice, roster, List(roster.size) { false },
        )
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, roster)
        // The other installation won after our first attempt reserved only public Room IDs.
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)

        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(null, intents.saved)
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, directory.fetches)
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(emptyList(), welcome.acknowledgements)
    }

    @Test
    fun anotherInitiatorsWelcomeIsAcceptedBeforeTryingToCreateACompetingGroup() = runTest {
        val prepared = fixture.prepared()
        val peerRecipients = listOf(
            MlsWelcomeRecipientDto(fixture.alice, fixture.aliceDevice, "ref-alice-phone"),
            MlsWelcomeRecipientDto(fixture.alice, fixture.tablet, "ref-alice-tablet"),
        )
        welcome.fetched = fixture.received(prepared, prepared.recipients.last()).copy(
            senderId = fixture.bob, senderDeviceId = fixture.bobDevice,
            recipients = peerRecipients, packageRef = "ref-alice-phone",
        )
        initial.onAccept = { localMessages.localGroup = true }

        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(1, initial.acceptCalls)
        assertEquals(listOf(fixture.aliceDevice), welcome.acknowledgements)
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        val roster = prepared.roster
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            fixture.groupId, 1, 4, fixture.aliceDevice, roster, List(roster.size) { false },
        )
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, roster)
        assertEquals(MlsDirectBirthReplay.Complete, provisioner().resumeAllPending())
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun aMismatchedLocalGroupCannotOpenOrOverwriteTheActiveRelay() = runTest {
        val roster = fixture.prepared().roster
        localMessages.localGroup = true
        native.comparisonSnapshot = MlsNativeComparisonSnapshot(
            "different-native-group", 1, 4, fixture.aliceDevice, roster, List(roster.size) { false },
        )
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, roster)

        assertEquals(MlsCreationOutcome.UntrustedDirectory, provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun lostBirthReplyBeforeAnyBootstrapSurvivesRestartAndRecoversTheSameDirectChat() = runTest {
        creation.loseReply = true
        assertEquals(MlsCreationOutcome.RemoteUnavailable, provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(null, intents.saved)
        assertEquals(0, initial.prepareCalls)
        assertEquals(emptyList(), welcome.claims)
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
            nativeGroupCanOpen()
        }
        assertEquals(MlsDirectBirthReplay.Complete, provisioner().resumeAllPending())
        assertEquals(listOf(fixture.bob, fixture.bob), creation.requests)
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(null, intents.saved)
        assertEquals(1, initial.prepareCalls)
        assertEquals(1, intents.reservations)
    }

    @Test
    fun failedFirstDirectBirthDoesNotStrandTheSecondAndNeverUsesAnotherOwner() = runTest {
        val charlie = "55555555-5555-5555-5555-555555555555"
        creation.loseReply = true
        assertEquals(MlsCreationOutcome.RemoteUnavailable, provisioner().createDirect(fixture.bob))
        creation.loseReply = true
        assertEquals(MlsCreationOutcome.RemoteUnavailable, provisioner().createDirect(charlie))
        creation.failPeer = fixture.bob
        directory.rows = listOf(fixture.row(fixture.alice, fixture.aliceDevice, 2),
            fixture.row(fixture.alice, fixture.tablet, 2), fixture.row(charlie, "charlie-phone-01", 1))
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
            nativeGroupCanOpen()
        }
        assertEquals(MlsDirectBirthReplay.Incomplete, provisioner().resumeAllPending())
        assertEquals(listOf(fixture.bob), births.pending(fixture.alice, fixture.aliceDevice))
        assertEquals(listOf(fixture.bob, charlie, fixture.bob, charlie), creation.requests)
        creation.failPeer = null
        owner.userId.value = fixture.bob
        val calls = creation.requests.size
        assertEquals(MlsDirectBirthReplay.Incomplete, provisioner().resumeAllPending())
        assertEquals(calls, creation.requests.size)
        owner.userId.value = fixture.alice
        directory.rows = fixture.rows
        assertEquals(MlsDirectBirthReplay.Complete, provisioner().resumeAllPending())
        assertEquals(emptyList(), births.pending(fixture.alice, fixture.aliceDevice))
    }

    @Test
    fun directWelcomeCannotIncludeAnUnrequestedThirdPerson() = runTest {
        val third = "55555555-5555-5555-5555-555555555555"
        directory.rows = fixture.rows + fixture.row(third, "third-phone-01", 1)
        assertEquals(MlsCreationOutcome.Unavailable, provisioner().createDirect(fixture.bob))
        assertEquals(emptyList(), welcome.claims)
        assertEquals(0, initial.prepareCalls)
        assertEquals(1, intents.reservations) // Only a public retry ID; no package was claimed.
    }

    @Test
    fun untrustedDevicePinsPreventAnyKeyPackageClaim() = runTest {
        native.enrolled = true
        initial.trusted = false
        assertEquals(MlsCreationOutcome.UntrustedDirectory,
            provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), creation.requests) // Empty MLS-only ID, never legacy.
        assertEquals(emptyList(), welcome.claims)
        assertEquals(emptyList(), welcome.published)
    }

    @Test
    fun ownerChangeBeforeRpcCannotCreateAnotherAccountsChat() = runTest {
        native.onEnrollment = { owner.userId.value = fixture.bob }
        assertEquals(MlsCreationOutcome.SessionChanged,
            provisioner().createDirect(fixture.bob))
        assertEquals(emptyList(), creation.requests)
    }

    @Test
    fun ownerSwitchAfterDirectBirthRpcNeverPublishesItsWelcome() = runTest {
        creation.onRequest = { owner.userId.value = fixture.bob }
        assertEquals(MlsCreationOutcome.SessionChanged, provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), creation.requests)
        assertEquals(0, initial.prepareCalls)
        assertEquals(null, intents.saved)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(MlsDirectBirthReplay.Incomplete, provisioner().resumeAllPending())
        assertEquals(listOf(fixture.bob), creation.requests)
    }

    private inner class FakeCreation : MlsConversationCreationRemoteDataSource {
        val requests = mutableListOf<String>()
        var loseReply = false
        var failPeer: String? = null
        var onRequest: () -> Unit = {}
        override suspend fun createDirect(friendId: String): String {
            requests += friendId
            onRequest()
            if (friendId == failPeer) error("Direct birth temporarily unavailable")
            if (loseReply) {
                loseReply = false
                error("Server committed the direct birth but its reply was lost")
            }
            return if (friendId == fixture.bob) fixture.conversation
                else "22222222-2222-2222-2222-222222222222"
        }
        override suspend fun createGroup(memberIds: List<String>): String = error("Not used by direct creation")
        override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String =
            error("Not used by direct creation")
    }

    private inner class FakeDirectBirths : MlsDirectBirthIntentStore {
        private val peers = linkedSetOf<String>()
        override suspend fun reserve(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
            if (ownerId != fixture.alice || senderDeviceId != fixture.aliceDevice) return false
            peers += peerId
            return true
        }
        override suspend fun pending(ownerId: String, senderDeviceId: String): List<String> =
            if (ownerId == fixture.alice && senderDeviceId == fixture.aliceDevice) peers.toList()
            else emptyList()
        override suspend fun complete(ownerId: String, senderDeviceId: String, peerId: String): Boolean {
            if (ownerId != fixture.alice || senderDeviceId != fixture.aliceDevice) return false
            return peers.remove(peerId)
        }
    }

    private class FakeActivationState : MlsApplicationRemoteDataSource {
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
