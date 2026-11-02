@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

/** Integration ordering with test doubles, NOT cryptographic evidence or a platform build. */
internal class MlsNamedGroupCreationTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val directory = FakeMlsDirectory()
    private val welcome = FakeMlsWelcomeRemote()
    private val initial = FakeMlsNativeStore()
    private val application = FakeApplicationRemote()
    private val intents = FakeMlsBootstrapIntentStore()
    private val native = FakeTitleSession(FakeMlsSessionStore(initial,
        FakeMlsApplicationStore(fixture.alice, fixture.aliceDevice, fixture.groupId)), fixture.alice)
    private val creation = FakeBirth()
    private val identity = object : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo =
            LocalDeviceInfo(fixture.aliceDevice, "Test phone", DevicePlatform.ANDROID)
    }
    private var admin = true
    private var sendResult: MlsTextSendOutcome = MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
    private var readbackResult: MlsTitleReadbackOutcome = MlsTitleReadbackOutcome.NotPrepared
    private val readbacks = mutableListOf<MlsGroupTitleIntent>()
    private val sent = mutableListOf<MlsGroupTitleIntent>()

    private fun coordinator(store: MlsNativeSessionStore? = native) = MlsNamedGroupCreation(
        creation = creation, native = store,
        creator = store?.let { MlsInitialGroupCreator(directory, welcome, it, intents, owner) },
        activation = store?.let { MlsInitialActivation(welcome, application, it, owner) },
        intents = intents, owner = owner, identity = identity, ioDispatcher = Dispatchers.Default,
        isCurrentAdmin = { user, _ -> admin && user == owner.userId.value },
        confirmTitle = { intent, user ->
            check(user == fixture.alice)
            readbacks += intent
            when (readbackResult) {
                is MlsTitleReadbackOutcome.Confirmed -> {
                    native.acked = true
                    native.adminAtSend = true
                }
                MlsTitleReadbackOutcome.Failed(MessageError.ActionNotAllowed) -> {
                    native.acked = true
                    native.adminAtSend = false
                }
                else -> Unit
            }
            readbackResult
        },
        sendTitle = { intent, user ->
            check(user == fixture.alice)
            sent += intent
            if (sendResult is MlsTextSendOutcome.Confirmed) native.acked = true
            sendResult
        },
    )

    private fun enableWhenActivated() {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
        }
    }

    @Test
    fun lockedVaultAndMalformedInputNeverCreateAnUntitledGroup() = runTest {
        assertEquals(MlsNamedGroupOutcome.Unavailable,
            coordinator(store = null).create("Private family", listOf(fixture.bob)))
        native.enrolled = false
        assertEquals(MlsNamedGroupOutcome.Unavailable,
            coordinator().create("Private family", listOf(fixture.bob)))
        native.enrolled = true
        assertEquals(MlsNamedGroupOutcome.InvalidRequest,
            coordinator().create("  ", listOf(fixture.bob)))
        assertEquals(MlsNamedGroupOutcome.InvalidRequest,
            coordinator().create("Private family", listOf(fixture.bob, fixture.bob)))
        assertEquals(emptyList(), creation.requests)
        assertNull(native.intent)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun unknownBirthResponseAndWaitingWelcomeRetryOneIdWithoutLeakingName() = runTest {
        creation.loseFirstResponse = true
        val named = coordinator()
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            named.create("Private family", listOf(fixture.bob)))
        val pending = requireNotNull(native.intent)
        assertEquals(1, native.reservations)
        assertTrue("Private family" !in pending.toString())
        assertEquals(listOf(pending.conversationId to listOf(fixture.bob)), creation.requests)
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        assertEquals(MlsNamedGroupOutcome.WaitingForOtherDevices(pending.conversationId), named.resumePending())
        assertEquals(2, creation.requests.size)
        assertEquals(1, initial.prepareCalls)
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), welcome.claims)
        assertTrue(sent.isEmpty())
        assertEquals(pending, native.intent)
        enableWhenActivated()
        assertEquals(MlsNamedGroupOutcome.VerificationRequired(pending.conversationId), named.resumePending())
        assertEquals(1, initial.prepareCalls)
        assertEquals(listOf(pending), sent)
        assertEquals(0, native.completions)
        assertEquals(pending, native.intent) // Send gate cannot report creation as successful.
        assertEquals(listOf(pending.conversationId).distinct(), creation.requests.map { it.first }.distinct())
    }

    @Test
    fun extraOrMissingDirectoryMemberCannotReceiveTheSelectedGroupsWelcome() = runTest {
        val third = "55555555-5555-5555-5555-555555555555"
        directory.rows = fixture.rows + fixture.row(third, "third-phone-01", 1)
        val named = coordinator()
        assertEquals(MlsNamedGroupOutcome.Unavailable, named.create("Family", listOf(fixture.bob)))
        val pending = requireNotNull(native.intent)
        assertEquals(emptyList(), welcome.claims)
        assertEquals(0, initial.prepareCalls)
        directory.rows = fixture.rows.filterNot { it.userId == fixture.bob }
        assertEquals(MlsNamedGroupOutcome.Unavailable, named.resumePending())
        assertEquals(emptyList(), welcome.claims)
        directory.rows = fixture.rows
        enableWhenActivated()
        assertEquals(MlsNamedGroupOutcome.VerificationRequired(pending.conversationId), named.resumePending())
        assertEquals(1, initial.prepareCalls)
        assertEquals(pending, native.intent)
    }

    @Test
    fun aCrashDuringPartialPackageClaimsResumesOneBootstrapAndOneGroup() = runTest {
        welcome.failClaimDevice = fixture.bobDevice
        val first = coordinator()
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            first.create("Family", listOf(fixture.bob)))
        val pending = requireNotNull(native.intent)
        assertNull(initial.existing) // Nothing to activate yet; Room holds the bootstrap ID.
        val reservedBootstrap = requireNotNull(intents.saved).bootstrapId
        welcome.failClaimDevice = null
        enableWhenActivated()
        val restarted = coordinator() // Recreate the Kotlin coordinator, not the native vault.
        assertEquals(MlsNamedGroupOutcome.VerificationRequired(pending.conversationId), restarted.resumePending())
        assertEquals(listOf(pending.conversationId, pending.conversationId), creation.requests.map { it.first })
        assertTrue(welcome.claimBootstrapIds.all { it == reservedBootstrap })
        assertEquals(1, initial.prepareCalls)
        assertEquals(1, native.reservations)
        assertEquals(pending, native.intent)
    }

    @Test
    fun ackWithoutHistoricalAdminCannotClearTheGroupTitleIntent() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        native.adminAtSend = false
        val named = coordinator()
        val outcome = named.create("Family", listOf(fixture.bob))
        val pending = requireNotNull(native.intent)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(pending.conversationId), outcome)
        assertEquals(0, native.completions)
        assertEquals(listOf(pending), sent)
    }

    @Test
    fun demotionOrUnknownDeliveryCannotClearTheTitleButExactAckCan() = runTest {
        enableWhenActivated()
        val named = coordinator()
        admin = false
        val denied = assertIs<MlsNamedGroupOutcome.PermissionDenied>(named.create("Family", listOf(fixture.bob)))
        assertEquals(MlsNamedGroupOutcome.PermissionDenied, denied)
        val pending = requireNotNull(native.intent)
        assertTrue(sent.isEmpty())
        admin = true
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(pending.conversationId), named.resumePending())
        assertEquals(pending.clientId, sent.single().clientId)
        assertEquals(pending, native.intent)
        assertEquals(0, native.completions)
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        assertEquals(MlsNamedGroupOutcome.Ready(pending.conversationId), named.resumePending())
        assertEquals(listOf(pending.clientId, pending.clientId), sent.map { it.clientId })
        assertNull(native.intent)
        assertEquals(1, native.completions)
        assertNull(named.resumePending())
        assertEquals(1, initial.prepareCalls)
    }

    @Test
    fun demotionAfterAnAuthorizedAckCanFinishTheSameTitleWithoutResending() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        val first = coordinator()
        val pendingOutcome = first.create("Family", listOf(fixture.bob))
        val pending = requireNotNull(native.intent)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(pending.conversationId), pendingOutcome)
        assertEquals(listOf(pending), sent)
        // An exact send was durably acknowledged just before the process stopped. The author
        // was an admin THEN but has since lost that role; a retry must not transmit anything.
        native.acked = true
        admin = false
        assertEquals(MlsNamedGroupOutcome.Ready(pending.conversationId), coordinator().resumePending())
        assertNull(native.intent)
        assertEquals(listOf(pending), sent)
        assertEquals(1, native.completions)
    }

    @Test
    fun lostNativeAckCanBeReadBackAfterDemotionWithoutResendingTheWire() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        val first = coordinator()
        val pendingOutcome = first.create("Family", listOf(fixture.bob))
        val pending = requireNotNull(native.intent)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(pending.conversationId), pendingOutcome)
        assertEquals(listOf(pending), sent)
        assertEquals(false, native.acked)
        // The relay did commit this exact wire with the old admin bit, but the native ACK
        // response vanished. Readback is not a second send, even if today's role is different.
        readbackResult = MlsTitleReadbackOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        admin = false
        assertEquals(MlsNamedGroupOutcome.Ready(pending.conversationId), coordinator().resumePending())
        assertEquals(listOf(pending, pending), readbacks)
        assertEquals(listOf(pending), sent)
        assertNull(native.intent)
        assertEquals(1, native.completions)
    }

    @Test
    fun inexactOrUnavailableReadbackNeverResendsOrRotatesAnUncertainWire() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        coordinator().create("Family", listOf(fixture.bob))
        val pending = requireNotNull(native.intent)
        readbackResult = MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
        admin = true
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(pending.conversationId),
            coordinator().resumePending())
        assertEquals(listOf(pending), sent)
        assertEquals(pending, native.intent)
        assertTrue(native.renewedFrom.isEmpty())
    }

    @Test
    fun uncommittedRelayWireMayOnlyRetryItsSameIdAfterTheCurrentAdminAndTrustChecks() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        coordinator().create("Family", listOf(fixture.bob))
        val pending = requireNotNull(native.intent)
        readbackResult = MlsTitleReadbackOutcome.RetryExisting
        admin = false
        assertEquals(MlsNamedGroupOutcome.PermissionDenied, coordinator().resumePending())
        assertEquals(listOf(pending), sent)
        admin = true
        sendResult = MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
        assertEquals(MlsNamedGroupOutcome.VerificationRequired(pending.conversationId),
            coordinator().resumePending())
        assertEquals(listOf(pending, pending), sent)
        assertTrue(native.renewedFrom.isEmpty())
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        assertEquals(MlsNamedGroupOutcome.Ready(pending.conversationId), coordinator().resumePending())
        assertEquals(listOf(pending.clientId, pending.clientId, pending.clientId), sent.map { it.clientId })
        assertTrue(native.renewedFrom.isEmpty())
    }

    @Test
    fun rejectedAckWaitsForAdminThenReservesANewClientWithoutAuthorizingTheOldEvent() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
        coordinator().create("Family", listOf(fixture.bob))
        val rejected = requireNotNull(native.intent)
        readbackResult = MlsTitleReadbackOutcome.Failed(MessageError.ActionNotAllowed)
        admin = false
        assertEquals(MlsNamedGroupOutcome.PermissionDenied, coordinator().resumePending())
        assertEquals(rejected, native.intent)
        assertTrue(native.renewedFrom.isEmpty())
        admin = true
        sendResult = MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
        assertEquals(MlsNamedGroupOutcome.VerificationRequired(rejected.conversationId), coordinator().resumePending())
        val renewed = requireNotNull(native.intent)
        assertTrue(renewed.clientId != rejected.clientId)
        assertEquals(rejected.copy(clientId = renewed.clientId), renewed)
        assertEquals(listOf(rejected.clientId), native.renewedFrom)
        assertEquals(listOf(rejected, renewed), sent)
        assertEquals(0, native.completions)
        // The new attempt still needs independent verification, and after restart retains its
        // new client ID rather than legitimizing or resending the historically rejected one.
        readbackResult = MlsTitleReadbackOutcome.NotPrepared
        native.adminAtSend = true
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        assertEquals(MlsNamedGroupOutcome.Ready(rejected.conversationId), coordinator().resumePending())
        assertEquals(listOf(rejected, renewed, renewed), sent)
        assertEquals(listOf(rejected.clientId), native.renewedFrom)
        assertEquals(1, native.completions)
        assertNull(native.intent)
    }

    @Test
    fun changedOwnerAfterRemoteCommitStopsBeforeWelcomeOrTitle() = runTest {
        creation.onRequest = { owner.userId.value = fixture.bob }
        assertEquals(MlsNamedGroupOutcome.SessionChanged,
            coordinator().create("Family", listOf(fixture.bob)))
        assertEquals(1, creation.requests.size)
        assertTrue(sent.isEmpty())
        assertEquals(emptyList(), welcome.claims)
        assertEquals(0, native.completions)
    }

    private inner class FakeBirth : MlsConversationCreationRemoteDataSource {
        val requests = mutableListOf<Pair<String, List<String>>>()
        var loseFirstResponse = false
        var onRequest: () -> Unit = {}
        override suspend fun createDirect(friendId: String): String = error("never plaintext/direct")
        override suspend fun createGroup(memberIds: List<String>): String = error("never untitled/legacy")
        override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String {
            requests += conversationId to memberIds
            onRequest()
            if (loseFirstResponse) {
                loseFirstResponse = false
                error("server committed but the reply disappeared")
            }
            return conversationId
        }
    }

    private class FakeTitleSession(
        private val session: FakeMlsSessionStore, private val owner: String,
    ) : MlsNativeSessionStore by session, MlsNativeGroupTitleStore {
        var intent: MlsGroupTitleIntent? = null
        var reservations = 0
        var completions = 0
        val renewedFrom = mutableListOf<String>()
        var acked = false
        var adminAtSend = true
        var enrolled: Boolean
            get() = session.enrolled
            set(value) { session.enrolled = value }
        override suspend fun reserveGroupTitle(
            ownerId: String, conversationId: String, clientId: String,
            memberIds: List<String>, title: String,
        ): MlsGroupTitleIntent {
            check(ownerId == owner && enrolled)
            reservations++
            return intent ?: MlsGroupTitleIntent(conversationId, clientId, memberIds.sorted(), title)
                .also { intent = it }
        }
        override suspend fun pendingGroupTitle(ownerId: String): MlsGroupTitleIntent? {
            check(ownerId == owner && enrolled)
            return intent
        }
        override suspend fun renewRejectedGroupTitle(
            ownerId: String, conversationId: String, rejectedClientId: String, newClientId: String,
        ): MlsGroupTitleIntent {
            check(ownerId == owner && intent?.conversationId == conversationId &&
                intent?.clientId == rejectedClientId && newClientId != rejectedClientId &&
                acked && !adminAtSend)
            renewedFrom += rejectedClientId
            acked = false
            return requireNotNull(intent).copy(clientId = newClientId).also { intent = it }
        }
        override suspend fun completeGroupTitle(ownerId: String, conversationId: String): Boolean {
            check(ownerId == owner)
            if (!acked || !adminAtSend || intent?.conversationId != conversationId) return false
            completions++
            intent = null
            return true
        }
    }

    private class FakeApplicationRemote : MlsApplicationRemoteDataSource {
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
