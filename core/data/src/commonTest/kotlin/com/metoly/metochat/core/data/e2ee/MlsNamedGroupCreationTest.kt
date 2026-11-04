@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.SealedContent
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
    private val nativeApplication = FakeMlsApplicationStore(fixture.alice, fixture.aliceDevice, fixture.groupId)
    private val native = FakeTitleSession(FakeMlsSessionStore(initial, nativeApplication), fixture.alice)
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
    fun stalledFirstNamedGroupCannotBlockSecondGroupTitleOrReuseItsIds() = runTest {
        val named = coordinator()
        creation.loseFirstResponse = true
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            named.create("Family", listOf(fixture.bob)))
        val first = requireNotNull(native.intent)
        enableWhenActivated()
        val waiting = assertIs<MlsNamedGroupOutcome.VerificationRequired>(
            named.create("Work", listOf(fixture.bob)))
        val second = native.pendingIntents.last()
        assertEquals(second.conversationId, waiting.conversationId)
        assertTrue(first.conversationId != second.conversationId && first.clientId != second.clientId)
        assertEquals(2, native.reservations)
        assertEquals(listOf(first, second), native.pendingIntents)
        creation.failConversation = first.conversationId
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            named.create("Family", listOf(fixture.bob)))
        assertEquals(2, native.pendingIntents.size) // Repeated tap kept the exact first ID.

        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        assertEquals(MlsNamedGroupReplay.Incomplete, named.resumeAllPending())
        assertEquals(listOf(first), native.pendingIntents) // Only Work's own exact ACK cleared Work.
        assertEquals(1, native.completions)
        assertEquals(second.clientId, sent.last().clientId)
        assertEquals(listOf(first.conversationId, second.conversationId,
            first.conversationId, first.conversationId, second.conversationId),
            creation.requests.map { it.first })

        creation.failConversation = null
        native.acked = false
        assertEquals(MlsNamedGroupReplay.Complete, named.resumeAllPending())
        assertEquals(emptyList(), native.pendingIntents)
        assertEquals(2, native.completions)
        assertEquals(first.clientId, sent.last().clientId)
    }

    @Test
    fun ownerSwitchDuringMultiGroupReplayNeverTriesTheNextGroup() = runTest {
        val named = coordinator()
        creation.loseFirstResponse = true
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            named.create("Family", listOf(fixture.bob)))
        creation.loseFirstResponse = true
        assertEquals(MlsNamedGroupOutcome.RemoteUnavailable,
            named.create("Work", listOf(fixture.bob)))
        val saved = native.pendingIntents.toList()
        creation.onRequest = { owner.userId.value = fixture.bob }
        assertEquals(MlsNamedGroupReplay.SessionChanged, named.resumeAllPending())
        assertEquals(listOf(saved[0].conversationId, saved[1].conversationId,
            saved[0].conversationId), creation.requests.map { it.first })
        assertEquals(saved, native.pendingIntents)
        assertTrue(sent.isEmpty())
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
    fun uiRetryUsesTheSameReservedGroupAfterAnOfflinePeerComesOnline() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        val named = coordinator()
        val pending = assertIs<MlsNamedGroupOutcome.WaitingForOtherDevices>(
            named.create("Family", listOf(fixture.bob)))
        assertEquals(MlsNamedGroupOutcome.Conflict,
            named.resume(pending.conversationId, "Other name", listOf(fixture.bob)))
        assertEquals(MlsNamedGroupOutcome.Conflict,
            named.resume(pending.conversationId, "Family", listOf("55555555-5555-5555-5555-555555555555")))
        assertEquals(MlsNamedGroupOutcome.WaitingForOtherDevices(pending.conversationId),
            named.resume(pending.conversationId, "Family", listOf(fixture.bob)))
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        assertEquals(MlsNamedGroupOutcome.Ready(pending.conversationId),
            named.resume(pending.conversationId, "Family", listOf(fixture.bob)))
        assertEquals(1, native.reservations)
        assertEquals(1, initial.prepareCalls)
        assertNull(native.intent)
        assertTrue(creation.requests.all { it.first == pending.conversationId })
    }

    @Test
    fun uiRetryAfterForegroundTitleAckReopensNativeTitleAndActiveRoster() = runTest {
        enableWhenActivated()
        sendResult = MlsTextSendOutcome.Confirmed("55555555-5555-5555-5555-555555555555")
        val named = coordinator()
        val ready = assertIs<MlsNamedGroupOutcome.Ready>(named.create("Family", listOf(fixture.bob)))
        val titleClientId = sent.single().clientId
        assertNull(native.intent)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(ready.conversationId),
            named.resume(ready.conversationId, "Family", listOf(fixture.bob)),
            "a cleared intent or relay state alone does not prove the encrypted title")
        val content = SealedContent.encodeMls(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Family")),
            SealedContent.Context(ready.conversationId, titleClientId))
        nativeApplication.prepareContent(fixture.alice, ready.conversationId,
            titleClientId, content, requireNotNull(application.current))
        nativeApplication.acknowledge(titleClientId, "66666666-6666-4666-8666-666666666666",
            Instant.parse("2026-11-04T10:00:00Z"), 1, senderWasGroupAdmin = true)
        assertEquals(MlsNamedGroupOutcome.Ready(ready.conversationId),
            named.resume(ready.conversationId, "Family", listOf(fixture.bob)))
        assertEquals(MlsNamedGroupOutcome.Conflict,
            named.resume(ready.conversationId, "Family", listOf("55555555-5555-5555-5555-555555555555")))
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(ready.conversationId),
            named.resume(ready.conversationId, "Different", listOf(fixture.bob)))
        application.current = requireNotNull(application.current).copy(transitionPending = true)
        assertEquals(MlsNamedGroupOutcome.ConfirmationUnknown(ready.conversationId),
            named.resume(ready.conversationId, "Family", listOf(fixture.bob)),
            "a pending successor Commit must not authorize the picked photo")
        assertEquals(1, native.reservations)
        assertEquals(1, creation.requests.size)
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
        var failConversation: String? = null
        var onRequest: () -> Unit = {}
        override suspend fun createDirect(friendId: String): String = error("never plaintext/direct")
        override suspend fun createGroup(memberIds: List<String>): String = error("never untitled/legacy")
        override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String {
            requests += conversationId to memberIds
            onRequest()
            if (conversationId == failConversation) error("this chat's birth response is unavailable")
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
        val pendingIntents = mutableListOf<MlsGroupTitleIntent>()
        val intent: MlsGroupTitleIntent? get() = pendingIntents.firstOrNull()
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
            return pendingIntents.firstOrNull { it.title == title && it.memberIds == memberIds.sorted() }
                ?: MlsGroupTitleIntent(conversationId, clientId, memberIds.sorted(), title)
                    .also { pendingIntents += it }
        }
        override suspend fun pendingGroupTitle(ownerId: String): MlsGroupTitleIntent? {
            check(ownerId == owner && enrolled)
            return intent
        }
        override suspend fun pendingGroupTitles(ownerId: String): List<MlsGroupTitleIntent> {
            check(ownerId == owner && enrolled)
            return pendingIntents.toList()
        }
        override suspend fun renewRejectedGroupTitle(
            ownerId: String, conversationId: String, rejectedClientId: String, newClientId: String,
        ): MlsGroupTitleIntent {
            val index = pendingIntents.indexOfFirst { it.conversationId == conversationId }
            val previous = pendingIntents.getOrNull(index)
            check(ownerId == owner && previous?.clientId == rejectedClientId &&
                newClientId != rejectedClientId && acked && !adminAtSend)
            renewedFrom += rejectedClientId
            acked = false
            return requireNotNull(previous).copy(clientId = newClientId)
                .also { pendingIntents[index] = it }
        }
        override suspend fun completeGroupTitle(ownerId: String, conversationId: String): Boolean {
            check(ownerId == owner)
            val index = pendingIntents.indexOfFirst { it.conversationId == conversationId }
            if (!acked || !adminAtSend || index < 0) return false
            completions++
            pendingIntents.removeAt(index)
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
