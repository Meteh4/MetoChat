@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.widget.NativeMlsWidgetMetadataSource
import com.metoly.metochat.core.domain.message.repository.LocalChatExportError
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.e2ee.MlsAckedTargetActivationHintDto
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitEventDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochEventDto
import com.metoly.metochat.core.network.e2ee.MlsGroupRemovalRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsLeaveStatus
import com.metoly.metochat.core.network.e2ee.MlsGroupAdditionRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupRoleRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupAdditionPlanDto
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsPendingCommitInboxDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsApplicationMessagesTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val conversation = "33333333-3333-3333-3333-333333333333"
    private val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val device = "alice-phone-01"
    private val client = "44444444-4444-4444-4444-444444444444"
    private val owner = FakeLocalDataOwner(alice)
    private val native = FakeMlsApplicationStore(alice, device, groupId)
    private val remote = FakeMlsApplicationRemote(alice, groupId)
    private val online = MutableStateFlow(true)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var verified = true
    private val checkVerified: suspend (String, String) -> Boolean = { user, chat ->
        verified && user == alice && chat == conversation
    }

    private fun TestScope.service(
        hasLocalVault: (suspend (String) -> Boolean)? = null,
        epochRemote: MlsEpochCommitRemoteDataSource? = null,
        epochNative: MlsNativeEpochStore? = null,
        membershipNative: MlsNativeMembershipStore? = null,
        directoryRemote: MlsKeyPackageRemoteDataSource? = null,
        groupRemovalRemote: MlsGroupRemovalRemoteDataSource? = null,
        groupLeaveRemote: MlsGroupSelfLeaveRemoteDataSource? = null,
        groupAdditionRemote: MlsGroupAdditionRemoteDataSource? = null,
        groupRoleRemote: MlsGroupRoleRemoteDataSource? = null,
        initialReceiver: MlsInitialWelcomeReceiver? = null,
        epochWelcomeReceiver: MlsEpochWelcomeReceiver? = null,
        remoteCodeOf: (Throwable) -> String? = { null },
    ): MlsApplicationMessages = MlsApplicationMessages(
        native = native, remote = remote,
        delivery = MlsApplicationDelivery(native, remote, owner, checkVerified),
        owner = owner, applicationScope = backgroundScope, verifiedForSend = checkVerified,
        hasLocalVault = hasLocalVault, epochRemote = epochRemote,
        installationId = { device }, epochNative = epochNative,
        membershipNative = membershipNative,
        directoryRemote = directoryRemote,
        groupRemovalRemote = groupRemovalRemote,
        groupLeaveRemote = groupLeaveRemote,
        groupAdditionRemote = groupAdditionRemote,
        groupRoleRemote = groupRoleRemote,
        initialReceiver = initialReceiver,
        epochWelcomeReceiver = epochWelcomeReceiver,
        remoteCodeOf = remoteCodeOf,
    )

    private fun TestScope.watch(service: MlsApplicationMessages): MutableList<AppResult<MessageTimeline, MessageError>> {
        val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch {
            service.observe(ConversationId(conversation), changes, online).collect { results += it }
        }
        runCurrent()
        return results
    }

    private fun text(id: String, body: String): ByteArray = SealedContent.encode(
        MessageContent.Text(body), SealedContent.Context(conversation, id),
    )

    @Test
    fun nativeJoinPreviewHintsAreOwnerBoundAndSurviveASubscriptionRace() = runTest {
        val messages = service()
        val hints = mutableListOf<String>()
        backgroundScope.launch { messages.nativeJoinChanges(alice).collect { hints += it } }
        runCurrent()
        messages.nativeGroupJoined(bob, conversation)
        messages.nativeGroupJoined(alice, conversation)
        runCurrent()
        assertEquals(listOf(conversation), hints)
        // Only a hint is replayed. Consumers still reopen native membership and history.
        val late = mutableListOf<String>()
        backgroundScope.launch { messages.nativeJoinChanges(alice).collect { late += it } }
        runCurrent()
        assertEquals(listOf(conversation), late)

        owner.userId.value = bob
        messages.nativeGroupJoined(alice, "other-conversation")
        messages.nativeGroupJoined(bob, conversation)
        runCurrent()
        assertEquals(listOf(conversation), hints)
        assertEquals(listOf(conversation), late)
    }

    @Test
    fun anOpenRecipientJoinsItsPublishedWelcomeWithoutWaitingForTheSenderOrForegroundTick() = runTest {
        val fixture = MlsWelcomeTestFixture
        val recipientOwner = FakeLocalDataOwner(fixture.bob)
        val recipientStore = FakeMlsApplicationStore(fixture.bob, fixture.bobDevice, fixture.groupId)
            .apply { localGroup = false }
        val nativeJoin = FakeMlsNativeStore().apply { onAccept = { recipientStore.localGroup = true } }
        val welcome = FakeMlsWelcomeRemote().apply {
            val prepared = fixture.prepared()
            fetched = fixture.received(prepared, prepared.recipients.last())
        }
        val relay = FakeMlsApplicationRemote(fixture.bob, fixture.groupId)
        val cannotSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val messages = MlsApplicationMessages(
            native = recipientStore, remote = relay,
            delivery = MlsApplicationDelivery(recipientStore, relay, recipientOwner, cannotSend),
            owner = recipientOwner, applicationScope = backgroundScope,
            verifiedForSend = cannotSend, hasLocalVault = { true },
            installationId = { fixture.bobDevice },
            initialReceiver = MlsInitialWelcomeReceiver(welcome, nativeJoin, recipientOwner),
        )
        val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch {
            messages.observe(ConversationId(fixture.conversation), MutableSharedFlow<Unit>(),
                MutableStateFlow(true)).collect { results += it }
        }
        runCurrent()
        assertEquals(1, nativeJoin.acceptCalls)
        assertEquals(1, welcome.fetchCalls)
        assertEquals(listOf(fixture.bobDevice), welcome.acknowledgements)
        assertTrue(assertIs<AppResult.Success<MessageTimeline>>(results.last()).data.isLoaded)
        assertTrue(results.none { it is AppResult.Failure }, "A native join precedes the first local read")
    }

    @Test
    fun anUnprovisionedRecipientNeverFetchesOrAcknowledgesAnInvitationOnOpen() = runTest {
        val fixture = MlsWelcomeTestFixture
        val recipientOwner = FakeLocalDataOwner(fixture.bob)
        val recipientStore = FakeMlsApplicationStore(fixture.bob, fixture.bobDevice, fixture.groupId)
            .apply { localGroup = false }
        val nativeJoin = FakeMlsNativeStore()
        val welcome = FakeMlsWelcomeRemote().apply {
            val prepared = fixture.prepared()
            fetched = fixture.received(prepared, prepared.recipients.last())
        }
        val relay = FakeMlsApplicationRemote(fixture.bob, fixture.groupId)
        val cannotSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val messages = MlsApplicationMessages(
            native = recipientStore, remote = relay,
            delivery = MlsApplicationDelivery(recipientStore, relay, recipientOwner, cannotSend),
            owner = recipientOwner, applicationScope = backgroundScope,
            verifiedForSend = cannotSend, hasLocalVault = { false },
            installationId = { fixture.bobDevice },
            initialReceiver = MlsInitialWelcomeReceiver(welcome, nativeJoin, recipientOwner),
        )
        val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch {
            messages.observe(ConversationId(fixture.conversation), MutableSharedFlow<Unit>(),
                MutableStateFlow(true)).collect { results += it }
        }
        runCurrent()
        assertTrue(results.any { it == AppResult.Failure(MessageError.DecryptionFailed) })
        assertEquals(0, nativeJoin.acceptCalls)
        assertEquals(0, welcome.fetchCalls)
        assertTrue(welcome.acknowledgements.isEmpty())
    }

    @Test
    fun anOpenMissingGroupJoinsAPublishedSuccessorBeforeTheForegroundTick() = runTest {
        native.localGroup = false
        val sender = MlsWireRecipientDto(bob, 1, "bob-phone-01", "sender-key",
            "metochat:mls:v1:$bob:bob-phone-01")
        val recipient = MlsWireRecipientDto(alice, 2, device, "recipient-key",
            "metochat:mls:v1:$alice:$device")
        val successor = MlsEpochWelcomeDto(
            conversationId = conversation, commitId = client, senderId = bob,
            senderDeviceId = sender.deviceId, groupId = groupId, fromEpoch = 1, toEpoch = 2,
            fromMembershipRevision = 1, toMembershipRevision = 2,
            fromRoster = listOf(sender), toRoster = listOf(recipient, sender),
            welcomeWire = "opaque-signed-test-fixture", wireVersion = 1,
            packageRef = "opaque-owned-test-package", deliveryOrder = 1,
            createdAt = Instant.parse("2026-12-08T12:00:00Z"),
        )
        val targetReceipt = MlsRotationReceipt(conversation, client)
        val joined = object : MlsNativeEpochWelcomeStore {
            var accepts = 0
            var pending = false
            override suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
                welcome: MlsEpochWelcomeDto): Boolean {
                check(ownerId == alice && recipientDeviceId == device && welcome == successor)
                accepts++
                native.localGroup = true // Test-only model of an authenticated, durable native join.
                pending = true
                return true
            }
            override suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt> =
                if (ownerId == alice && pending) listOf(targetReceipt) else emptyList()
            override suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
                check(ownerId == alice && receipt == targetReceipt && pending)
                pending = false
            }
        }
        val feed = object : FakeMlsEpochEventRemote(emptyList()) {
            var fetches = 0
            var acks = 0
            var activations = 0
            override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
                beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> {
                check(recipientDeviceId == device && limit == 50)
                fetches++
                return if (acks == 0) listOf(successor) else emptyList()
            }
            override suspend fun acknowledgedTargetActivationInbox(recipientDeviceId: String,
                beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int) =
                emptyList<MlsAckedTargetActivationHintDto>()
            override suspend fun acknowledgeWelcome(conversationId: String, commitId: String,
                recipientDeviceId: String): Boolean {
                check(conversationId == conversation && commitId == client && recipientDeviceId == device &&
                    native.localGroup && joined.pending)
                acks++
                return true
            }
            override suspend fun activate(conversationId: String, commitId: String,
                senderDeviceId: String): Boolean {
                check(conversationId == conversation && commitId == client && senderDeviceId == device && acks == 1)
                activations++
                remote.current = MlsConversationStateDto(true, groupId, 2, 2,
                    listOf(recipient, sender))
                return true
            }
        }
        lateinit var messages: MlsApplicationMessages
        val receiver = MlsEpochWelcomeReceiver(feed, joined, owner,
            onNativeGroupJoined = { user, chat -> messages.nativeGroupJoined(user, chat) })
        messages = service(hasLocalVault = { true }, epochRemote = feed,
            epochWelcomeReceiver = receiver)
        val results = watch(messages)
        assertEquals(1, joined.accepts)
        assertEquals(1, feed.acks)
        assertEquals(1, feed.activations)
        assertTrue(feed.fetches >= 1)
        assertTrue(assertIs<AppResult.Success<MessageTimeline>>(results.last()).data.isLoaded)
        assertTrue(results.last() !is AppResult.Failure,
            "Opening a joinable chat must not wait for the 15-second foreground poll")
    }

    @Test
    fun anOfflineOpenChecksItsSuccessorInboxAsSoonAsTheConnectionReturns() = runTest {
        native.localGroup = false
        online.value = false
        val feed = object : FakeMlsEpochEventRemote(emptyList()) {
            var inboxCalls = 0
            override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
                beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> {
                check(recipientDeviceId == device)
                inboxCalls++
                return emptyList()
            }
            override suspend fun acknowledgedTargetActivationInbox(recipientDeviceId: String,
                beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int) =
                emptyList<MlsAckedTargetActivationHintDto>()
        }
        val cannotJoin = object : MlsNativeEpochWelcomeStore {
            override suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
                welcome: MlsEpochWelcomeDto): Boolean = error("no signed Welcome was delivered")
            override suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt> = emptyList()
            override suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt) =
                error("no signed Welcome was delivered")
        }
        val messages = service(hasLocalVault = { true }, epochRemote = feed,
            epochWelcomeReceiver = MlsEpochWelcomeReceiver(feed, cannotJoin, owner))
        val results = watch(messages)
        assertEquals(0, feed.inboxCalls)
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { it is AppResult.Failure })
        online.value = true
        runCurrent()
        assertEquals(1, feed.inboxCalls, "the reconnect does not wait for the foreground tick")
        assertFalse(native.localGroup)
        assertTrue(results.last() is AppResult.Failure, "no Welcome means no fabricated group")
    }

    @Test
    fun anUnprovisionedSuccessorCannotProbeTheWelcomeInboxOnOpen() = runTest {
        native.localGroup = false
        val feed = object : FakeMlsEpochEventRemote(emptyList()) {
            var inboxCalls = 0
            override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
                beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> {
                inboxCalls++
                return emptyList()
            }
        }
        val cannotJoin = object : MlsNativeEpochWelcomeStore {
            override suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
                welcome: MlsEpochWelcomeDto): Boolean = error("missing owner-bound native vault")
            override suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt> = emptyList()
            override suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt) =
                error("missing owner-bound native vault")
        }
        val messages = service(hasLocalVault = { false }, epochRemote = feed,
            epochWelcomeReceiver = MlsEpochWelcomeReceiver(feed, cannotJoin, owner))
        val results = watch(messages)
        assertEquals(0, feed.inboxCalls)
        assertFalse(native.localGroup)
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { it is AppResult.Failure },
            "A session without a native vault must never become a loaded MLS timeline")
    }

    @Test
    fun aMissingNativeWelcomeRetriesUntilTheLocalGroupJoinsWithoutAnotherServerSignal() = runTest {
        native.localGroup = false
        val results = watch(service())
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { it == AppResult.Failure(MessageError.DecryptionFailed) },
            "A fresh installation must not show relay ciphertext as a loaded timeline")

        // The earlier Commit signal arrived before native accepted the successor Welcome.
        // Neither a new message nor an app restart should be needed to refresh this chat.
        native.localGroup = true
        advanceTimeBy(14_999)
        runCurrent()
        assertTrue(results.none { it is AppResult.Success })
        advanceTimeBy(1)
        runCurrent()
        val opened = assertIs<AppResult.Success<MessageTimeline>>(results.last())
        assertTrue(opened.data.isLoaded)
        assertTrue(opened.data.messages.isEmpty(), "Joining never fabricates pre-join history")
    }

    @Test
    fun durableNativeJoinWakesOnlyTheOwningOpenChatWithoutWaitingForARetryTick() = runTest {
        native.localGroup = false
        val service = service()
        val results = watch(service)
        assertTrue(results.any { it is AppResult.Failure })
        native.localGroup = true
        service.nativeGroupJoined(bob, conversation)
        service.nativeGroupJoined(alice, "44444444-4444-4444-4444-444444444444")
        runCurrent()
        assertTrue(results.none { it is AppResult.Success }, "Unrelated hints are never access grants")

        service.nativeGroupJoined(alice, conversation)
        runCurrent()
        val opened = assertIs<AppResult.Success<MessageTimeline>>(results.last())
        assertTrue(opened.data.isLoaded)
        assertTrue(opened.data.messages.isEmpty())
    }

    @Test
    fun visibleNativeMessageCarriesExactRelayOrderWithoutInventingOneForOldAck() {
        val row = remote.row("55555555-5555-5555-5555-555555555555", client, conversation, bob)
        val opened = MlsOpenedApplicationMessage(
            messageId = row.id, conversationId = conversation, clientId = row.clientId,
            senderId = bob, senderDeviceId = row.senderDeviceId, groupId = groupId, epoch = 1,
            createdAt = row.createdAt, content = text(row.clientId, "ordered"), deliveryOrder = 70,
        )
        val visible = opened.toMessage(conversation)
        assertTrue(visible.isNativeMls)
        assertEquals(70L, visible.mlsDeliveryOrder)
        assertEquals(null, opened.copy(deliveryOrder = null).toMessage(conversation).mlsDeliveryOrder,
            "A pre-v13 sender ACK has no guessed receipt position")
        assertFailsWith<MlsContentRejected> { opened.copy(deliveryOrder = 0).toMessage(conversation) }
    }

    @Test
    fun pushedMessageOpensOnlyTheExactCompletedNativeRowAndOrder() = runTest {
        val firstId = "10000000-0000-4000-8000-000000000301"
        val secondId = "10000000-0000-4000-8000-000000000302"
        val firstClient = "20000000-0000-4000-8000-000000000301"
        val secondClient = "20000000-0000-4000-8000-000000000302"
        val first = remote.row(firstId, firstClient, conversation, bob)
        remote.rows += first
        val second = remote.row(secondId, secondClient, conversation, bob)
        remote.rows += second
        native.incomingContent[firstId] = text(firstClient, "first private text")
        native.incomingContent[secondId] = text(secondClient, "second private text")
        val service = service()
        assertNull(service.authenticatedPushMessage(conversation, secondId, alice, 2, false),
            "An unopened push must not use a different or cached message")
        assertEquals("second private text", (assertNotNull(service.authenticatedPushMessage(
            conversation, secondId, alice, 2, true)).content as MessageContent.Text).body)
        assertEquals(0, native.orderedHistoryReads,
            "The latest authenticated push needs no full history projection")
        assertEquals(listOf(firstId, secondId), native.completed)
        assertNull(service.authenticatedPushMessage(conversation, firstId, alice, 1, false),
            "A delayed push for an older completed message keeps the generic wording")
        assertNull(service.authenticatedPushMessage(conversation, firstId, alice, 2, false),
            "The native row must match the push delivery order")
        assertNull(service.authenticatedPushMessage(conversation, secondId, bob, 2, false),
            "A different published account must not open this local vault")
        assertNull(service.authenticatedPushMessage(conversation, secondId, alice, 3, false))
        native.simulatePreOrderAck(firstId)
        assertNull(service.authenticatedPushMessage(conversation, secondId, alice, 2, false),
            "A pre-order native ACK prevents timestamp-based preview guesses")
        native.restoreOrderForTest(firstId, 1)
        native.hideForMe(alice, conversation, listOf(secondId))
        assertNull(service.authenticatedPushMessage(conversation, secondId, alice, 2, false),
            "authenticatedRecord includes hidden rows; a hidden push must be generic")
    }

    @Test
    fun replyPushOpensAfterASilentActionButNotAfterANewerMessage() = runTest {
        val replyId = "10000000-0000-4000-8000-000000000321"
        val replyClient = "20000000-0000-4000-8000-000000000321"
        val quoted = ReplyPreview(MessageId("10000000-0000-4000-8000-000000000320"),
            UserId(alice), MessageKind.Text, text = "quoted privately")
        remote.rows += remote.row(replyId, replyClient, conversation, bob)
        native.incomingContent[replyId] = SealedContent.encodeMls(MessageContent.Text("Reply body"),
            SealedContent.Context(conversation, replyClient), quoted)

        // The relay suppresses this tagged action's own push, but it still advances the native
        // receive cursor. Previously that forced the reply notification to generic wording.
        val actionId = "10000000-0000-4000-8000-000000000322"
        val actionClient = "20000000-0000-8e2e-8000-000000000322"
        remote.rows += remote.row(actionId, actionClient, conversation, bob)
        native.incomingContent[actionId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(replyId), "👍"),
            SealedContent.Context(conversation, actionClient))
        val service = service()
        val opened = assertNotNull(service.authenticatedPushMessage(conversation, replyId, alice, 1, true))
        assertEquals(MessageContent.Text("Reply body"), opened.content)
        assertEquals(quoted, opened.replyTo)
        assertTrue(native.orderedHistoryReads > 0,
            "A later authenticated silent action still requires ordered history projection")
        assertNull(service.authenticatedPushMessage(conversation, actionId, alice, 2, false),
            "A silent action must never create a visible message notification")

        val newerId = "10000000-0000-4000-8000-000000000323"
        val newerClient = "20000000-0000-4000-8000-000000000323"
        remote.rows += remote.row(newerId, newerClient, conversation, bob)
        native.incomingContent[newerId] = text(newerClient, "newer visible message")
        service.syncForPreview(conversation)
        assertNull(service.authenticatedPushMessage(conversation, replyId, alice, 1, false),
            "A later visible message makes the earlier reply's push stale")
        assertEquals(MessageContent.Text("newer visible message"),
            assertNotNull(service.authenticatedPushMessage(conversation, newerId, alice, 3, false)).content)
    }

    @Test
    fun replyPushDoesNotTrustIncompleteOrLocallyHiddenActionHistory() = runTest {
        val replyId = "10000000-0000-4000-8000-000000000331"
        val replyClient = "20000000-0000-4000-8000-000000000331"
        val actionId = "10000000-0000-4000-8000-000000000333"
        val actionClient = "20000000-0000-8e2e-8000-000000000333"
        remote.rows += remote.row(replyId, replyClient, conversation, bob)
        native.incomingContent[replyId] = text(replyClient, "a private reply")
        remote.rows += remote.row(actionId, actionClient, conversation, bob, deliveryOrder = 3)
        native.incomingContent[actionId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(replyId), "👍"),
            SealedContent.Context(conversation, actionClient))
        val service = service()
        assertNull(service.authenticatedPushMessage(conversation, replyId, alice, 1, true),
            "A missing order might be a newer visible message or a Commit")

        // Even with a contiguous feed, hiding the intervening action removes it from visible
        // native pages. An incomplete page must never be interpreted as consent to show text.
        native.hideForMe(alice, conversation, listOf(actionId))
        assertNull(service.authenticatedPushMessage(conversation, replyId, alice, 1, false))
    }

    @Test
    fun nativePushNeverShowsSuppressedEventsOrContentFromARejectedWire() = runTest {
        val titleId = "10000000-0000-4000-8000-000000000311"
        val titleClient = "20000000-0000-4000-8000-000000000311"
        remote.rows += remote.row(titleId, titleClient, conversation, bob)
        native.incomingContent[titleId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, bob, "", "new name")),
            SealedContent.Context(conversation, titleClient))
        val service = service()
        assertNull(service.authenticatedPushMessage(conversation, titleId, alice, 1, true),
            "A metadata event is not a message preview")
        val badId = "10000000-0000-4000-8000-000000000312"
        remote.rows += remote.row(badId, "20000000-0000-4000-8000-000000000312", conversation, bob)
        native.incomingContent[badId] = text("20000000-0000-4000-8000-000000000313", "forged private text")
        assertNull(service.authenticatedPushMessage(conversation, badId, alice, 2, true))
        assertNull(service.authenticatedPushMessage(conversation, badId, alice, 2, false))
    }

    @Test
    fun nativeReceiveDiagnosticsNeverIncludeExceptionDetailsOrCiphertext() {
        assertEquals("native status 1", safeMlsNativeStatus(
            IllegalStateException("iOS MLS native status 1")))
        assertEquals("native status 6", safeMlsNativeStatus(
            IllegalStateException("iOS MLS native status 6")))
        assertEquals("native status 11", safeMlsNativeStatus(
            IllegalStateException("MLS native status 11")))
        assertEquals("native operation set mismatch", safeMlsNativeStatus(
            IllegalStateException("Incompatible iOS MLS native operation set")))
        assertEquals("native operation set mismatch", safeMlsNativeStatus(
            IllegalStateException("Incompatible MLS native operation set")))
        assertEquals("unclassified native failure", safeMlsNativeStatus(
            IllegalStateException("Incompatible MLS native operation set: private message body")))
        assertEquals("unclassified native failure", safeMlsNativeStatus(
            IllegalStateException("MLS native status 6: private message body")))
        assertEquals("unclassified native failure", safeMlsNativeStatus(
            IllegalStateException("Database failed: private message body")))
        assertEquals("unclassified native failure", safeMlsNativeStatus(
            IllegalStateException("MLS native status 99")))
    }

    @Test
    fun nativeOrRelayRefusalDoesNotClaimThatTheDeviceLostItsConnection() = runTest {
        assertEquals(MessageError.Network, mlsTimelineError(RemoteFailure.Network))
        assertEquals(MessageError.SessionExpired, mlsTimelineError(RemoteFailure.SessionExpired))
        assertEquals(MessageError.DecryptionFailed, mlsTimelineError(RemoteFailure.Domain("ML002")))
        assertEquals(MessageError.DecryptionFailed, mlsTimelineError(RemoteFailure.Unknown))

        remote.onFetch = { error("Simulated non-transport MLS feed failure") }
        val results = watch(service())
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertFalse(results.contains(AppResult.Failure(MessageError.Network)))
        assertNull(native.receiveCursor(alice, conversation),
            "An unavailable feed must not advance the native receive cursor")
    }

    @Test
    fun localReadableExportUsesOnlyCompletedNativeHistoryAndProjectedEditsOffline() = runTest {
        val targetId = "10000000-0000-4000-8000-000000000001"
        val targetClient = "20000000-0000-4000-8000-000000000001"
        val editId = "10000000-0000-4000-8000-000000000002"
        val editClient = "20000000-0000-4000-8000-000000000002"
        val hiddenId = "10000000-0000-4000-8000-000000000003"
        val hiddenClient = "20000000-0000-4000-8000-000000000003"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "original private text")
        remote.rows += remote.row(editId, editClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[editId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(targetId), "edited private text"),
            SealedContent.Context(conversation, editClient))
        remote.rows += remote.row(hiddenId, hiddenClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[hiddenId] = text(hiddenClient, "locally hidden text")
        val service = service()
        watch(service)
        native.hideForMe(alice, conversation, listOf(hiddenId))
        val fetches = remote.fetchCursors.size
        remote.rows.clear()
        remote.onFetch = { error("export must not ask the relay for ciphertext") }
        remote.onState = { error("export must not ask the relay for its roster") }
        verified = false // A local read must not secretly enable the send gate.
        val text = assertIs<AppResult.Success<String>>(service.exportLocalTranscript(conversation)).data
        assertTrue("edited private text" in text)
        assertTrue("(edited)" in text)
        assertFalse("original private text" in text)
        assertFalse("locally hidden text" in text)
        assertFalse(editId in text, "an edit is not exported as its own chat message")
        assertEquals(fetches, remote.fetchCursors.size)
    }

    @Test
    fun localReadableExportRefusesLockedCorruptOrWrongOwnerHistory() = runTest {
        val service = service()
        native.localGroupError = true
        assertEquals(AppResult.Failure(LocalChatExportError.Unavailable),
            service.exportLocalTranscript(conversation))
        native.localGroupError = false
        val malformedClient = "20000000-0000-4000-8000-000000000011"
        native.prepareContent(alice, conversation, malformedClient, SealedContent.encodeMls(
            MessageContent.Text("should never be written"),
            SealedContent.Context(conversation, "20000000-0000-4000-8000-000000000012")),
            requireNotNull(remote.current))
        native.acknowledge(malformedClient, "10000000-0000-4000-8000-000000000011",
            Instant.parse("2026-12-08T12:00:00Z"), 2, false)
        assertEquals(AppResult.Failure(LocalChatExportError.Unavailable),
            service.exportLocalTranscript(conversation))
        owner.userId.value = null
        assertEquals(AppResult.Failure(LocalChatExportError.SessionChanged),
            service.exportLocalTranscript(conversation))
    }

    @Test
    fun pollVotesAreSignedReplacementEventsAndNeverSeparateMessages() = runTest {
        val pollClient = client
        val question = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Where?", listOf("Park", "Cafe"), multiple = true), pollClient))
        val service = service()
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendInline(conversation, pollClient, question))
        assertEquals(0, native.prepareCalls)
        verified = true
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(conversation, pollClient, question))
        val pollId = remote.rows.single().id
        val observed = watch(service)
        fun poll() = assertIs<MessageContent.Poll>(assertNotNull(service.loadedMessage(pollId)).content).poll
        assertEquals(listOf("$pollClient/0", "$pollClient/1"), poll().options.map { it.id })
        assertEquals(listOf(0, 0), poll().options.map { it.votes })
        assertTrue(poll().votesAvailable)
        val first = poll().options[0].id
        val second = poll().options[1].id
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, "55555555-5555-5555-5555-555555555555",
            MessageContent.PollVote(MessageId(pollId), listOf(first))))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.InvalidPoll), service.sendPollVote(
            pollId, listOf(first, first), alice))
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired), service.sendPollVote(
            pollId, listOf(first), alice, "55555555-5555-5555-5555-555555555555"))
        assertEquals(1, native.prepareCalls)
        verified = true
        val sent = assertIs<MlsTextSendOutcome.Confirmed>(service.sendPollVote(
            pollId, listOf(second, first), alice, "55555555-5555-5555-5555-555555555555"))
        assertEquals(MessageContent.PollVote(MessageId(pollId), listOf(first, second)),
            native.authenticatedRecord(alice, conversation, sent.messageId)?.toMessage(conversation)?.content)
        assertEquals(listOf(1, 1), poll().options.map { it.votes })
        assertTrue(poll().options.all { it.selected })
        assertNull(service.loadedMessage(sent.messageId), "Ballots are events, never message bubbles")
        assertFalse(service.hasAuthenticatedMessage(conversation, sent.messageId) == true)
        assertEquals(listOf(pollId), assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.map { it.id.value })
        assertEquals(listOf(pollId), assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "Where?", null)).data.items.map { it.id.value })
        assertEquals(AppResult.Success(Unit), service.setStarred(pollId, true))
        assertEquals(listOf(1, 1), assertIs<MessageContent.Poll>(assertIs<AppResult.Success<List<Message>>>(
            service.starred(null, 10)).data.single().content).poll.options.map { it.votes })
        val metadata = NativeMlsWidgetMetadataSource(native, owner).recent(
            alice, listOf(conversation), 3).single()
        assertEquals(pollId, metadata.newest?.messageId)
        assertTrue(metadata.incoming.isEmpty())
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendPollVote(
            pollId, emptyList(), alice, "66666666-6666-6666-6666-666666666666"))
        assertEquals(listOf(0, 0), poll().options.map { it.votes })
        assertTrue(poll().options.none { it.selected })
        assertEquals(3, native.prepareCalls)
        assertEquals(3, remote.sent.size)
    }

    @Test
    fun newPollBallotIsSilentButCannotDisguiseAnOrdinaryMessage() = runTest {
        val service = service()
        val question = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Pick one", listOf("A", "B"), multiple = false), client))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(conversation, client, question))
        val pollId = remote.rows.single().id
        watch(service)
        val sent = assertIs<MlsTextSendOutcome.Confirmed>(service.sendPollVote(
            pollId, listOf("$client/0"), alice))
        val record = assertNotNull(native.authenticatedRecord(alice, conversation, sent.messageId))
        assertTrue(MlsSilentEventIds.isSilent(record.clientId))
        assertIs<MessageContent.PollVote>(record.toMessage(conversation).content)
        assertEquals(listOf(1, 0), assertIs<MessageContent.Poll>(
            assertNotNull(service.loadedMessage(pollId)).content).poll.options.map { it.votes })
        // A version-8 ID is a public QoS hint, not permission to hide a real text bubble.
        val disguised = record.copy(content = SealedContent.encodeMls(
            MessageContent.Text("Hidden text"), SealedContent.Context(conversation, record.clientId)))
        assertFailsWith<MlsContentRejected> { disguised.toMessage(conversation) }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed),
            service.sendInline(conversation, MlsSilentEventIds.newClientId(), MessageContent.Text("No")))
        assertEquals(2, native.prepareCalls)
        // Historical/non-reserved UUIDs must not be reinterpreted as silent actions.
        assertFalse(MlsSilentEventIds.isSilent(client))
        assertFalse(MlsSilentEventIds.isSilent("88888888-8888-8888-8888-888888888888"))
    }

    @Test
    fun forgedSilentHintForIncomingTextDoesNotAdvanceTheNativeReceiveCursor() = runTest {
        val forgedId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val forgedClient = "bbbbbbbb-bbbb-8e2e-8bbb-bbbbbbbbbbbb"
        remote.rows += remote.row(forgedId, forgedClient, conversation, bob)
        native.incomingContent[forgedId] = text(forgedClient, "must not be silently delivered")
        val results = watch(service())
        assertTrue(results.any { it is AppResult.Failure })
        assertTrue(native.completed.isEmpty(), "The fake receiver must not commit a forged hidden text")
        assertNull(native.receiveCursor(alice, conversation), "The next feed read must retry this exact wire")
    }

    @Test
    fun peerAndSecondInstallationVotesAreTalliedOncePerAccountFromCompletedHistory() = runTest {
        val pollClient = client
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Which?", listOf("First", "Second"), multiple = false), pollClient))
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(conversation, pollClient, poll))
        val pollId = remote.rows.single().id
        watch(service)
        val first = poll.poll.options[0].id
        val second = poll.poll.options[1].id
        val preTargetId = "11111111-2222-3333-4444-555555555555"
        val preClient = "11111111-2222-3333-4444-666666666666"
        remote.rows += remote.row(preTargetId, preClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T11:59:00Z"))
        native.incomingContent[preTargetId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(first)),
            SealedContent.Context(conversation, preClient))
        val bobId = "22222222-2222-3333-4444-555555555555"
        val bobClient = "22222222-2222-3333-4444-666666666666"
        remote.rows += remote.row(bobId, bobClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[bobId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(second)),
            SealedContent.Context(conversation, bobClient))
        changes.tryEmit(Unit)
        runCurrent()
        fun result() = assertIs<MessageContent.Poll>(assertNotNull(service.loadedMessage(pollId)).content).poll
        assertEquals(listOf(0, 1), result().options.map { it.votes },
            "A later relay-ordered vote supersedes the earlier vote despite their timestamps")
        val aliceId = "33333333-2222-3333-4444-555555555555"
        val aliceClient = "33333333-2222-3333-4444-666666666666"
        remote.rows += remote.row(aliceId, aliceClient, conversation, alice,
            senderDeviceId = "alice-tablet-02", createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[aliceId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(first)),
            SealedContent.Context(conversation, aliceClient))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf(1, 1), result().options.map { it.votes })
        assertTrue(result().options.first().selected)
        val aliceNewId = "44444444-2222-3333-4444-555555555555"
        val aliceNewClient = "44444444-2222-3333-4444-666666666666"
        remote.rows += remote.row(aliceNewId, aliceNewClient, conversation, alice,
            senderDeviceId = "alice-laptop-03", createdAt = Instant.parse("2026-12-08T12:03:00Z"))
        native.incomingContent[aliceNewId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(second)),
            SealedContent.Context(conversation, aliceNewClient))
        // A newer malformed cross-poll choice is ignored; do not suppress the earlier valid vote.
        val badId = "55555555-2222-3333-4444-555555555555"
        val badClient = "55555555-2222-3333-4444-666666666666"
        remote.rows += remote.row(badId, badClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:04:00Z"))
        native.incomingContent[badId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf("77777777-7777-7777-7777-777777777777/0")),
            SealedContent.Context(conversation, badClient))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf(0, 2), result().options.map { it.votes })
        assertEquals(listOf(false, true), result().options.map { it.selected })
        assertFalse(service.hasAuthenticatedMessage(conversation, badId) == true)
        val cold = service()
        watch(cold)
        assertEquals(listOf(0, 2), assertIs<MessageContent.Poll>(
            assertNotNull(cold.loadedMessage(pollId)).content).poll.options.map { it.votes },
            "A cold window rebuilds counts from native history, not the previous UI state")
        assertEquals(1, native.prepareCalls, "Receiving votes prepares no wires beyond the poll itself")
        assertTrue(remote.sent.size == 1)
    }

    @Test
    fun retractedPollCannotBeVotedOnOrKeepVisibleCounts() = runTest {
        val service = service()
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Which?", listOf("Yes", "No"), multiple = false), client))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(conversation, client, poll))
        val pollId = remote.rows.single().id
        watch(service)
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendPollVote(pollId,
            listOf(poll.poll.options.first().id), alice,
            "55555555-5555-5555-5555-555555555555"))
        val deleted = assertIs<MlsTextSendOutcome.Confirmed>(service.sendRetraction(
            pollId, alice, Instant.parse("2026-12-08T12:05:00Z"),
            "66666666-6666-6666-6666-666666666666"))
        assertEquals(MessageContent.Deleted, service.loadedMessage(pollId)?.content)
        assertNull(service.loadedMessage(deleted.messageId))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendPollVote(
            pollId, listOf(poll.poll.options.last().id), alice))
        assertEquals(3, native.prepareCalls)
    }

    @Test
    fun pollAndVoteDecoderRejectsForgedCountsIdsQuotesAndUnboundTargets() {
        val pollClient = client
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Where?", listOf("Here", "There"), multiple = false), pollClient))
        val pollId = "99999999-9999-9999-9999-000000000001"
        val voteId = "99999999-9999-9999-9999-000000000002"
        fun opened(id: String, clientId: String, value: MessageContent,
                   reply: ReplyPreview? = null, mentions: List<UserId> = emptyList()): MlsOpenedApplicationMessage =
            MlsOpenedApplicationMessage(id, conversation, clientId, bob, "peer-phone-01",
                groupId, 1, Instant.parse("2026-12-08T12:01:00Z"), SealedContent.encodeMls(
                    value, SealedContent.Context(conversation, clientId), reply, mentions))
        assertEquals(poll, opened(pollId, pollClient, poll).toMessage(conversation).content)
        assertFailsWith<MlsContentRejected> {
            opened(pollId, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", poll).toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(pollId, pollClient, poll.copy(poll = poll.poll.copy(options =
                poll.poll.options.mapIndexed { index, option ->
                    if (index == 0) option.copy(votes = 1) else option
                }))).toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(pollId, pollClient, poll.copy(poll = poll.poll.copy(votesAvailable = true)))
                .toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(pollId, pollClient, poll.copy(poll = poll.poll.copy(question = " untrimmed ")))
                .toMessage(conversation)
        }
        val vote = MessageContent.PollVote(MessageId(pollId), listOf(poll.poll.options.first().id))
        assertEquals(vote, opened(voteId, "88888888-8888-8888-8888-888888888888", vote)
            .toMessage(conversation).content)
        for (bad in listOf(
            vote.copy(targetMessageId = MessageId("not-a-uuid")),
            vote.copy(targetMessageId = MessageId(voteId)),
            vote.copy(optionIds = listOf("oversized")),
            vote.copy(optionIds = listOf(vote.optionIds.first(), vote.optionIds.first())),
        )) assertFailsWith<MlsContentRejected> {
            opened(voteId, "88888888-8888-8888-8888-888888888888", bad)
                .toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(voteId, "88888888-8888-8888-8888-888888888888", vote,
                ReplyPreview(MessageId(pollId), UserId(bob), MessageKind.Poll, "question"))
                .toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(voteId, "88888888-8888-8888-8888-888888888888", vote,
                mentions = listOf(UserId(alice))).toMessage(conversation)
        }
        assertNull(MlsPollContent.canonicalChoices(poll.poll, poll.poll.options.map { it.id }),
            "A single-choice poll cannot accept two options in one ballot")
        assertEquals(emptyList(), MlsPollContent.canonicalChoices(poll.poll, emptyList()))
        assertNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Where?", listOf("Same", "Same"), multiple = false), pollClient))
        assertNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Where?", listOf("Here", "There"), multiple = false), "not-a-uuid"))
    }

    @Test
    fun malformedIncomingBallotStopsOrderedNativeCursorBeforeFollowingMessages() = runTest {
        val pollId = "99999999-9999-9999-9999-000000000001"
        val voteId = "99999999-9999-9999-9999-000000000002"
        val nextId = "99999999-9999-9999-9999-000000000003"
        remote.rows += remote.row(pollId, client, conversation, bob)
        native.incomingContent[pollId] = SealedContent.encodeMls(requireNotNull(
            MlsPollContent.fromDraft(MessageDraft.Poll("Lunch?", listOf("Yes", "No"), false), client)),
            SealedContent.Context(conversation, client))
        val voteClient = "55555555-5555-5555-5555-555555555555"
        remote.rows += remote.row(voteId, voteClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[voteId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf("bad-id/0")),
            SealedContent.Context(conversation, voteClient))
        val nextClient = "66666666-6666-6666-6666-666666666666"
        remote.rows += remote.row(nextId, nextClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[nextId] = text(nextClient, "must not skip ballot")
        val service = service()
        val results = watch(service)
        assertEquals(listOf(pollId), native.completed)
        assertEquals(1L, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertNull(service.loadedMessage(nextId))
        assertTrue(results.any { it is AppResult.Failure }, "A bad signed wire is not silently skipped")
    }

    @Test
    fun ownEditUsesVerifiedNativeOutboxAndUpdatesTimelineSearchAndLaterReactions() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "old private text"))
        val targetId = remote.rows.single().id
        val observed = watch(service)
        val editClient = "55555555-5555-5555-5555-555555555555"
        val at = Instant.parse("2026-12-08T12:05:00Z")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, editClient, MessageContent.Edit(MessageId(targetId), "new private text")))
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendEdit(targetId, "new private text", alice, at, editClient))
        assertEquals(1, native.prepareCalls)
        verified = true
        val sent = assertIs<MlsTextSendOutcome.Confirmed>(
            service.sendEdit(targetId, "new private text", alice, at, editClient))
        assertEquals(MessageContent.Edit(MessageId(targetId), "new private text"),
            native.authenticatedRecord(alice, conversation, sent.messageId)?.toMessage(conversation)?.content)
        assertNull(service.loadedMessage(sent.messageId), "An edit is an event, never a bubble")
        val updated = assertNotNull(service.loadedMessage(targetId))
        assertEquals(MessageContent.Text("new private text"), updated.content)
        assertEquals(Instant.parse("2026-12-08T12:00:00Z"), updated.editedAt)
        assertEquals(listOf(targetId), assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.map { it.id.value })
        assertTrue(assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "old private text", null)).data.items.isEmpty())
        assertEquals(listOf(targetId), assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "new private text", null)).data.items.map { it.id.value })
        assertEquals(AppResult.Success(Unit), service.setStarred(targetId, true))
        assertEquals(MessageContent.Text("new private text"), assertIs<AppResult.Success<List<Message>>>(
            service.starred(null, 10)).data.single().content)
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendReaction(targetId, "👍", alice,
            "66666666-6666-6666-6666-666666666666"))
        assertEquals(listOf(MessageReaction(UserId(alice), "👍")),
            service.loadedMessage(targetId)?.reactions)
        val forwarded = assertIs<MlsTextSendOutcome.Confirmed>(service.forwardInline(
            targetId, conversation, "77777777-7777-7777-7777-777777777777", alice))
        assertEquals(MessageContent.Text("new private text"), native.authenticatedRecord(
            alice, conversation, forwarded.messageId)?.toMessage(conversation)?.content)
        assertEquals(4, remote.sent.size)
    }

    @Test
    fun captionReplacementAndRemovalKeepTheOriginalProtectedMediaKey() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        val source = MediaSource.Remote(
            "mls/$conversation/$alice/$targetClient/0.bin",
            FileKey("A".repeat(43), "B".repeat(11), 64 * 1024), 4,
            fileExtension = "jpg",
        )
        val original = MessageContent.Image(ImageAttachment(source, sizeBytes = 4,
            mimeType = "image/jpeg"), "old caption")
        remote.rows += remote.row(targetId, targetClient, conversation, alice,
            senderDeviceId = device)
        native.incomingContent[targetId] = SealedContent.encodeMls(original,
            SealedContent.Context(conversation, targetClient))
        val service = service()
        watch(service)
        val at = Instant.parse("2026-12-08T12:05:00Z")
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendEdit(targetId, "new caption", alice, at,
            "55555555-5555-5555-5555-555555555555"))
        assertEquals(original.copy(caption = "new caption"), service.loadedMessage(targetId)?.content)
        assertTrue(assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "old caption", null)).data.items.isEmpty())
        assertEquals(listOf(targetId), assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "new caption", null)).data.items.map { it.id.value })
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendEdit(targetId, null, alice, at,
            "66666666-6666-6666-6666-666666666666"))
        assertEquals(original.copy(caption = null), service.loadedMessage(targetId)?.content)
        assertEquals(original, native.authenticatedRecord(alice, conversation, targetId)
            ?.toMessage(conversation)?.content, "The original encrypted media key is never rewritten")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendEdit(
            targetId, "too late", alice, Instant.parse("2026-12-08T12:16:00Z")))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendRetraction(targetId, alice,
            Instant.parse("2026-12-08T12:06:00Z"),
            "77777777-7777-7777-7777-777777777777"))
        assertEquals(MessageContent.Deleted, service.loadedMessage(targetId)?.content)
        assertEquals(original, native.authenticatedRecord(alice, conversation, targetId)
            ?.toMessage(conversation)?.content, "Retraction never removes the original encrypted media key")
    }

    @Test
    fun peerCannotEditSomeoneElsesMessageOrRewriteItOutsideTheTimeWindow() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "original"))
        val targetId = remote.rows.single().id
        watch(service)
        val forgedId = "33333333-4444-4444-4444-444444444444"
        val forgedClient = "55555555-4444-4444-4444-444444444444"
        remote.rows += remote.row(forgedId, forgedClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[forgedId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(targetId), "unauthorized"),
            SealedContent.Context(conversation, forgedClient))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("original"), service.loadedMessage(targetId)?.content)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed),
            service.sendEdit(targetId, "too late", alice, Instant.parse("2026-12-08T12:16:00Z")))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed),
            service.sendEdit(forgedId, "cannot edit event", alice, Instant.parse("2026-12-08T12:02:00Z")))
        assertEquals(1, native.prepareCalls)
    }

    @Test
    fun relayTimestampCrossingEditWindowDoesNotClaimThatTheEditApplied() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "original"))
        val targetId = remote.rows.single().id
        watch(service)
        remote.onSend = {
            val prepared = remote.sent.last()
            remote.rows += remote.row(
                "99999999-9999-9999-9999-000000000002", prepared.clientId,
                conversation, alice, senderDeviceId = device, wire = prepared.wire,
                createdAt = Instant.parse("2026-12-08T12:16:00Z"),
            ).copy(roster = prepared.roster)
        }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendEdit(
            targetId, "late arrival", alice, Instant.parse("2026-12-08T12:05:00Z"),
            "55555555-5555-5555-5555-555555555555"))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("original"), service.loadedMessage(targetId)?.content)
        assertEquals(2, native.prepareCalls, "The relay accepted a wire, but recipients reject its late edit")
    }

    @Test
    fun greatlyReversedRelayTimestampCannotBypassEditWindowEvenIfOrderIsLater() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "original"))
        val targetId = remote.rows.single().id
        watch(service)
        remote.onSend = {
            val prepared = remote.sent.last()
            remote.rows += remote.row(
                "99999999-9999-9999-9999-000000000003", prepared.clientId,
                conversation, alice, senderDeviceId = device, wire = prepared.wire,
                createdAt = Instant.parse("2026-12-08T11:40:00Z"),
            ).copy(roster = prepared.roster)
        }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendEdit(
            targetId, "impossible timestamp", alice, Instant.parse("2026-12-08T12:05:00Z"),
            "55555555-5555-5555-5555-555555555555"))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("original"), service.loadedMessage(targetId)?.content)
    }

    @Test
    fun incomingAuthenticatedPeerEditChangesTheOriginalWithoutAnExtraBubbleOrWidgetEntry() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        val editId = "22222222-2222-3333-4444-555555555555"
        val editClient = "22222222-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "old peer text")
        remote.rows += remote.row(editId, editClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:03:00Z"))
        native.incomingContent[editId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(targetId), "new peer text"),
            SealedContent.Context(conversation, editClient))
        val service = service()
        val observed = watch(service)
        val timeline = assertIs<AppResult.Success<MessageTimeline>>(observed.last()).data.messages
        assertEquals(listOf(targetId), timeline.map { it.id.value })
        assertEquals(MessageContent.Text("new peer text"), timeline.single().content)
        assertEquals(Instant.parse("2026-12-08T12:03:00Z"), timeline.single().editedAt)
        assertEquals(listOf(targetId), NativeMlsWidgetMetadataSource(native, owner)
            .recent(alice, listOf(conversation), 3).single().incoming.map { it.messageId })
        assertTrue(assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "old peer text", null)).data.items.isEmpty())
        assertEquals(listOf(targetId), assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "new peer text", null)).data.items.map { it.id.value })
    }

    @Test
    fun anEditOutsideTheFirstVisiblePageIsAppliedWhenOlderHistoryLoads() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        val editId = "22222222-2222-3333-4444-555555555555"
        val editClient = "22222222-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "old outside window")
        remote.rows += remote.row(editId, editClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:00:01Z"))
        native.incomingContent[editId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(targetId), "new outside window"),
            SealedContent.Context(conversation, editClient))
        for (number in 2..105) {
            val suffix = number.toString().padStart(12, '0')
            val id = "77777777-7777-4777-8777-$suffix"
            val rowClient = "88888888-8888-4888-8888-$suffix"
            remote.rows += remote.row(id, rowClient, conversation, bob,
                createdAt = Instant.fromEpochSeconds(
                    Instant.parse("2026-12-08T12:00:00Z").epochSeconds + number))
            native.incomingContent[id] = text(rowClient, "later $number")
        }
        val service = service()
        val observed = watch(service)
        assertNull(service.loadedMessage(targetId))
        assertEquals(AppResult.Success(Unit), service.loadOlder(conversation))
        runCurrent()
        val opened = assertNotNull(service.loadedMessage(targetId))
        assertEquals(MessageContent.Text("new outside window"), opened.content)
        assertEquals(Instant.parse("2026-12-08T12:00:01Z"), opened.editedAt)
        assertEquals(targetId, assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.last().id.value)
        val transcript = assertIs<AppResult.Success<String>>(service.exportLocalTranscript(conversation)).data
        assertTrue("new outside window" in transcript)
        assertFalse("old outside window" in transcript)
        assertTrue("later 105" in transcript, "export must page beyond the visible chat window")
    }

    @Test
    fun editsReactionsAndRetractionsFollowRelayOrderEvenWhenTimestampsRunBackwards() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        val reactionId = "22222222-2222-3333-4444-555555555555"
        val reactionClient = "22222222-2222-3333-4444-666666666666"
        val editId = "33333333-2222-3333-4444-555555555555"
        val editClient = "33333333-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:05:00Z"))
        native.incomingContent[targetId] = text(targetClient, "original")
        remote.rows += remote.row(reactionId, reactionClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:04:00Z"))
        native.incomingContent[reactionId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(targetId), "👍"),
            SealedContent.Context(conversation, reactionClient))
        remote.rows += remote.row(editId, editClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:03:00Z"))
        native.incomingContent[editId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(targetId), "edited after original"),
            SealedContent.Context(conversation, editClient))
        val service = service()
        val results = watch(service)
        val target = assertNotNull(service.loadedMessage(targetId))
        assertEquals(MessageContent.Text("edited after original"), target.content)
        assertEquals(listOf(MessageReaction(UserId(bob), "👍")), target.reactions)
        assertEquals(listOf(targetId), assertIs<AppResult.Success<MessageTimeline>>(
            results.last()).data.messages.map { it.id.value })
        assertEquals(listOf(3L, 2L, 1L), native.historyByDeliveryOrder(
            alice, conversation, null, 10).map { it.deliveryOrder })
        val removedId = "44444444-2222-3333-4444-555555555555"
        val removedClient = "44444444-2222-3333-4444-666666666666"
        remote.rows += remote.row(removedId, removedClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[removedId] = SealedContent.encodeMls(
            MessageContent.Retraction(MessageId(targetId)),
            SealedContent.Context(conversation, removedClient))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Deleted, service.loadedMessage(targetId)?.content)
        val cold = service()
        watch(cold)
        assertEquals(MessageContent.Deleted, cold.loadedMessage(targetId)?.content,
            "Cold-start projection must use the same authenticated relay order")
    }

    @Test
    fun latestPollVoteIsTheLastRelayOrderNotTheLargestTimestampOrUuid() = runTest {
        val pollId = "33333333-2222-3333-4444-555555555555"
        val pollClient = "33333333-2222-3333-4444-666666666666"
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Which?", listOf("First", "Second"), multiple = false), pollClient))
        remote.rows += remote.row(pollId, pollClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:05:00Z"))
        native.incomingContent[pollId] = SealedContent.encodeMls(
            poll, SealedContent.Context(conversation, pollClient))
        val firstId = "55555555-2222-3333-4444-555555555555"
        val firstClient = "55555555-2222-3333-4444-666666666666"
        remote.rows += remote.row(firstId, firstClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:04:00Z"))
        native.incomingContent[firstId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(poll.poll.options.first().id)),
            SealedContent.Context(conversation, firstClient))
        val secondId = "11111111-2222-3333-4444-555555555555"
        val secondClient = "11111111-2222-3333-4444-666666666666"
        remote.rows += remote.row(secondId, secondClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:03:00Z"))
        native.incomingContent[secondId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(pollId), listOf(poll.poll.options.last().id)),
            SealedContent.Context(conversation, secondClient))
        val service = service()
        watch(service)
        val result = assertIs<MessageContent.Poll>(assertNotNull(service.loadedMessage(pollId)).content).poll
        assertEquals(listOf(0, 1), result.options.map { it.votes })
        assertEquals(listOf(false, false), result.options.map { it.selected })
    }

    @Test
    fun mutationThatPredatesItsOwnTargetCannotBeProjectedEvenIfAnotherSelectedTargetIsOlder() = runTest {
        val oldId = "11111111-2222-3333-4444-555555555555"
        val oldClient = "11111111-2222-3333-4444-666666666666"
        val newerId = "33333333-2222-3333-4444-555555555555"
        val newerClient = "33333333-2222-3333-4444-666666666666"
        val reactionId = "22222222-2222-3333-4444-555555555555"
        val reactionClient = "22222222-2222-3333-4444-666666666666"
        remote.rows += remote.row(oldId, oldClient, conversation, bob)
        native.incomingContent[oldId] = text(oldClient, "old")
        remote.rows += remote.row(reactionId, reactionClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[reactionId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(newerId), "❤️"),
            SealedContent.Context(conversation, reactionClient))
        val earlyDeleteId = "22222222-2222-3333-4444-555555555556"
        val earlyDeleteClient = "22222222-2222-3333-4444-666666666667"
        remote.rows += remote.row(earlyDeleteId, earlyDeleteClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:01Z"))
        native.incomingContent[earlyDeleteId] = SealedContent.encodeMls(
            MessageContent.Retraction(MessageId(newerId)),
            SealedContent.Context(conversation, earlyDeleteClient))
        remote.rows += remote.row(newerId, newerClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[newerId] = text(newerClient, "newer")
        val observed = watch(service())
        val messages = assertIs<AppResult.Success<MessageTimeline>>(observed.last()).data.messages
        assertEquals(listOf(newerId, oldId), messages.map { it.id.value })
        assertEquals(MessageContent.Text("newer"), messages.first().content)
        assertTrue(messages.all { it.reactions.isEmpty() })
    }

    @Test
    fun incomingEditRejectsUnboundTargetsMalformedTextAndQuotedEvents() {
        val eventId = "33333333-4444-4444-4444-444444444444"
        val eventClient = "55555555-4444-4444-4444-444444444444"
        val row = remote.row(eventId, eventClient, conversation, bob)
        fun opened(content: MessageContent.Edit, reply: ReplyPreview? = null): MlsOpenedApplicationMessage =
            MlsOpenedApplicationMessage(row.id, conversation, row.clientId, bob,
                row.senderDeviceId, groupId, 1, row.createdAt, SealedContent.encodeMls(
                    content, SealedContent.Context(conversation, row.clientId), reply))
        val target = MessageId("11111111-2222-3333-4444-555555555555")
        for (bad in listOf(
            MessageContent.Edit(MessageId("not-a-uuid"), "new text"),
            MessageContent.Edit(MessageId(eventId), "self edit"),
            MessageContent.Edit(target, "  unnormalized text  "),
            MessageContent.Edit(target, " "),
        )) assertFailsWith<MlsContentRejected> { opened(bad).toMessage(conversation) }
        val quote = ReplyPreview(target, UserId(bob), MessageKind.Text, "old quote")
        assertFailsWith<MlsContentRejected> {
            opened(MessageContent.Edit(target, "new text"), quote).toMessage(conversation)
        }
    }

    @Test
    fun incomingRetractionCannotCarryMalformedTargetAQuoteOrMentions() {
        val eventId = "33333333-4444-4444-4444-444444444444"
        val eventClient = "55555555-4444-4444-4444-444444444444"
        val row = remote.row(eventId, eventClient, conversation, bob)
        val target = MessageId("11111111-2222-3333-4444-555555555555")
        fun opened(value: MessageContent.Retraction, reply: ReplyPreview? = null,
                   mentions: List<UserId> = emptyList()): MlsOpenedApplicationMessage =
            MlsOpenedApplicationMessage(row.id, conversation, row.clientId, bob,
                row.senderDeviceId, groupId, 1, row.createdAt, SealedContent.encodeMls(
                    value, SealedContent.Context(conversation, row.clientId), reply, mentions))
        assertFailsWith<MlsContentRejected> {
            opened(MessageContent.Retraction(MessageId("not-a-uuid"))).toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(MessageContent.Retraction(MessageId(eventId))).toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(MessageContent.Retraction(target), ReplyPreview(target, UserId(bob),
                MessageKind.Text, "quoted")).toMessage(conversation)
        }
        assertFailsWith<MlsContentRejected> {
            opened(MessageContent.Retraction(target), mentions = listOf(UserId(alice)))
                .toMessage(conversation)
        }
    }

    @Test
    fun ownRetractionProducesATombstoneWithoutLeakingOldTextOrUsingLegacyDeletion() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "private original"))
        val targetId = remote.rows.single().id
        val observed = watch(service)
        val now = Instant.parse("2026-12-08T12:05:00Z")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, "55555555-5555-5555-5555-555555555555",
            MessageContent.Retraction(MessageId(targetId))))
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired), service.sendRetraction(
            targetId, alice, now, "55555555-5555-5555-5555-555555555555"))
        verified = true
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendEdit(targetId, "private updated", alice, now))
        assertTrue(MlsSilentEventIds.isSilent(remote.rows.last().clientId))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendReaction(targetId, "👍", alice))
        assertTrue(MlsSilentEventIds.isSilent(remote.rows.last().clientId))
        assertEquals(AppResult.Success(Unit), service.setStarred(targetId, true))
        val deleted = assertIs<MlsTextSendOutcome.Confirmed>(service.sendRetraction(targetId, alice, now))
        assertTrue(MlsSilentEventIds.isSilent(remote.rows.last().clientId))
        assertEquals(MessageContent.Retraction(MessageId(targetId)), native.authenticatedRecord(
            alice, conversation, deleted.messageId)?.toMessage(conversation)?.content)
        assertNull(service.loadedMessage(deleted.messageId), "A retraction cannot be a second chat bubble")
        val message = assertNotNull(service.loadedMessage(targetId))
        assertEquals(MessageContent.Deleted, message.content)
        assertNull(message.editedAt)
        assertTrue(message.reactions.isEmpty())
        assertEquals(MessageContent.Deleted, assertIs<AppResult.Success<List<Message>>>(
            service.starred(null, 10)).data.single().content)
        assertEquals(listOf(targetId), assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.map { it.id.value })
        assertTrue(assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "private updated", null)).data.items.isEmpty())
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendEdit(
            targetId, "cannot revive", alice, now))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendReaction(
            targetId, "❤️", alice))
        assertEquals(MessageContent.Text("private original"), native.authenticatedRecord(
            alice, conversation, targetId)?.toMessage(conversation)?.content)
        assertEquals(4, remote.sent.size)
    }

    @Test
    fun aRelayAckAfterTheDeleteWindowCannotReportACompletedRetraction() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "original"))
        val targetId = remote.rows.single().id
        watch(service)
        remote.onSend = {
            val prepared = remote.sent.last()
            remote.rows += remote.row("99999999-9999-9999-9999-000000000002",
                prepared.clientId, conversation, alice, senderDeviceId = device,
                wire = prepared.wire, createdAt = Instant.parse("2026-12-10T12:01:00Z"),
            ).copy(roster = prepared.roster)
        }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendRetraction(
            targetId, alice, Instant.parse("2026-12-08T12:05:00Z"),
            "55555555-5555-5555-5555-555555555555"))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("original"), service.loadedMessage(targetId)?.content)
    }

    @Test
    fun recipientAppliesOnlyTheAuthorsInWindowRetractionWithoutAnExtraMessage() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "visible only until withdrawn")
        val service = service()
        val observed = watch(service)
        fun append(id: String, clientId: String, senderId: String, createdAt: Instant) {
            remote.rows += remote.row(id, clientId, conversation, senderId, createdAt = createdAt)
            native.incomingContent[id] = SealedContent.encodeMls(
                MessageContent.Retraction(MessageId(targetId)), SealedContent.Context(conversation, clientId))
        }
        append("22222222-2222-3333-4444-555555555555",
            "22222222-2222-3333-4444-666666666666", alice,
            Instant.parse("2026-12-08T12:01:00Z"))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("visible only until withdrawn"),
            service.loadedMessage(targetId)?.content, "A different MLS signer cannot retract Bob's message")
        append("33333333-2222-3333-4444-555555555555",
            "33333333-2222-3333-4444-666666666666", bob,
            Instant.parse("2026-12-10T12:01:00Z"))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(MessageContent.Text("visible only until withdrawn"),
            service.loadedMessage(targetId)?.content, "A late event cannot erase an old message")
        val validId = "44444444-2222-3333-4444-555555555555"
        append(validId, "44444444-2222-3333-4444-666666666666", bob,
            Instant.parse("2026-12-08T12:02:00Z"))
        changes.tryEmit(Unit)
        runCurrent()
        val tombstone = assertNotNull(service.loadedMessage(targetId))
        assertEquals(MessageContent.Deleted, tombstone.content)
        assertEquals(MessageContent.Deleted, MlsMessageMutationProjection.apply(native, owner, alice,
            conversation, listOf(tombstone)).single().content,
            "Reprojecting a previously deleted older page must not restore its old body")
        assertEquals(listOf(targetId), assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.map { it.id.value })
        assertFalse(service.hasAuthenticatedMessage(conversation, validId) == true)
        assertEquals(listOf(targetId), NativeMlsWidgetMetadataSource(native, owner)
            .recent(alice, listOf(conversation), 5).single().incoming.map { it.messageId })
    }

    @Test
    fun boundReactionReachesNativeOutboxButCannotBeSentAsGenericInlineContent() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "respond to me")
        val service = service()
        watch(service)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, "55555555-5555-5555-5555-555555555555",
            MessageContent.Reaction(MessageId(targetId), "👍"),
        ))
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendReaction(targetId, "👍", alice, client))
        assertEquals(0, native.prepareCalls)
        verified = true
        val sent = assertIs<MlsTextSendOutcome.Confirmed>(service.sendReaction(targetId, "👍", alice, client))
        val event = assertIs<MessageContent.Reaction>(assertNotNull(native.authenticatedRecord(
            alice, conversation, sent.messageId)).toMessage(conversation).content)
        assertEquals(targetId, event.targetMessageId.value)
        assertEquals("👍", event.emoji)
        assertEquals(listOf(MessageReaction(UserId(alice), "👍")),
            service.loadedMessage(targetId)?.reactions)
        assertNull(service.loadedMessage(sent.messageId), "The wire is an event, not a chat bubble")
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
    }

    @Test
    fun peerReactionAndRemovalProjectAcrossNativeHistoryWithoutAPlaintextSidecar() = runTest {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val targetClient = "11111111-2222-3333-4444-666666666666"
        val reactionId = "22222222-2222-3333-4444-555555555555"
        val reactionClient = "22222222-2222-3333-4444-666666666666"
        val removalId = "33333333-2222-3333-4444-555555555555"
        val removalClient = "33333333-2222-3333-4444-666666666666"
        remote.rows += remote.row(targetId, targetClient, conversation, bob)
        native.incomingContent[targetId] = text(targetClient, "target")
        remote.rows += remote.row(reactionId, reactionClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        native.incomingContent[reactionId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(targetId), "❤️"),
            SealedContent.Context(conversation, reactionClient))
        val service = service()
        val observed = watch(service)
        assertEquals(listOf(MessageReaction(UserId(bob), "❤️")),
            assertIs<AppResult.Success<MessageTimeline>>(observed.last()).data.messages.single().reactions)
        assertFalse(service.hasAuthenticatedMessage(conversation, reactionId) == true)
        assertEquals(MlsReadBoundary.Ready(MessageId(reactionId), 2L),
            service.readBoundary(conversation, targetId))
        remote.rows += remote.row(removalId, removalClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:02:00Z"))
        native.incomingContent[removalId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(targetId), null),
            SealedContent.Context(conversation, removalClient))
        changes.tryEmit(Unit)
        runCurrent()
        assertEquals(emptyList(), service.loadedMessage(targetId)?.reactions)
        assertEquals(listOf(targetId, reactionId, removalId), native.completed)
        assertEquals(listOf(targetId), assertIs<AppResult.Success<MessageTimeline>>(
            observed.last()).data.messages.map { it.id.value })
        val widget = NativeMlsWidgetMetadataSource(native, owner).recent(alice, listOf(conversation), 2).single()
        assertEquals(targetId, widget.newest?.messageId)
        assertEquals(listOf(targetId), widget.incoming.map { it.messageId },
            "A reaction does not count as a second incoming message")
    }

    @Test
    fun reactionCannotTargetAnUnknownMessageOrCarryAQuoteOrInvalidEmoji() = runTest {
        val service = service()
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.sendReaction(
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "👍", alice))
        assertEquals(0, native.prepareCalls)
        val reaction = remote.row("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", conversation, bob)
        val invalid = listOf(
            MessageContent.Reaction(MessageId("not-a-uuid"), "👍"),
            MessageContent.Reaction(MessageId("11111111-2222-3333-4444-555555555555"), "🔥🔥"),
        )
        for (event in invalid) {
            val row = MlsOpenedApplicationMessage(reaction.id, conversation, reaction.clientId,
                bob, reaction.senderDeviceId, groupId, 1, reaction.createdAt,
                SealedContent.encodeMls(event, SealedContent.Context(conversation, reaction.clientId)))
            assertFailsWith<MlsContentRejected> { row.toMessage(conversation) }
        }
        val quoted = MlsOpenedApplicationMessage(reaction.id, conversation, reaction.clientId,
            bob, reaction.senderDeviceId, groupId, 1, reaction.createdAt,
            SealedContent.encodeMls(invalid.last().copy(emoji = "👍"),
                SealedContent.Context(conversation, reaction.clientId),
                ReplyPreview(MessageId("cccccccc-cccc-cccc-cccc-cccccccccccc"), UserId(bob),
                    MessageKind.Text, "quoted")))
        assertFailsWith<MlsContentRejected> { quoted.toMessage(conversation) }
    }

    @Test
    fun titleValidationMatchesTheNativeIndexBeforeAnyWireIsPrepared() = runTest {
        val service = service()
        assertNull(normalizedMlsGroupTitle("My\u0085group"), "C1 control characters are not native titles")
        assertEquals("😀".repeat(32), normalizedMlsGroupTitle("😀".repeat(32)))
        assertNull(normalizedMlsGroupTitle("😀".repeat(33)), "Kotlin counts UTF-16 code units")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed),
            service.sendGroupTitle(conversation, "My\u0085group", alice))
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun groupTitleUsesBoundNativeOutboxAndCannotBeForgedThroughInlineSystemSend() = runTest {
        remote.senderWasGroupAdmin = true // Immutable server-side role snapshot for the test send.
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendGroupTitle(conversation, "  Family plans  ", alice))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
        val reopened = native.history(alice, conversation, null, 10).single().toMessage(conversation)
        val event = assertIs<MessageContent.System>(reopened.content).event
        assertEquals(GroupMembershipEvent.Kind.TitleChanged, event.kind)
        assertEquals("Family plans", event.newTitle)
        assertEquals("", event.actorName)
        assertEquals("", event.memberName)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, client, MessageContent.System(event),
        ))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
    }

    private fun photo(): String = requireNotNull(MlsGroupPhotoInline.normalize(
        ImageKodec.encodePng(KiteBitmap(32, 24, IntArray(32 * 24) { 0xFF2876AD.toInt() })),
    ))

    @Test
    fun groupPhotoAndRemovalRequireVerifiedNativeSendAndExactAdminAck() = runTest {
        remote.senderWasGroupAdmin = true
        val service = service()
        val png = photo()
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendGroupPhoto(conversation, png, alice, client))
        assertEquals(0, native.prepareCalls)
        verified = true
        val changed = assertIs<MlsTextSendOutcome.Confirmed>(
            service.sendGroupPhoto(conversation, png, alice, client))
        val event = assertIs<MessageContent.System>(assertNotNull(native.authenticatedRecord(
            alice, conversation, changed.messageId)).toMessage(conversation).content).event
        assertEquals(GroupMembershipEvent.Kind.PhotoChanged, event.kind)
        assertEquals(png, event.newPhoto)
        assertEquals(null, event.newTitle)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, "55555555-5555-5555-5555-555555555555", MessageContent.System(event),
        ))
        val removed = assertIs<MlsTextSendOutcome.Confirmed>(service.sendGroupPhoto(
            conversation, null, alice, "66666666-6666-6666-6666-666666666666"))
        val removal = assertIs<MessageContent.System>(assertNotNull(native.authenticatedRecord(
            alice, conversation, removed.messageId)).toMessage(conversation).content).event
        assertEquals(GroupMembershipEvent.Kind.PhotoChanged, removal.kind)
        assertNull(removal.newPhoto)
        assertEquals(2, remote.sent.size)
    }

    @Test
    fun uncertainPhotoTransportRetriesTheSameProtectedClientIdAndWire() = runTest {
        remote.senderWasGroupAdmin = true
        val service = service()
        val png = photo()
        remote.onSend = { error("response lost before confirmation") }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network),
            service.sendGroupPhoto(conversation, png, alice, client))
        assertEquals(1, native.prepareCalls)
        val first = remote.sent.single()
        remote.onSend = {}
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendGroupPhoto(conversation, png, alice, client))
        assertEquals(1, native.prepareCalls)
        assertEquals(listOf(first, first), remote.sent, "never advance another MLS ratchet for this photo")
        assertEquals(1, remote.rows.size)
    }

    @Test
    fun photoDemotionAtTheRelayDoesNotProduceAnAuthorizedAck() = runTest {
        val outcome = service().sendGroupPhoto(conversation, photo(), alice, client)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), outcome)
        assertEquals(1, remote.sent.size) // Committed wire is never re-encrypted as a new attempt.
        assertNull(native.history(alice, conversation, null, 10).single().toVisibleMessage(conversation))
    }

    @Test
    fun photoWithoutAuthenticatedStaticPngCannotEnterTheNativeOutbox() = runTest {
        val service = service()
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed),
            service.sendGroupPhoto(conversation, "invalid-png", alice, client))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun incomingNonAdminPhotoIsSuppressedWithoutBlockingTheFollowingMessage() = runTest {
        val photoId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val photoClient = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
        val row = remote.row(photoId, photoClient, conversation, bob, deliveryOrder = 1,
            senderWasGroupAdmin = false)
        remote.rows += row
        native.incomingContent[photoId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = photo()),
        ), SealedContent.Context(conversation, photoClient))
        val nextId = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val nextClient = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        val next = remote.row(nextId, nextClient, conversation, bob, deliveryOrder = 2,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        remote.rows += next
        native.incomingContent[nextId] = text(nextClient, "still readable")
        val seen = watch(service()).filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages
        assertEquals(listOf("still readable"), seen.map { (it.content as MessageContent.Text).body })
        assertEquals(listOf(photoId, nextId), native.completed)
        assertEquals(2L, native.receiveCursor(alice, conversation)?.deliveryOrder)
    }

    @Test
    fun committedTitleIsRecoveredByExactReadbackAfterDemotionWithoutASend() = runTest {
        val title = "Family plans"
        val intent = MlsGroupTitleIntent(conversation, client, listOf(bob), title)
        val plaintext = SealedContent.encodeMls(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", title,
        )), SealedContent.Context(conversation, client))
        val wire = native.prepareContent(alice, conversation, client, plaintext, requireNotNull(remote.current)).prepared
        remote.rows += remote.row("99999999-9999-9999-9999-999999999999", client, conversation, alice,
            senderDeviceId = device, wire = wire.wire, senderWasGroupAdmin = true).copy(roster = wire.roster)
        verified = false
        remote.current = null
        val service = service()
        assertEquals(MlsTitleReadbackOutcome.Confirmed(remote.rows.single().id), service.confirmGroupTitle(intent, alice))
        assertEquals(1, native.prepareCalls) // Only the manually committed previous attempt.
        assertEquals(emptyList(), remote.sent)
        assertEquals(true, native.authenticatedRecord(alice, conversation, remote.rows.single().id)?.senderWasGroupAdmin)
        assertEquals(MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown),
            service.confirmGroupTitle(intent.copy(title = "Other family"), alice))
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun absentRelayAckRetriesOnlyTheOriginalWireThroughTheVerifiedSender() = runTest {
        val intent = MlsGroupTitleIntent(conversation, client, listOf(bob), "Family plans")
        val content = SealedContent.encodeMls(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", intent.title,
        )), SealedContent.Context(conversation, client))
        val original = native.prepareContent(alice, conversation, client, content,
            requireNotNull(remote.current)).prepared
        val service = service()
        assertEquals(MlsTitleReadbackOutcome.RetryExisting, service.confirmGroupTitle(intent, alice))
        assertEquals(emptyList(), remote.sent)
        verified = false
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendGroupTitle(conversation, intent.title, alice, client))
        assertEquals(emptyList(), remote.sent)
        verified = true
        remote.senderWasGroupAdmin = true
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendGroupTitle(conversation, intent.title, alice, client))
        assertEquals(listOf(original), remote.sent)
        assertEquals(1, native.prepareCalls)
    }

    @Test
    fun unauthorizedTitleReadbackStaysHiddenAndDoesNotPrepareAnotherWire() = runTest {
        val intent = MlsGroupTitleIntent(conversation, client, listOf(bob), "Family plans")
        assertEquals(MlsTitleReadbackOutcome.NotPrepared, service().confirmGroupTitle(intent, alice))
        val content = SealedContent.encodeMls(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", intent.title,
        )), SealedContent.Context(conversation, client))
        val wire = native.prepareContent(alice, conversation, client, content, requireNotNull(remote.current)).prepared
        remote.rows += remote.row("99999999-9999-9999-9999-999999999999", client, conversation, alice,
            senderDeviceId = device, wire = wire.wire, senderWasGroupAdmin = false).copy(roster = wire.roster)
        assertEquals(MlsTitleReadbackOutcome.Failed(MessageError.ActionNotAllowed),
            service().confirmGroupTitle(intent, alice))
        assertNull(native.authenticatedRecord(alice, conversation, remote.rows.single().id)?.toVisibleMessage(conversation))
        assertEquals(1, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun demotionAtSendDoesNotAcknowledgeANamedTitleAsReady() = runTest {
        val outcome = service().sendGroupTitle(conversation, "Family plans", alice)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), outcome)
        assertEquals(1, remote.sent.size) // Exact ciphertext was committed, never re-encrypt it.
        assertNull(native.history(alice, conversation, null, 10).single().toVisibleMessage(conversation))
    }

    @Test
    fun nonAdminTitleIsSuppressedWithoutBlockingTheFollowingMlsRatchet() = runTest {
        val titleId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val titleClient = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
        val title = remote.row(titleId, titleClient, conversation, bob, deliveryOrder = 1)
        remote.rows += title
        native.incomingContent[titleId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", "Forged title"),
        ), SealedContent.Context(conversation, titleClient))
        val nextId = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val nextClient = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        val next = remote.row(nextId, nextClient, conversation, bob, deliveryOrder = 2,
            createdAt = Instant.parse("2026-12-08T12:01:00Z"))
        remote.rows += next
        native.incomingContent[nextId] = SealedContent.encodeMls(MessageContent.Text("real message"),
            SealedContent.Context(conversation, nextClient))
        val seen = watch(service())
        assertEquals(listOf("real message"), seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.map { (it.content as MessageContent.Text).body })
        assertEquals(listOf(titleId, nextId), native.completed)
        assertEquals(2L, native.receiveCursor(alice, conversation)?.deliveryOrder)
    }

    @Test
    fun newestNativeHistorySkipsEntirePagesOfUnauthorizedTitlesWithoutLosingAnOlderMessage() = runTest {
        val oldId = "77777777-7777-7777-7777-000000000000"
        val oldClient = "88888888-8888-8888-8888-000000000000"
        remote.rows += remote.row(oldId, oldClient, conversation, bob)
        native.incomingContent[oldId] = text(oldClient, "still readable")
        repeat(150) { n ->
            val number = (n + 1).toString().padStart(12, '0')
            val id = "77777777-7777-7777-7777-$number"
            val titleClient = "88888888-8888-8888-8888-$number"
            remote.rows += remote.row(id, titleClient, conversation, bob, senderWasGroupAdmin = false)
            native.incomingContent[id] = SealedContent.encodeMls(MessageContent.System(
                GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", "Not an admin"),
            ), SealedContent.Context(conversation, titleClient))
        }
        val service = service()
        val visible = watch(service).filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(listOf(oldId), visible.messages.map { it.id.value })
        assertFalse(visible.hasOlderMessages)
        assertEquals(151, native.completed.size, "Even suppressed MLS wires must advance the receiver")
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun loadingOlderNativeHistoryCrossesSuppressedPagesAndKeepsTheNativeCursor() = runTest {
        repeat(207) { n ->
            val number = n.toString().padStart(12, '0')
            val id = "77777777-7777-7777-7777-$number"
            val rowClient = "88888888-8888-8888-8888-$number"
            remote.rows += remote.row(id, rowClient, conversation, bob, senderWasGroupAdmin = false)
            native.incomingContent[id] = if (n in 1..105) SealedContent.encodeMls(
                MessageContent.System(GroupMembershipEvent(
                    GroupMembershipEvent.Kind.TitleChanged, "", "", "Not an admin",
                )), SealedContent.Context(conversation, rowClient),
            ) else text(rowClient, "visible $n")
        }
        val service = service()
        val seen = watch(service)
        val recent = seen.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(100, recent.messages.size)
        assertTrue(recent.hasOlderMessages)
        assertEquals(AppResult.Success(Unit), service.loadOlder(conversation))
        runCurrent()
        val all = seen.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(102, all.messages.size)
        assertEquals("77777777-7777-7777-7777-000000000000", all.messages.last().id.value)
        assertFalse(all.hasOlderMessages)
        assertEquals(207, native.completed.size)
    }

    @Test
    fun titleRefusesToPrepareWhenIndependentVerificationIsMissing() = runTest {
        verified = false
        val result = service().sendGroupTitle(conversation, "Family plans", alice)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired), result)
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun titleCannotUseANewAccountAfterAdministratorCheck() = runTest {
        val service = service()
        owner.userId.value = bob
        assertEquals(MlsTextSendOutcome.Failed(MessageError.SessionExpired),
            service.sendGroupTitle(conversation, "Private plans", alice))
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun textSendUsesNativeProtectedOutboxAndShowsOnlyProtectedHistory() = runTest {
        val service = service()
        val outcome = service.sendText(conversation, client, "secret")
        assertTrue(outcome is MlsTextSendOutcome.Confirmed)
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
        assertEquals(null, native.receiveCursor(alice, conversation), "A send ack is not a receive cursor")

        val seen = watch(service)
        assertEquals(listOf("secret"), seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.map { (it.content as MessageContent.Text).body })
        assertEquals(1, native.completed.size, "Own wire is opened in receive order after the ack")
        assertEquals(remote.rows.single().id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun localStarWorksOfflineAndGlobalUnstarReloadsFromProtectedHistory() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999995", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "only in SQLCipher")
        val service = service()
        val seen = watch(service)
        assertFalse(seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single().isStarred)
        online.value = false
        runCurrent()
        assertEquals(AppResult.Success(Unit), service.setStarred(row.id, true))
        runCurrent()
        assertTrue(seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single().isStarred)
        val fromNative = assertIs<AppResult.Success<List<Message>>>(service.starred(null, 30)).data
        assertEquals(listOf(row.id), fromNative.map { it.id.value })
        assertEquals("only in SQLCipher", (fromNative.single().content as MessageContent.Text).body)
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed),
            service.setStarred("88888888-8888-8888-8888-888888888888", true))
        // A new screen/service has no timeline window. A native star page still authorizes its
        // own unstar, without scanning Room or contacting the legacy set_message_star RPC.
        val reopened = service()
        assertIs<AppResult.Success<List<Message>>>(reopened.starred(null, 30))
        assertEquals(AppResult.Success(Unit), reopened.setStarred(row.id, false))
        assertEquals(emptyList(), assertIs<AppResult.Success<List<Message>>>(reopened.starred(null, 30)).data)
    }

    @Test
    fun equalTimestampNativeStarsPageByMessageIdWithoutDroppingTheSecondRow() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999995", client, conversation, bob)
        val secondClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val second = remote.row("99999999-9999-9999-9999-999999999994", secondClient,
            conversation, bob, deliveryOrder = 2)
        remote.rows += listOf(first, second)
        native.incomingContent[first.id] = text(client, "first star")
        native.incomingContent[second.id] = text(secondClient, "second star")
        val service = service()
        watch(service)
        assertEquals(AppResult.Success(Unit), service.setStarred(first.id, true))
        assertEquals(AppResult.Success(Unit), service.setStarred(second.id, true))
        val newest = assertIs<AppResult.Success<List<Message>>>(service.starred(null, 1)).data.single()
        assertEquals(first.id, newest.id.value)
        val older = assertIs<AppResult.Success<List<Message>>>(service.starred(
            MessageCursor(newest.sentAt, newest.id), 1)).data.single()
        assertEquals(second.id, older.id.value)
        assertEquals(emptyList(), assertIs<AppResult.Success<List<Message>>>(service.starred(
            MessageCursor(older.sentAt, older.id), 1)).data)
    }

    @Test
    fun nativeHideIsLocalAndPreservesHiddenReadBoundaryAfterRestart() = runTest {
        val hidden = remote.row("99999999-9999-9999-9999-999999999995", client, conversation, bob)
        val visibleClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val visible = remote.row("99999999-9999-9999-9999-999999999994", visibleClient, conversation, bob,
            deliveryOrder = 2)
        remote.rows += listOf(hidden, visible)
        native.incomingContent[hidden.id] = text(client, "hidden local only")
        native.incomingContent[visible.id] = text(visibleClient, "still visible")
        val service = service()
        val seen = watch(service)
        assertEquals(2, seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.size)
        assertEquals(AppResult.Success(Unit), service.setStarred(hidden.id, true))
        online.value = false
        runCurrent()
        assertEquals(AppResult.Failure(MessageError.ActionNotAllowed), service.hideForMe(listOf(
            hidden.id, "88888888-8888-8888-8888-888888888888",
        )), "The entire selection must be authenticated before any local mask")
        assertEquals(listOf(hidden.id), assertIs<AppResult.Success<List<Message>>>(
            service.starred(null, 30)).data.map { it.id.value })
        assertEquals(AppResult.Failure(MessageError.ArchiveErasurePending), service.hideForMe(listOf(hidden.id)))
        runCurrent()
        assertEquals(listOf(visible.id), seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.map { it.id.value })
        assertNull(service.loadedMessage(hidden.id))
        assertTrue(assertIs<AppResult.Success<List<Message>>>(service.starred(null, 30)).data.isEmpty())
        assertTrue(assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "hidden local only", null)).data.items.isEmpty())
        assertEquals(listOf(visible.id), native.history(alice, conversation, null, 30).map { it.messageId })
        assertTrue(native.authenticatedRecord(alice, conversation, hidden.id)?.isHidden == true)
        val restarted = service()
        assertTrue(restarted.hasAuthenticatedMessage(conversation, hidden.id) == true)
        assertEquals(MlsReadBoundary.Ready(MessageId(visible.id), 2L),
            restarted.readBoundary(conversation, hidden.id),
            "Deleting for me cannot invalidate an already queued native read boundary")
        val widget = NativeMlsWidgetMetadataSource(native, owner).recent(alice, listOf(conversation), 2)
        assertEquals(visible.id, widget.single().newest?.messageId)
    }

    @Test
    fun absentNativeEnrollmentIsEmptyButAnUnopenableVaultIsNot() = runTest {
        val absent = service(hasLocalVault = { false })
        assertEquals(emptyList(), assertIs<AppResult.Success<List<Message>>>(absent.starred(null, 30)).data)
        val locked = service(hasLocalVault = { error("installed vault cannot open") })
        assertEquals(AppResult.Failure(MessageError.DecryptionFailed), locked.starred(null, 30))
    }

    @Test
    fun forwardSourceIsAvailableOnlyWhenOpenedInTheCurrentOwnersNativeWindow() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "local only"))
        val messageId = remote.rows.single().id
        assertNull(service.loadedMessage("not-an-opened-native-message"))

        val opened = watch(service).filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single()
        assertEquals(opened, service.loadedMessage(messageId))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.SessionExpired), service.forwardInline(
            messageId, conversation, "55555555-5555-5555-5555-555555555555", expectedOwnerId = bob,
        ))
        assertEquals(1, native.prepareCalls)
        owner.userId.value = bob
        assertNull(service.loadedMessage(messageId), "An account switch cannot forward another owner's message")
        runCurrent()
        owner.userId.value = alice
        runCurrent()
        assertNull(service.loadedMessage(messageId), "An erased window must be explicitly opened again")
    }

    @Test
    fun forwardReopensExactNativeHistoryAndRefusesLockedOrLocallyHiddenSources() = runTest {
        val service = service()
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendText(conversation, client, "native source"))
        val id = remote.rows.single().id
        val opened = watch(service).filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single()
        assertEquals(opened, service.authenticatedForwardSource(id, alice))

        native.authenticatedRecordError = true // The visible in-memory window is now stale.
        assertNull(service.authenticatedForwardSource(id, alice))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.forwardInline(
            id, conversation, "55555555-5555-5555-5555-555555555555", alice,
        ))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)

        native.authenticatedRecordError = false
        assertEquals(AppResult.Failure(MessageError.ArchiveErasurePending), service.hideForMe(listOf(id)))
        assertNull(service.authenticatedForwardSource(id, alice))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed), service.forwardInline(
            id, conversation, "66666666-6666-6666-6666-666666666666", alice,
        ))
        assertEquals(1, remote.sent.size)
    }

    @Test
    fun widgetReadsOnlyAuthenticatedNativeMetadataAndNeverSerializesPlaintext() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999995", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "private widget content")
        watch(service())

        val source = NativeMlsWidgetMetadataSource(native, owner)
        val history = source.recent(alice, listOf(conversation), perChat = 3).single()
        assertEquals(row.id, history.newest?.messageId)
        assertEquals(listOf(bob), history.incoming.map { it.senderId })
        assertFalse(history.toString().contains("private widget content"))

        owner.userId.value = bob
        assertTrue(source.recent(alice, listOf(conversation), perChat = 3).isEmpty())
        owner.userId.value = alice
        native.localGroupError = true
        val locked = source.recent(alice, listOf(conversation), perChat = 3).single()
        assertNull(locked.newest)
        assertTrue(locked.incoming.isEmpty())
    }

    @Test
    fun readBoundaryMustBeNativeAuthenticatedAndSurvivesAServiceRestart() = runTest {
        val first = service()
        assertIs<MlsTextSendOutcome.Confirmed>(first.sendText(conversation, client, "read only after open"))
        val id = remote.rows.single().id
        assertEquals(true, first.hasAuthenticatedMessage(conversation, id))
        assertEquals(MlsReadBoundary.Unavailable, first.readBoundary(conversation, id),
            "An acknowledged send is not yet a completed receive cursor")
        watch(first)
        assertEquals(MlsReadBoundary.Ready(MessageId(id), 1L), first.readBoundary(conversation, id))
        // No in-memory window in the new service: the receipt must be checked against SQLCipher
        // history before a queued read is delivered after an app restart.
        val restarted = service()
        assertNull(restarted.loadedMessage(id))
        assertEquals(true, restarted.hasAuthenticatedMessage(conversation, id))
        assertEquals(MlsReadBoundary.Ready(MessageId(id), 1L), restarted.readBoundary(conversation, id))
        assertEquals(MlsReadBoundary.Invalid, restarted.readBoundary(conversation, "not-a-native-message"))
        assertEquals(MlsReadBoundary.Invalid, restarted.readBoundary("a-different-chat", id))

        native.localGroupError = true
        assertNull(restarted.hasAuthenticatedMessage(conversation, id), "A locked vault is not a negative answer")
        assertEquals(MlsReadBoundary.Unavailable, restarted.readBoundary(conversation, id))
        native.localGroupError = false
        owner.userId.value = bob
        assertNull(restarted.hasAuthenticatedMessage(conversation, id), "Another owner cannot mark this history read")
        assertEquals(MlsReadBoundary.Invalid, restarted.readBoundary(conversation, id))
    }

    @Test
    fun panelReadCannotAcknowledgePastTheExactNativeNotificationMessage() = runTest {
        val firstId = "10000000-0000-4000-8000-000000000351"
        val secondId = "10000000-0000-4000-8000-000000000352"
        val secondClient = "20000000-0000-4000-8000-000000000352"
        remote.rows += remote.row(firstId, client, conversation, bob)
        remote.rows += remote.row(secondId, secondClient, conversation, bob, deliveryOrder = 2L)
        native.incomingContent[firstId] = text(client, "first private text")
        native.incomingContent[secondId] = text(secondClient, "second private text")
        val service = service()
        assertEquals(MlsReadBoundary.Unavailable,
            service.notificationReadBoundary(conversation, firstId, alice, 1))
        watch(service)
        assertEquals(MlsReadBoundary.Ready(MessageId(firstId), 1L),
            service.notificationReadBoundary(conversation, firstId, alice, 1),
            "A newer receive cursor must not silently mark the unseen second message read")
        assertEquals(MlsReadBoundary.Ready(MessageId(secondId), 2L),
            service.notificationReadBoundary(conversation, secondId, alice, 2))
        assertEquals(MlsReadBoundary.Invalid,
            service.notificationReadBoundary(conversation, firstId, alice, 2))
        assertEquals(MlsReadBoundary.Invalid,
            service.notificationReadBoundary(conversation, secondId, alice, 1))
        assertEquals(MlsReadBoundary.Invalid,
            service.notificationReadBoundary(conversation, "not-a-native-message", alice, 1))
        assertEquals(MlsReadBoundary.Unavailable,
            service.notificationReadBoundary(conversation, firstId, bob, 1))
        native.hideForMe(alice, conversation, listOf(firstId))
        assertEquals(MlsReadBoundary.Invalid,
            service.notificationReadBoundary(conversation, firstId, alice, 1))
        native.localGroupError = true
        assertEquals(MlsReadBoundary.Unavailable,
            service.notificationReadBoundary(conversation, secondId, alice, 2))
        native.localGroupError = false
        owner.userId.value = bob
        assertEquals(MlsReadBoundary.Unavailable,
            service.notificationReadBoundary(conversation, secondId, alice, 2))
    }

    @Test
    fun inlineReplyMentionsLocationAndBundledStickerOpenFromProtectedHistory() = runTest {
        val service = service()
        val quote = ReplyPreview(MessageId("earlier-message"), UserId(bob), MessageKind.Text, "private quote")
        val mentions = listOf(UserId(bob))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(
            conversation, client, MessageContent.Text("  hello Bob  "), quote, mentions,
        ))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(
            conversation, "55555555-5555-5555-5555-555555555555",
            MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"),
        ))
        assertIs<MlsTextSendOutcome.Confirmed>(service.sendInline(
            conversation, "66666666-6666-6666-6666-666666666666",
            MessageContent.Sticker(StickerArt.Bundled("wave")),
        ))
        val seen = watch(service).filterIsInstance<AppResult.Success<MessageTimeline>>().last().data.messages
        assertEquals(3, seen.size)
        val text = seen.single { it.content is MessageContent.Text }
        assertEquals(MessageContent.Text("hello Bob"), text.content)
        assertEquals(quote, text.replyTo)
        assertEquals(mentions, text.mentions)
        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"),
            seen.single { it.content is MessageContent.Location }.content)
        assertEquals(MessageContent.Sticker(StickerArt.Bundled("wave")),
            seen.single { it.content is MessageContent.Sticker }.content)
        assertEquals(3, remote.sent.size)
        assertFalse(remote.sent.toString().contains("private quote"), "Relay only sees prepared MLS wires")
    }

    @Test
    fun localMlsSearchScansOlderProtectedPagesWithoutSendingTheQueryToTheRelay() = runTest {
        val service = service()
        repeat(530) { n ->
            val id = "77777777-7777-7777-7777-${n.toString().padStart(12, '0')}"
            val messageClient = "88888888-8888-8888-8888-${n.toString().padStart(12, '0')}"
            remote.rows += remote.row(id, messageClient, conversation, bob)
            native.incomingContent[id] = text(messageClient, if (n in listOf(1, 510, 525)) "hidden term $n" else "other $n")
        }
        watch(service)
        val remoteCalls = remote.fetchCursors.size
        val first = assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "hidden term", null),
        ).data
        assertEquals(2, first.items.size)
        assertTrue(first.hasMore)
        val next = assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "hidden term", first.nextCursor),
        ).data
        assertEquals(1, next.items.size)
        assertFalse(next.hasMore)
        assertEquals(remoteCalls, remote.fetchCursors.size, "Local search must not query the relay")
    }

    @Test
    fun sparseMlsSearchReturnsAnOlderCursorForAnEmptyBoundedScanWindow() = runTest {
        repeat(620) { n ->
            val number = n.toString().padStart(12, '0')
            val id = "77777777-7777-7777-7777-$number"
            val rowClient = "88888888-8888-8888-8888-$number"
            remote.rows += remote.row(id, rowClient, conversation, bob, senderWasGroupAdmin = false)
            native.incomingContent[id] = if (n == 610) SealedContent.encodeMls(
                MessageContent.System(GroupMembershipEvent(
                    GroupMembershipEvent.Kind.TitleChanged, "", "", "Needle title",
                )), SealedContent.Context(conversation, rowClient),
            ) else text(rowClient, if (n == 7) "private needle" else "unrelated")
        }
        val service = service()
        watch(service)
        val remoteReads = remote.fetchCursors.size
        val first = assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "needle", null),
        ).data
        assertTrue(first.items.isEmpty(), "An unauthorized MLS title cannot become a search result")
        assertTrue(first.hasMore)
        assertEquals("77777777-7777-7777-7777-000000000120", first.nextCursor?.messageId?.value)
        val second = assertIs<AppResult.Success<SearchPage<Message, MessageCursor>>>(
            service.search(conversation, "needle", first.nextCursor),
        ).data
        assertEquals(listOf("77777777-7777-7777-7777-000000000007"), second.items.map { it.id.value })
        assertFalse(second.hasMore)
        assertEquals(remoteReads, remote.fetchCursors.size, "The search term never reaches the relay")
    }

    @Test
    fun peerLocationAndPrivateQuoteOpenOnlyAfterNativeSenderAuthentication() = runTest {
        val peerClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val row = remote.row("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", peerClient, conversation, bob)
        remote.rows += row
        val quote = ReplyPreview(MessageId("quoted-id"), UserId(alice), MessageKind.Text, "not server metadata")
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"),
            SealedContent.Context(conversation, peerClient), quote,
        )
        val opened = watch(service()).filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.single()
        assertEquals(bob, opened.senderId.value)
        assertEquals(quote, opened.replyTo)
        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), opened.content)
        assertEquals(row.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun peerCannotForgeADeletedOrSystemMessageThroughAnApplicationWire() = runTest {
        val row = remote.row("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbc", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Deleted, SealedContent.Context(conversation, client),
        )
        val results = watch(service())
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertTrue(native.completed.isEmpty(), "A fabricated event cannot advance the native cursor")
        assertEquals(null, native.receiveCursor(alice, conversation))
    }

    @Test
    fun sealedPeerPhotoIsAcceptedOnlyWithBoundSenderPathKeyAndPlaintextSize() = runTest {
        val peerClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val row = remote.row("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", peerClient, conversation, bob)
        remote.rows += row
        val valid = MediaSource.Remote(
            path = "mls/$conversation/$bob/$peerClient/0.bin",
            key = FileKey("a".repeat(43), "b".repeat(11), 4 * 1024 * 1024), sizeBytes = 36,
            fileExtension = "jpg",
        )
        fun photo(source: MediaSource.Remote): ByteArray = SealedContent.encodeMls(
            MessageContent.Image(ImageAttachment(source, sizeBytes = 36, mimeType = "image/jpeg")),
            SealedContent.Context(conversation, peerClient),
        )
        native.incomingContent[row.id] = photo(valid)
        val seen = watch(service())
        assertEquals(valid, (seen.filterIsInstance<AppResult.Success<MessageTimeline>>().last()
            .data.messages.single().content as MessageContent.Image).image.source)
        assertEquals(row.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun forgedOrKeylessMlsMediaStopsTheOrderedCursorInsteadOfDisplayingLegacyBytes() = runTest {
        val peerClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val row = remote.row("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", peerClient, conversation, bob)
        remote.rows += row
        fun inject(source: MediaSource.Remote) {
            native.incomingContent[row.id] = SealedContent.encodeMls(
                MessageContent.Image(ImageAttachment(source, sizeBytes = 36, mimeType = "image/jpeg")),
                SealedContent.Context(conversation, peerClient),
            )
        }
        val path = "mls/$conversation/$bob/$peerClient/0.bin"
        inject(MediaSource.Remote(path, fileExtension = "jpg")) // No key, even though the path names the right bucket.
        val service = service()
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(null, native.receiveCursor(alice, conversation))
        val key = FileKey("a".repeat(43), "b".repeat(11), 4 * 1024 * 1024)
        inject(MediaSource.Remote("mls/$conversation/$alice/$peerClient/0.bin", key, 36, "jpg"))
        changes.emit(Unit)
        runCurrent()
        assertEquals(null, native.receiveCursor(alice, conversation))
        inject(MediaSource.Remote(path, key, 36, "jpg"))
        changes.emit(Unit)
        runCurrent()
        assertEquals(row.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun unsupportedInlineContentFailsBeforeNativeRatchetOrRelay() = runTest {
        val service = service()
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, client, MessageContent.Sticker(StickerArt.Bundled("BAD ID")),
        ))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.EncryptionFailed), service.sendInline(
            conversation, client, MessageContent.Location(GeoPoint(200.0, 0.0)),
        ))
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun unverifiedMlsGroupCannotAdvanceRatchetOrSendEvenWithActivatedServerState() = runTest {
        verified = false
        val result = service().sendText(conversation, client, "do not transmit")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired), result)
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun oversizedDraftNeverReachesTheRatchetOrRelay() = runTest {
        val result = service().sendText(conversation, client, "x".repeat(4001))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.TooLong(4000)), result)
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun lostSendResponseRetriesTheSameNativeWireAndRefusesChangedDraft() = runTest {
        val service = service()
        remote.onSend = { error("simulated lost response") }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation, client, "secret"))
        assertEquals(1, native.prepareCalls)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation,
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "too early"))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown),
            service.sendText(conversation, client, "changed draft"))
        remote.onSend = {}
        assertTrue(service.sendText(conversation, client, "secret") is MlsTextSendOutcome.Confirmed)
        assertEquals(1, native.prepareCalls)
        assertEquals(remote.sent[0], remote.sent.last(), "A retry uses the exact committed wire")
    }

    @Test
    fun committedAttemptSurvivesAReplyLossAndResumesWithoutPlaintextDraft() = runTest {
        val service = service()
        remote.onSend = { error("simulated disconnect") }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation, client, "secret"))
        assertEquals(1, native.pending(alice).size)
        remote.onSend = {}
        service.resumePending()
        assertEquals(1, native.prepareCalls)
        assertTrue(native.pending(alice).isEmpty())
        val stored = native.history(alice, conversation, null, 10).single()
        val opened = SealedContent.openMls(stored.content, SealedContent.Context(conversation, client))
        assertEquals("secret", ((opened as SealedContent.Opened.Content).content as MessageContent.Text).body)
    }

    @Test
    fun offlineBacklogIsReadOldestFirstWithAStableServerCursor() = runTest {
        val service = service()
        val ids = (0..100).map { n -> "55555555-5555-5555-5555-${n.toString().padStart(12, '0')}" }
        ids.forEachIndexed { index, id ->
            val clientId = "66666666-6666-6666-6666-${index.toString().padStart(12, '0')}"
            remote.rows += remote.row(id, clientId, conversation, bob)
            native.incomingContent[id] = text(clientId, "private $index")
        }
        val results = watch(service)
        assertEquals(ids, native.completed)
        assertEquals(listOf(null, 100L), remote.fetchCursors)
        assertEquals(ids.last(), native.receiveCursor(alice, conversation)?.messageId)
        val latest = results.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(100, latest.messages.size)
        assertTrue(latest.hasOlderMessages)
        assertEquals(AppResult.Success(Unit), service.loadOlder(conversation))
        runCurrent()
        val expanded = results.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(101, expanded.messages.size)
        assertEquals("private 100", (expanded.messages.first().content as MessageContent.Text).body)
        assertFalse(expanded.hasOlderMessages)
        val restarted = service()
        assertNull(restarted.loadedMessage(ids.first()))
        assertEquals(MlsReadBoundary.Ready(MessageId(ids.last()), 101L),
            restarted.readBoundary(conversation, ids.first()),
            "An offline receipt can authenticate an older page after restart without a UI window")
    }

    @Test
    fun transactionTimestampsAndRandomIdsCannotReorderRatchetReceives() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999998", client, conversation, bob,
            createdAt = Instant.parse("2026-12-08T14:00:00Z"), deliveryOrder = 1L)
        val secondClient = "88888888-8888-8888-8888-888888888888"
        val second = remote.row("00000000-0000-0000-0000-000000000001", secondClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:00:00Z"), deliveryOrder = 2L)
        remote.rows += listOf(first, second)
        native.incomingContent[first.id] = text(client, "first committed")
        native.incomingContent[second.id] = text(secondClient, "second committed")
        val service = service()
        val timeline = watch(service).filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(first.id, timeline.messages.first().id.value, "Visible timestamps need not follow delivery order")
        assertEquals(listOf(first.id, second.id), native.completed)
        assertEquals(2L, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(MlsReadBoundary.Ready(MessageId(second.id), 2L), service.readBoundary(conversation, first.id),
            "The SQL read cursor must use the last authenticated delivery, not the newest timestamp")
    }

    @Test
    fun damagedInnerBindingStopsTheFeedWithoutSkippingTheNextWire() = runTest {
        val first = remote.row("77777777-7777-7777-7777-777777777771", client, conversation, bob)
        val nextClient = "88888888-8888-8888-8888-888888888888"
        val second = remote.row("77777777-7777-7777-7777-777777777772", nextClient, conversation, bob,
            deliveryOrder = 2L)
        remote.rows += listOf(first, second)
        native.incomingContent[first.id] = text(nextClient, "replayed under another id")
        native.incomingContent[second.id] = text(nextClient, "valid")
        val service = service()
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))

        native.incomingContent[first.id] = text(client, "first")
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(first.id, second.id), native.completed)
        assertEquals(second.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun spoofedRelaySenderCannotBeDisplayedOrAcknowledged() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999991", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "not from Bob")
        native.authenticatedSenders[row.id] = alice
        val results = watch(service())
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))
    }

    @Test
    fun inboxCatchUpUsesTheTimelineRatchetWithoutCachingPlaintextOrSkippingBadWires() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999996", client, conversation, bob)
        remote.rows += first
        native.incomingContent[first.id] = SealedContent.encodeMls(
            MessageContent.Text("native inbox preview"), SealedContent.Context(conversation, client),
        )
        val service = service()
        service.syncForPreview(conversation)
        assertEquals(listOf(first.id), native.completed)
        assertEquals(first.id, native.receiveCursor(alice, conversation)?.messageId)
        assertNull(service.loadedMessage(first.id), "The inbox must not add every chat to its in-memory timeline")

        val laterClient = "88888888-8888-8888-8888-888888888888"
        val bad = remote.row("99999999-9999-9999-9999-999999999997", laterClient, conversation, bob,
            deliveryOrder = 2L)
        remote.rows += bad
        native.incomingContent[bad.id] = SealedContent.encodeMls(
            MessageContent.Text("wrong chat"), SealedContent.Context("foreign-chat", laterClient),
        )
        try {
            service.syncForPreview(conversation)
            error("An unbound native wire must block an inbox preview")
        } catch (_: MlsContentRejected) {
            // The same failing wire will be retried by the chat timeline, never skipped here.
        }
        assertEquals(listOf(first.id), native.completed)
        assertEquals(first.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun nativeRefusalKeepsTheCursorForAnExactLaterRetry() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999992", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "valid")
        native.failNextStage = true
        val service = service()
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(null, native.receiveCursor(alice, conversation))
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(row.id), native.completed)
    }

    @Test
    fun productEventFeedStopsAtCommitWithoutSkippingOrOpeningNextEpoch() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999990", client, conversation, bob)
        val nextClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val successor = remote.row("99999999-9999-9999-9999-999999999991", nextClient,
            conversation, bob, deliveryOrder = 3).copy(epoch = 2)
        native.incomingContent[first.id] = text(client, "prior epoch")
        native.incomingContent[successor.id] = text(nextClient, "must wait")
        val commit = MlsEpochCommitEventDto(
            conversationId = conversation, commitId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
            senderId = bob, senderDeviceId = "bob-phone-01", groupId = groupId,
            fromEpoch = 1, toEpoch = 2, fromMembershipRevision = 1, toMembershipRevision = 1,
            fromRoster = first.roster, toRoster = first.roster, commitWire = "opaque",
            wireVersion = 1, deliveryOrder = 2, createdAt = first.createdAt,
        )
        val feed = FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("application", 1, applicationMessage = first),
            MlsEpochEventDto("commit", 2, epochCommit = commit),
            MlsEpochEventDto("application", 3, applicationMessage = successor),
        ))
        val results = watch(service(epochRemote = feed))
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(listOf(first.id), native.completed)
        assertEquals(1, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(emptyList(), remote.fetchCursors, "Product must use the Commit-aware feed")
        assertEquals(listOf(null), feed.cursors)
        assertEquals(listOf(device), feed.devices)
    }

    @Test
    fun orderedProductFeedAppliesNativeRotationBeforeAcknowledgingAndOpeningNextEpoch() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999982", client, conversation, bob)
        val nextClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaa82"
        val next = remote.row("99999999-9999-9999-9999-999999999983", nextClient,
            conversation, bob, deliveryOrder = 3).copy(epoch = 2)
        native.incomingContent[first.id] = text(client, "before")
        native.incomingContent[next.id] = text(nextClient, "after")
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbb82"
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, first.roster, first.roster, "opaque", 1, 2, first.createdAt)
        val epoch = FakeMlsRotationStore(native, alice)
        val feed = FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("application", 1, applicationMessage = first),
            MlsEpochEventDto("commit", 2, epochCommit = commit),
            MlsEpochEventDto("application", 3, applicationMessage = next),
        ))
        feed.onAcknowledge = { check(native.receiveCursor(alice, conversation) == MlsReceiveCursor(2, id)) }
        val results = watch(service(epochRemote = feed, epochNative = epoch))
        assertIs<AppResult.Success<MessageTimeline>>(results.last())
        assertEquals(listOf(first.id, next.id), native.completed)
        assertEquals(3, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(listOf(id), epoch.applied)
        assertEquals(listOf(id), feed.acknowledged)
        assertEquals(emptyList(), epoch.unacknowledgedRotations(alice))
    }

    @Test
    fun lostRotationAckRetriesFromNativeWithoutReapplyingOrSkippingCommit() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999984", client, conversation, bob)
        val nextClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaa84"
        val next = remote.row("99999999-9999-9999-9999-999999999985", nextClient,
            conversation, bob, deliveryOrder = 3).copy(epoch = 2)
        native.incomingContent[first.id] = text(client, "before")
        native.incomingContent[next.id] = text(nextClient, "after")
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbb84"
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, first.roster, first.roster, "opaque", 1, 2, first.createdAt)
        val epoch = FakeMlsRotationStore(native, alice)
        val feed = FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("application", 1, applicationMessage = first),
            MlsEpochEventDto("commit", 2, epochCommit = commit),
            MlsEpochEventDto("application", 3, applicationMessage = next),
        ))
        feed.failNextAcknowledge = true
        val service = service(epochRemote = feed, epochNative = epoch)
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(2, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(listOf(first.id), native.completed)
        assertEquals(listOf(id), epoch.applied)
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(id), feed.acknowledged)
        assertEquals(listOf(first.id, next.id), native.completed)
        assertEquals(listOf(id), epoch.applied, "Native Commit is never merged a second time")
        assertEquals(3, native.receiveCursor(alice, conversation)?.deliveryOrder)
    }

    @Test
    fun closedChatBacklogAcksEachOrderedNativeCommitButStopsBeforeLaterApplication() = runTest {
        val firstId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd1"
        val secondId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd2"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val roster = requireNotNull(remote.current).roster
        val first = MlsEpochCommitEventDto(conversation, firstId, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-first", 1, 1, time)
        val second = first.copy(commitId = secondId, fromEpoch = 2, toEpoch = 3,
            commitWire = "signed-second", deliveryOrder = 2)
        val later = remote.row("99999999-9999-9999-9999-9999999999d3", client,
            conversation, bob, deliveryOrder = 3).copy(epoch = 3)
        val feed = FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("commit", 1, epochCommit = first),
            MlsEpochEventDto("commit", 2, epochCommit = second),
            MlsEpochEventDto("application", 3, applicationMessage = later),
        ))
        // A server snapshot may list both before native catches up. The later hint comes first.
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, secondId, time + 1.seconds, 2)
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, firstId, time, 1)
        val epoch = FakeMlsRotationStore(native, alice)
        val closed = MlsPendingEpochCommitReceiver(feed,
            service(epochRemote = feed, epochNative = epoch), owner)
        assertTrue(closed.synchronize(alice, device))
        assertEquals(listOf(firstId, secondId), epoch.applied)
        assertEquals(listOf(firstId, secondId), feed.acknowledged)
        assertEquals(MlsReceiveCursor(2, secondId), native.receiveCursor(alice, conversation))
        assertTrue(native.completed.isEmpty(), "the later app wire is not an ACK for the Commit hint")
        assertTrue(closed.synchronize(alice, device)) // The SQL inbox has no unacked hint.
    }

    @Test
    fun closedChatHintMatchingAnApplicationCursorIsNotNativeCommitProof() = runTest {
        val allegedId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd8"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        // The fake cursor alone has no event type or native rotation/membership receipt.
        native.advanceRotationForTest(conversation, allegedId, 1)
        val feed = FakeMlsEpochEventRemote(emptyList())
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, allegedId, time, 1)
        val closed = MlsPendingEpochCommitReceiver(feed,
            service(epochRemote = feed, epochNative = FakeMlsRotationStore(native, alice)), owner)
        assertFalse(closed.synchronize(alice, device))
        assertTrue(feed.acknowledged.isEmpty())
        assertEquals(MlsReceiveCursor(1, allegedId), native.receiveCursor(alice, conversation))
    }

    @Test
    fun closedChatInboxChecksWholeKeysetPageBeforeNativeOrServerAck() = runTest {
        val realId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd6"
        val wrongId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd7"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val roster = requireNotNull(remote.current).roster
        val commit = MlsEpochCommitEventDto(conversation, realId, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, realId, time, 1)
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, wrongId, time + 1.seconds, 2)
        val epoch = FakeMlsRotationStore(native, alice)
        val closed = MlsPendingEpochCommitReceiver(feed,
            service(epochRemote = feed, epochNative = epoch), owner)
        assertFalse(closed.synchronize(alice, device))
        assertTrue(epoch.applied.isEmpty(), "the page's invalid later key cannot partially apply it")
        assertTrue(feed.acknowledged.isEmpty())
        assertNull(native.receiveCursor(alice, conversation))
    }

    @Test
    fun closedChatBacklogRejectsSameOrderDifferentIdWithoutAnAck() = runTest {
        val realId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd4"
        val forgedId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbd5"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val roster = requireNotNull(remote.current).roster
        val commit = MlsEpochCommitEventDto(conversation, realId, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, realId, time + 1.seconds, 1)
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, forgedId, time, 1)
        val closed = MlsPendingEpochCommitReceiver(feed,
            service(epochRemote = feed, epochNative = FakeMlsRotationStore(native, alice)), owner)
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(realId), feed.acknowledged)
        assertEquals(MlsReceiveCursor(1, realId), native.receiveCursor(alice, conversation))
        assertFalse(closed.synchronize(alice, device), "a forged same-order hint cannot be skipped")
    }

    @Test
    fun closedChatInboxMergesNativeCommitThenRetriesTheExactDurableAck() = runTest {
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc1"
        val roster = requireNotNull(remote.current).roster
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, id, time, 1)
        val epoch = FakeMlsRotationStore(native, alice)
        val service = service(epochRemote = feed, epochNative = epoch)
        val closed = MlsPendingEpochCommitReceiver(feed, service, owner)
        feed.onAcknowledge = { check(native.receiveCursor(alice, conversation) == MlsReceiveCursor(1, id)) }
        feed.failNextAcknowledge = true
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(id), epoch.applied)
        assertEquals(emptyList(), feed.acknowledged)
        assertEquals(listOf(MlsRotationReceipt(conversation, id)), epoch.unacknowledgedRotations(alice))
        assertTrue(closed.synchronize(alice, device))
        assertEquals(listOf(id), epoch.applied, "ACK retry may not reapply the OpenMLS Commit")
        assertEquals(listOf(id), feed.acknowledged)
        assertTrue(epoch.unacknowledgedRotations(alice).isEmpty())
        assertTrue(closed.synchronize(alice, device)) // SQL inbox has no ACKed hint now.
        assertEquals(listOf(id), feed.acknowledged)
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun foregroundReplaysNativeReceiptWhenServerAlreadyAckedButReplyWasLost() = runTest {
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc6"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val roster = requireNotNull(remote.current).roster
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, id, time, 1)
        val epoch = FakeMlsRotationStore(native, alice)
        val service = service(epochRemote = feed, epochNative = epoch)
        feed.onAcknowledge = { feed.inboxRows.clear() } // Server committed ACK, reply was lost.
        feed.failNextAcknowledge = true
        assertFalse(MlsPendingEpochCommitReceiver(feed, service, owner).synchronize(alice, device))
        assertEquals(listOf(id), epoch.applied)
        assertTrue(feed.inboxRows.isEmpty())
        assertEquals(listOf(MlsRotationReceipt(conversation, id)), epoch.unacknowledgedRotations(alice))
        service.resumePending() // No server hint; replay ONLY the native persisted receipt.
        assertEquals(listOf(id), epoch.applied)
        assertEquals(listOf(id), feed.acknowledged)
        assertTrue(epoch.unacknowledgedRotations(alice).isEmpty())
    }

    @Test
    fun closedChatInboxRejectsForgedCommitHintAndNativeRefusal() = runTest {
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc2"
        val forged = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc3"
        val roster = requireNotNull(remote.current).roster
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, forged, time, 1)
        val missingNative = MlsPendingEpochCommitReceiver(feed, service(epochRemote = feed), owner)
        assertFalse(missingNative.synchronize(alice, device))
        assertEquals(null, native.receiveCursor(alice, conversation))
        assertTrue(feed.acknowledged.isEmpty(), "an inbox hint cannot ACK without native merge")
        val epoch = FakeMlsRotationStore(native, alice)
        val closed = MlsPendingEpochCommitReceiver(feed, service(epochRemote = feed, epochNative = epoch), owner)
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(id), epoch.applied)
        assertEquals(listOf(id), feed.acknowledged, "only the real native-authenticated Commit may be ACKed")
        assertEquals(listOf(forged), feed.inboxRows.map { it.commitId })
        assertFalse(closed.synchronize(alice, device), "a forged Commit hint cannot be treated as processed")
    }

    @Test
    fun failedClosedChatDoesNotStarveOtherChatsButOwnerChangeStopsAll() = runTest {
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc4"
        val other = "99999999-9999-9999-9999-999999999999"
        val time = Instant.parse("2026-12-18T12:00:00Z")
        val roster = requireNotNull(remote.current).roster
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "bob-phone-01", groupId,
            1, 2, 1, 1, roster, roster, "signed-opaque-commit", 1, 1, time)
        val feed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1, epochCommit = commit)))
        feed.inboxRows += MlsPendingCommitInboxDto(other, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbc5",
            Instant.parse("2026-12-18T12:01:00Z"), 1)
        feed.inboxRows += MlsPendingCommitInboxDto(conversation, id, time, 1)
        native.groupConversations = setOf(conversation)
        val epoch = FakeMlsRotationStore(native, alice)
        val closed = MlsPendingEpochCommitReceiver(feed, service(epochRemote = feed, epochNative = epoch), owner)
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(id), feed.acknowledged)
        assertEquals(listOf(id), epoch.applied)
        owner.userId.value = bob
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(id), feed.acknowledged)
        owner.userId.value = alice
        feed.onInbox = { owner.userId.value = bob }
        assertFalse(closed.synchronize(alice, device))
        assertEquals(listOf(id), feed.acknowledged)
    }

    @Test
    fun changedRosterRequiresNativeMembershipAndLostAckRetriesBeforeSuccessorMessage() = runTest {
        val oldRoster = listOf(
            com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto(
                alice, 1, device, "first-observed-alice", "metochat:mls:v1:$alice:$device"),
            com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto(
                bob, 1, "peer-phone-01", "first-observed-bob", "metochat:mls:v1:$bob:peer-phone-01"),
        )
        val first = remote.row("99999999-9999-9999-9999-999999999986", client,
            conversation, bob).copy(roster = oldRoster)
        val nextClient = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaa86"
        val next = remote.row("99999999-9999-9999-9999-999999999987", nextClient,
            conversation, bob, deliveryOrder = 3).copy(epoch = 2, roster = oldRoster)
        native.incomingContent[first.id] = text(client, "before membership")
        native.incomingContent[next.id] = text(nextClient, "after membership")
        val id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbb86"
        val updated = oldRoster.map { if (it.userId == bob) it.copy(revision = 2) else it } +
            com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto(
                bob, 2, "bob-tablet-02", "new-first-observed-key",
                "metochat:mls:v1:$bob:bob-tablet-02")
        val commit = MlsEpochCommitEventDto(conversation, id, bob, "peer-phone-01", groupId,
            1, 2, 1, 2, first.roster, updated, "signed-opaque-commit", 1, 2, first.createdAt)
        val feed = FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("application", 1, applicationMessage = first),
            MlsEpochEventDto("commit", 2, epochCommit = commit),
            MlsEpochEventDto("application", 3, applicationMessage = next),
        ))
        // No membership store must STOP rather than accidentally using the rotation path.
        val missing = service(epochRemote = feed, epochNative = FakeMlsRotationStore(native, alice))
        assertTrue(runCatching { missing.syncForPreview(conversation) }.isFailure)
        assertEquals(1, native.receiveCursor(alice, conversation)?.deliveryOrder)
        val membership = FakeMlsMembershipStore(native, alice)
        feed.failNextAcknowledge = true
        feed.onAcknowledge = { check(native.receiveCursor(alice, conversation) == MlsReceiveCursor(2, id)) }
        val service = service(epochRemote = feed, membershipNative = membership)
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(listOf(id), membership.applied)
        assertEquals(2, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(listOf(first.id), native.completed)
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(id), feed.acknowledged)
        assertEquals(listOf(id), membership.applied, "An ACK retry must not merge a Commit again")
        assertEquals(listOf(first.id, next.id), native.completed)
        assertEquals(3, native.receiveCursor(alice, conversation)?.deliveryOrder)
    }

    @Test
    fun encryptionIconRequiresBothAnOwnerBoundNativeTreeAndAnActivatedSession() = runTest {
        val service = service()
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        ))
        val activated = requireNotNull(remote.current)
        native.localSnapshot = MlsNativeComparisonSnapshot(groupId, 1, 1, device,
            activated.roster, listOf(false, false))
        assertTrue(service.hasActiveGroupEncryption(conversation))
        assertEquals(MlsComparisonStatus(0, 1), service.comparisonStatus(conversation))
        remote.current = activated.copy(transitionPending = true)
        assertFalse(service.hasActiveGroupEncryption(conversation),
            "the old roster is not an active cipher during a reserved group transition")
        assertEquals(null, service.comparisonStatus(conversation))
        remote.current = activated.copy(epoch = 2)
        assertFalse(service.hasActiveGroupEncryption(conversation), "a later server epoch needs a signed native Commit")
        remote.current = activated.copy(membershipRevision = 2)
        assertFalse(service.hasActiveGroupEncryption(conversation), "a membership revision cannot be inferred")
        remote.current = activated.copy(groupId = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        assertFalse(service.hasActiveGroupEncryption(conversation), "a different group is not this native tree")
        remote.current = activated.copy(roster = activated.roster.map { member ->
            if (member.userId == bob) member.copy(signatureKey = "substituted-signer") else member
        })
        assertFalse(service.hasActiveGroupEncryption(conversation), "the relay cannot substitute a device signer")
        remote.current = activated.copy(roster = listOf(activated.roster[0], activated.roster[0]))
        assertFalse(service.hasActiveGroupEncryption(conversation), "duplicate installations are not a complete roster")
        remote.current = activated.copy(enabled = false)
        assertFalse(service.hasActiveGroupEncryption(conversation), "a pending Welcome is not active")
        remote.current = remote.current?.copy(enabled = true)
        native.localGroup = false
        assertFalse(service.hasActiveGroupEncryption(conversation), "a remote flag alone is not a local cipher")
        native.localGroup = true
        native.localGroupError = true
        assertFalse(service.hasActiveGroupEncryption(conversation), "a locked vault cannot show a cipher lock")
        native.localGroupError = false
        remote.current = null
        assertFalse(service.hasActiveGroupEncryption(conversation), "missing relay state is not activation")
        remote.current = activated
        remote.onState = { owner.userId.value = bob }
        assertFalse(service.hasActiveGroupEncryption(conversation),
            "switching accounts while the relay answers cannot inherit the native lock")
        assertFalse(service.hasActiveGroupEncryption(conversation), "another account cannot inherit the lock")
    }

    @Test
    fun comparisonStatusCountsEveryOtherInstallationButNeverRepresentsSendAuthorization() = runTest {
        val service = service()
        val roster = listOf(
            MlsWireRecipientDto(alice, 3, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 4, "bob-phone-01", "key-two",
                "metochat:mls:v1:$bob:bob-phone-01"),
            MlsWireRecipientDto(bob, 4, "bob-tablet-02", "key-three",
                "metochat:mls:v1:$bob:bob-tablet-02"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 2, 5, roster)
        native.localSnapshot = MlsNativeComparisonSnapshot(groupId, 2, 5, device,
            roster.reversed(), listOf(false, true, false))
        assertEquals(MlsComparisonStatus(1, 2), service.comparisonStatus(conversation))
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(true, true, false))
        assertEquals(MlsComparisonStatus(2, 2), service.comparisonStatus(conversation))
        assertTrue(service.hasActiveGroupEncryption(conversation),
            "a matched cipher icon does not independently authorize a message send")
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(true, true, true))
        assertEquals(null, service.comparisonStatus(conversation), "the local signer cannot be self-certified")
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, false))
        remote.current = remote.current?.copy(roster = roster.dropLast(1))
        assertEquals(null, service.comparisonStatus(conversation), "an omitted tablet cannot pass reconciliation")
    }

    @Test
    fun groupAdditionReservesExactPlanBeforeRpcAndRetriesAfterLostReply() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val carolDevice = "carol-phone-01"
        val carolTablet = "carol-tablet-02"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        val next = old + listOf(
            MlsWireRecipientDto(carol, 1, carolDevice, "key-three", "metochat:mls:v1:$carol:$carolDevice"),
            MlsWireRecipientDto(carol, 1, carolTablet, "key-four", "metochat:mls:v1:$carol:$carolTablet"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val commits = mutableListOf<String>()
        val depleted = IllegalStateException("one of Carol's devices has no KeyPackage")
        var noPackages = true
        var plans = 0
        val addition = object : MlsGroupAdditionRemoteDataSource {
            override suspend fun planBatch(senderDeviceId: String, conversationId: String,
                targetUserIds: List<String>): MlsGroupAdditionPlanDto = error("No batch requested")
            override suspend fun addMembers(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>): Boolean =
                error("No batch requested")
            override suspend fun plan(senderDeviceId: String, conversationId: String,
                targetUserId: String): MlsGroupAdditionPlanDto {
                assertEquals(carol, targetUserId)
                assertEquals(null, membership.reserved, "planning MUST NOT reserve before validation")
                if (noPackages) throw depleted
                plans++
                return MlsGroupAdditionPlanDto(groupId, 1, 1, 2, old, next)
            }
            override suspend fun addMember(
                senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
                fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
            ): Boolean {
                assertEquals(membership.reserved?.intent?.commitId, commitId,
                    "SQLCipher reservation MUST exist before the server adds any participant")
                assertEquals(carol, targetUserId)
                assertEquals(next, toRoster)
                assertEquals(1L, fromEpoch)
                assertEquals(1, fromRevision)
                commits += commitId
                if (commits.size == 1) {
                    directory.rows = next.map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                        it.deviceId, it.signatureKey, it.credentialIdentity, 2) }
                    error("simulated lost response AFTER the account joined")
                }
                return true
            }
        }
        val service = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory,
            groupAdditionRemote = addition,
            remoteCodeOf = { if (it === depleted) RemoteErrorCodes.MLS_PACKAGE_UNAVAILABLE else null })
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.addGroupMember(conversation, carol))
        assertEquals(0, plans)
        assertEquals(0, membership.reservationCalls)
        remote.current = remote.current?.copy(transitionPending = false)
        assertEquals(MlsEpochRotationOutcome.RecipientPackagesUnavailable,
            service.addGroupMember(conversation, carol))
        assertEquals(0, membership.reservationCalls)
        assertEquals(emptyList(), commits)
        noPackages = false
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMember(conversation, carol))
        assertEquals(1, plans)
        assertEquals(1, membership.reservationCalls)
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMember(conversation, carol))
        assertEquals(1, plans, "a resumed intent must not ask for a second prospective roster")
        assertEquals(1, membership.reservationCalls)
        assertEquals(listOf(commits.first(), commits.first()), commits)
        membership.preparedForRecovery = MlsProtectedMembership(alice, MlsPreparedEpochCommitDto(
            conversation, commits.first(), device, 1, groupId, 2, next,
            fromMembershipRevision = 1, fromRoster = old, commitWire = "opaque-test-commit",
        ))
        remote.current = MlsConversationStateDto(true, groupId, 2, 2, next)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMember(conversation, carol),
            "an unknown activation reply resumes only the exact pending native attempt")
        assertEquals(1, plans)
        assertEquals(1, membership.reservationCalls)
        assertEquals(2, commits.size, "a new participant RPC must not run after activation")
    }

    @Test
    fun multiAccountAdditionReservesOneNativeCommitAndRetriesOnlyItsExactTargetSet() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val dave = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        val next = old + listOf(
            MlsWireRecipientDto(carol, 1, "carol-phone-01", "key-three",
                "metochat:mls:v1:$carol:carol-phone-01"),
            MlsWireRecipientDto(carol, 1, "carol-tablet-02", "key-four",
                "metochat:mls:v1:$carol:carol-tablet-02"),
            MlsWireRecipientDto(dave, 1, "dave-phone-01", "key-five",
                "metochat:mls:v1:$dave:dave-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val mutations = mutableListOf<String>()
        var plans = 0
        val addition = object : MlsGroupAdditionRemoteDataSource {
            override suspend fun plan(senderDeviceId: String, conversationId: String,
                targetUserId: String): MlsGroupAdditionPlanDto = error("No partial single add")
            override suspend fun addMember(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int, targetUserId: String,
                toRoster: List<MlsWireRecipientDto>): Boolean = error("No partial single add")
            override suspend fun planBatch(senderDeviceId: String, conversationId: String,
                targetUserIds: List<String>): MlsGroupAdditionPlanDto {
                assertEquals(listOf(carol, dave), targetUserIds)
                assertEquals(null, membership.reserved)
                plans++
                return MlsGroupAdditionPlanDto(groupId, 1, 1, 3, old, next)
            }
            override suspend fun addMembers(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>): Boolean {
                assertEquals(listOf(carol, dave), targetUserIds)
                assertEquals(next, toRoster)
                assertEquals(1L, fromEpoch)
                assertEquals(1, fromRevision)
                assertEquals(membership.reserved?.intent?.commitId, commitId,
                    "native reservation MUST precede the atomic participant mutation")
                mutations += commitId
                if (mutations.size == 1) {
                    directory.rows = next.map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                        it.deviceId, it.signatureKey, it.credentialIdentity, 3) }
                    error("server added both accounts but its reply vanished")
                }
                return true
            }
        }
        val service = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory,
            groupAdditionRemote = addition)
        assertEquals(MlsEpochRotationOutcome.Unavailable,
            service.addGroupMembers(conversation, listOf(carol, carol)))
        assertEquals(0, plans)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMembers(conversation, listOf(dave, carol)))
        assertEquals(1, plans)
        assertEquals(1, membership.reservationCalls)
        assertEquals(3, membership.reserved?.intent?.toMembershipRevision)
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.addGroupMembers(conversation, listOf(carol, "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")),
            "a different selection must not repurpose the reserved native Commit")
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMembers(conversation, listOf(carol, dave)))
        assertEquals(1, plans)
        assertEquals(1, membership.reservationCalls)
        assertEquals(2, mutations.size)
        assertEquals(mutations.first(), mutations.last())

        // A concurrent, already-activated roster is not proof of the user's selection.
        // This pending Commit added Carol and Dave, NOT old participant Bob and Carol.
        membership.preparedForRecovery = MlsProtectedMembership(alice, MlsPreparedEpochCommitDto(
            conversation, mutations.first(), device, 1, groupId, 3, next,
            fromMembershipRevision = 1, fromRoster = old, commitWire = "opaque-test-commit",
        ))
        remote.current = MlsConversationStateDto(true, groupId, 2, 3, next)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.addGroupMembers(conversation, listOf(bob, carol)))
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMembers(conversation, listOf(dave, carol)))
        assertEquals(2, mutations.size, "activation recovery cannot mutate participants again")
    }

    @Test
    fun exhaustedTargetPackagesAreActionableBeforeAndAfterAnExactNativeReservation() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val dave = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        val targets = listOf(carol, dave)
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two",
                "metochat:mls:v1:$bob:bob-phone-01"),
        )
        val next = old + listOf(
            MlsWireRecipientDto(carol, 1, "carol-phone-01", "key-three",
                "metochat:mls:v1:$carol:carol-phone-01"),
            MlsWireRecipientDto(dave, 1, "dave-phone-01", "key-four",
                "metochat:mls:v1:$dave:dave-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                it.deviceId, it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val depleted = IllegalStateException("recipient package supply was depleted")
        val depletedClaim = IllegalStateException("no unclaimed MLS package remains")
        var phase = 0
        var plans = 0
        val commits = mutableListOf<String>()
        val addition = object : MlsGroupAdditionRemoteDataSource {
            override suspend fun plan(senderDeviceId: String, conversationId: String,
                targetUserId: String): MlsGroupAdditionPlanDto = error("No partial single add")
            override suspend fun addMember(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int, targetUserId: String,
                toRoster: List<MlsWireRecipientDto>): Boolean = error("No partial single add")
            override suspend fun planBatch(senderDeviceId: String, conversationId: String,
                targetUserIds: List<String>): MlsGroupAdditionPlanDto {
                assertEquals(targets, targetUserIds)
                plans++
                if (phase == 0) throw depleted
                return MlsGroupAdditionPlanDto(groupId, 1, 1, 3, old, next)
            }
            override suspend fun addMembers(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>): Boolean {
                assertEquals(targets, targetUserIds)
                assertEquals(next, toRoster)
                commits += commitId
                assertEquals(membership.reserved?.intent?.commitId, commitId)
                if (phase == 1) throw depleted // The last package vanished after the plan.
                directory.rows = next.map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                    it.deviceId, it.signatureKey, it.credentialIdentity, 3) }
                return true // SQL added both accounts in one transaction.
            }
        }
        val claimed = mutableListOf<String>()
        val publications = mutableListOf<MlsPreparedEpochCommitDto>()
        val epoch = object : FakeMlsEpochEventRemote(emptyList()) {
            override suspend fun claimPackage(
                senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
                recipientUserId: String, recipientDeviceId: String, expectedRevision: Long,
                expectedSignatureKey: String,
            ): MlsClaimedKeyPackageDto = error("Never partially claim a multi-device Commit")

            override suspend fun claimPackages(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, targets: List<MlsWireRecipientDto>):
                List<MlsClaimedKeyPackageDto> {
                assertEquals(device, senderDeviceId)
                assertEquals(this@MlsApplicationMessagesTest.conversation, conversationId)
                assertEquals(1L, fromEpoch)
                assertEquals(next.drop(old.size), targets)
                assertEquals(membership.reserved?.intent?.commitId, commitId)
                claimed += commitId
                if (phase == 2) throw depletedClaim // ML009 rolls back every target.
                val packages = next.drop(old.size).mapIndexed { index, recipient ->
                    MlsClaimedKeyPackageDto("ref-$index", "opaque-key-$index",
                        "2027-01-05T00:00:00Z", requireNotNull(recipient.signatureKey),
                        requireNotNull(recipient.credentialIdentity), recipient.revision)
                }
                return if (phase == 3) packages.reversed() else packages
            }
            override suspend fun confirm(conversationId: String, commitId: String,
                senderDeviceId: String): MlsEpochCommitDto? = null
            override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto {
                publications += prepared
                error("simulated lost publish response")
            }
        }
        val staged = mutableListOf<List<MlsClaimedKeyPackageDto>>()
        val nativeStage = object : MlsNativeMembershipStore by membership {
            override suspend fun prepareMembership(ownerId: String, conversationId: String,
                claimed: List<MlsClaimedKeyPackageDto>): MlsProtectedMembership {
                staged += claimed
                val intent = requireNotNull(membership.reserved).intent
                val prepared = MlsPreparedEpochCommitDto(conversationId, intent.commitId, device,
                    intent.fromEpoch, groupId, intent.toMembershipRevision, intent.toRoster,
                    fromMembershipRevision = intent.fromMembershipRevision, fromRoster = old,
                    commitWire = "opaque-test-commit",
                    welcomeRecipients = next.drop(old.size).mapIndexed { index, recipient ->
                        com.metoly.metochat.core.network.e2ee.MlsWelcomeRecipientDto(
                            recipient.userId, requireNotNull(recipient.deviceId), claimed[index].packageRef)
                    }, welcomeWire = "opaque-test-welcome")
                return MlsProtectedMembership(ownerId, prepared).also {
                    membership.preparedForRecovery = it // Simulated durable native outbox.
                }
            }
        }
        val service = service(epochRemote = epoch, membershipNative = nativeStage,
            directoryRemote = directory, groupAdditionRemote = addition,
            remoteCodeOf = { error -> when (error) {
                depleted -> RemoteErrorCodes.MLS_PACKAGE_UNAVAILABLE
                depletedClaim -> RemoteErrorCodes.MLS_NO_PACKAGES
                else -> null
            } })
        assertEquals(MlsEpochRotationOutcome.RecipientPackagesUnavailable,
            service.addGroupMembers(conversation, targets))
        assertEquals(0, membership.reservationCalls)
        assertEquals(1, plans)
        assertEquals(emptyList(), commits)

        phase = 1
        assertEquals(MlsEpochRotationOutcome.RecipientPackagesUnavailable,
            service.addGroupMembers(conversation, targets))
        assertEquals(1, membership.reservationCalls)
        val reservedId = requireNotNull(membership.reserved).intent.commitId
        assertEquals(listOf(reservedId), commits)
        phase = 2
        assertEquals(MlsEpochRotationOutcome.RecipientPackagesUnavailable,
            service.addGroupMembers(conversation, targets))
        assertEquals(1, membership.reservationCalls, "no replacement Commit after SQL/claim refusal")
        assertEquals(2, plans, "a saved reservation must not request another plan")
        assertEquals(listOf(reservedId, reservedId), commits)
        assertEquals(listOf(reservedId), claimed)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.addGroupMembers(conversation, listOf(carol, "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")))
        assertEquals(1, membership.reservationCalls)
        assertEquals(listOf(reservedId, reservedId), commits)

        phase = 3 // A full but reordered response must not be staged natively.
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.addGroupMembers(conversation, targets))
        assertEquals(emptyList(), staged)
        assertEquals(emptyList(), publications)
        assertEquals(listOf(reservedId, reservedId), claimed)
        phase = 4 // Replenished, canonical batch: stage one protected native Commit.
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMembers(conversation, targets))
        assertEquals(1, staged.size)
        assertEquals(listOf("ref-0", "ref-1"), staged.single().map { it.packageRef })
        assertEquals(listOf(reservedId), publications.map { it.commitId })
        assertEquals(1, membership.reservationCalls)
        val claimsBeforeRetry = claimed.toList()
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.addGroupMembers(conversation, targets))
        assertEquals(claimsBeforeRetry, claimed, "reuse native outbox, never claim a second batch")
        assertEquals(1, staged.size)
        assertEquals(listOf(reservedId, reservedId), publications.map { it.commitId })
    }

    @Test
    fun multiAccountAdditionRejectsAReplacedSignerWithoutReservingOrMutating() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val dave = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val tampered = old.map { if (it.userId == bob) it.copy(signatureKey = "replacement") else it } +
            listOf(carol, dave).map { MlsWireRecipientDto(it, 1, "phone", "new-$it",
                "metochat:mls:v1:$it:phone") }
        var mutationCalls = 0
        val addition = object : MlsGroupAdditionRemoteDataSource {
            override suspend fun plan(senderDeviceId: String, conversationId: String,
                targetUserId: String): MlsGroupAdditionPlanDto = error("No single add")
            override suspend fun addMember(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int, targetUserId: String,
                toRoster: List<MlsWireRecipientDto>): Boolean = error("No single add")
            override suspend fun planBatch(senderDeviceId: String, conversationId: String,
                targetUserIds: List<String>): MlsGroupAdditionPlanDto =
                MlsGroupAdditionPlanDto(groupId, 1, 1, 3, old, tampered)
            override suspend fun addMembers(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>): Boolean {
                mutationCalls++
                return true
            }
        }
        val outcome = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory,
            groupAdditionRemote = addition).addGroupMembers(conversation, listOf(carol, dave))
        assertEquals(MlsEpochRotationOutcome.Conflict, outcome)
        assertEquals(0, membership.reservationCalls)
        assertEquals(0, mutationCalls)
    }

    @Test
    fun groupAdditionRejectsAPlanThatReplacesAnExistingSignerBeforeAnyReservation() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val fakePlan = object : MlsGroupAdditionRemoteDataSource {
            override suspend fun planBatch(senderDeviceId: String, conversationId: String,
                targetUserIds: List<String>): MlsGroupAdditionPlanDto = error("No batch requested")
            override suspend fun addMembers(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                targetUserIds: List<String>, toRoster: List<MlsWireRecipientDto>): Boolean =
                error("No batch requested")
            override suspend fun plan(senderDeviceId: String, conversationId: String,
                targetUserId: String): MlsGroupAdditionPlanDto = MlsGroupAdditionPlanDto(
                groupId, 1, 1, 2, old, listOf(old.first(),
                    old.last().copy(signatureKey = "substituted"),
                    MlsWireRecipientDto(carol, 1, "carol-phone-01", "key-three",
                        "metochat:mls:v1:$carol:carol-phone-01")))
            override suspend fun addMember(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int, targetUserId: String,
                toRoster: List<MlsWireRecipientDto>): Boolean = error("no mutation after a dishonest plan")
        }
        assertEquals(MlsEpochRotationOutcome.Conflict, service(
            epochRemote = FakeMlsEpochEventRemote(emptyList()), membershipNative = membership,
            directoryRemote = directory, groupAdditionRemote = fakePlan,
        ).addGroupMember(conversation, carol))
        assertEquals(0, membership.reservationCalls)
    }

    @Test
    fun departedAccountsRekeyOnlyAfterTheirOwnServerExitUsingOneNativeCommit() = runTest {
        val carol = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val before = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
            MlsWireRecipientDto(carol, 1, "carol-phone-01", "key-three", "metochat:mls:v1:$carol:carol-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, before,
            transitionPending = true)
        val directory = FakeMlsDirectory().apply {
            rows = listOf(before.first()).map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                it.deviceId, it.signatureKey, it.credentialIdentity, 3) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        var exits = listOf(bob, carol)
        val leave = object : MlsGroupSelfLeaveRemoteDataSource {
            override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> {
                assertEquals(device, deviceId)
                return exits
            }
            override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("No peer approval is required for an exit")
            override suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("A peer may not change exit consent")
            override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("A peer may not change exit consent")
            override suspend fun next(deviceId: String, conversationId: String): String? =
                error("Batched exits already identified")
        }
        val reserved = mutableListOf<String>()
        val mutation = object : MlsGroupRemovalRemoteDataSource {
            override suspend fun removeMember(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int, targetUserId: String,
                toRoster: List<MlsWireRecipientDto>): Boolean = error("No admin removal")
            override suspend fun reserveDeparted(senderDeviceId: String, conversationId: String,
                commitId: String, fromEpoch: Long, fromRevision: Int,
                toRoster: List<MlsWireRecipientDto>): Boolean {
                assertEquals(membership.reserved?.intent?.commitId, commitId,
                    "durable native reservation precedes the peer's server intent")
                assertEquals(1L, fromEpoch)
                assertEquals(1, fromRevision)
                assertEquals(listOf(before.first()), toRoster)
                reserved += commitId
                return true
            }
        }
        val service = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory,
            groupLeaveRemote = leave, groupRemovalRemote = mutation)
        exits = listOf(bob, alice)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.rekeyDepartedGroupMembers(conversation))
        assertEquals(0, membership.reservationCalls)
        assertEquals(emptyList(), reserved)
        exits = listOf(bob, carol)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.rekeyDepartedGroupMembers(conversation))
        assertEquals(1, membership.reservationCalls)
        assertEquals(3, membership.reserved?.intent?.toMembershipRevision)
        assertEquals(1, reserved.size)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.rekeyDepartedGroupMembers(conversation))
        assertEquals(1, membership.reservationCalls)
        assertEquals(listOf(reserved.first(), reserved.first()), reserved,
            "an uncertain reply never makes a second native removal Commit")
    }

    @Test
    fun groupRemovalReservesBeforeServerMutationAndRetriesTheSameCommitAfterLostReply() = runTest {
        val tablet = "alice-tablet-02"
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(alice, 1, tablet, "key-two", "metochat:mls:v1:$alice:$tablet"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-three", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val directory = FakeMlsDirectory().apply {
            rows = roster.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val calls = mutableListOf<String>()
        val mutation = object : MlsGroupRemovalRemoteDataSource {
            override suspend fun removeMember(
                senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
                fromRevision: Int, targetUserId: String, toRoster: List<MlsWireRecipientDto>,
            ): Boolean {
                assertEquals(membership.reserved?.intent?.commitId, commitId,
                    "the local native reservation MUST exist before any server mutation")
                assertEquals(bob, targetUserId)
                assertEquals(roster.filterNot { it.userId == bob }, toRoster)
                assertEquals(1L, fromEpoch)
                assertEquals(1, fromRevision)
                calls += commitId
                if (calls.size == 1) {
                    directory.rows = toRoster.map { MlsDeviceDirectoryRowDto(it.userId, it.revision,
                        it.deviceId, it.signatureKey, it.credentialIdentity, 2) }
                    error("simulated lost result AFTER server removed the account")
                }
                return true
            }
            override suspend fun reserveDeparted(
                senderDeviceId: String, conversationId: String, commitId: String,
                fromEpoch: Long, fromRevision: Int, toRoster: List<MlsWireRecipientDto>,
            ): Boolean = error("Admin removal cannot impersonate an earlier self-exit")
        }
        val service = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory,
            groupRemovalRemote = mutation)
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.removeGroupMember(conversation, bob))
        assertEquals(0, membership.reservationCalls)
        assertEquals(0, calls.size, "another device's reservation must not create a local intent")
        remote.current = remote.current?.copy(transitionPending = false)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.removeGroupMember(conversation, bob))
        assertEquals(1, membership.reservationCalls)
        assertEquals(1, calls.size)
        remote.current = remote.current?.copy(transitionPending = true)
        // The fake cannot construct a real OpenMLS Commit; production native tests cover that
        // stage. The retry reaches this stage using the SAME server mutation and Commit ID.
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.removeGroupMember(conversation, bob))
        assertEquals(1, membership.reservationCalls)
        assertEquals(listOf(calls.first(), calls.first()), calls)
        val remaining = roster.filterNot { it.userId == bob }
        remote.current = MlsConversationStateDto(true, groupId, 2, 2, remaining)
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.removeGroupMember(conversation, bob),
            "a missing participant alone is not proof of our prior removal")
        membership.preparedForRecovery = MlsProtectedMembership(alice, MlsPreparedEpochCommitDto(
            conversation, calls.first(), device, 1, groupId, 2, remaining,
            fromMembershipRevision = 1, fromRoster = roster, commitWire = "opaque-test-commit",
        ))
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit,
            service.removeGroupMember(conversation, bob),
            "recovery may confirm only the same prepared native predecessor removal")
        assertEquals(1, membership.reservationCalls)
        assertEquals(2, calls.size, "no server participant mutation after activation")
        membership.preparedForRecovery = membership.preparedForRecovery?.copy(
            prepared = membership.preparedForRecovery!!.prepared.copy(fromRoster = remaining))
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service.removeGroupMember(conversation, bob),
            "an unrelated native Commit must not be mistaken for removing this account")
    }

    @Test
    fun groupRoleUsesNativeCatchUpAndDoesNotUnlockUnverifiedApplicationSends() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val epoch = FakeMlsRotationStore(native, alice)
        val membership = FakeMlsMembershipStore(native, alice)
        val feed = FakeMlsEpochEventRemote(emptyList())
        val calls = mutableListOf<List<String>>()
        val roles = object : MlsGroupRoleRemoteDataSource {
            override suspend fun setMemberRole(senderDeviceId: String, conversationId: String,
                targetUserId: String, role: String): Boolean {
                calls += listOf(senderDeviceId, conversationId, targetUserId, role)
                return true
            }
        }
        val service = service(epochRemote = feed, epochNative = epoch,
            membershipNative = membership, groupRoleRemote = roles)
        verified = false
        assertEquals(MlsGroupRoleOutcome.Updated,
            service.updateGroupMemberRole(conversation, bob, "admin"))
        assertEquals(listOf(listOf(device, conversation, bob, "admin")), calls)
        assertEquals(listOf(device), feed.devices, "native catch-up precedes the authorization RPC")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            service.sendText(conversation, client, "still unverified"))
        assertEquals(0, native.prepareCalls)
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsGroupRoleOutcome.AwaitingCommit,
            service.updateGroupMemberRole(conversation, bob, "member"))
        assertEquals(1, calls.size, "a reservation on another device prevents the role RPC")
        remote.current = remote.current?.copy(transitionPending = false)
        epoch.pending = listOf(MlsProtectedRotation(alice, MlsPreparedEpochCommitDto(
            conversation, client, device, 1, groupId, 1, roster,
            fromMembershipRevision = 1, fromRoster = roster, commitWire = "unpublished-commit",
        )))
        assertEquals(MlsGroupRoleOutcome.AwaitingCommit,
            service.updateGroupMemberRole(conversation, bob, "member"))
        epoch.pending = emptyList()
        membership.reserveMembership(alice, conversation, client, remote.current!!, 2, roster)
        assertEquals(MlsGroupRoleOutcome.AwaitingCommit,
            service.updateGroupMemberRole(conversation, bob, "member"))
        assertEquals(1, calls.size, "neither local unpublished Commit can change roles")
    }

    @Test
    fun groupRoleRejectsMissingNativeGroupDisabledEpochAndUnauthenticatedFeed() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        var mutations = 0
        val roles = object : MlsGroupRoleRemoteDataSource {
            override suspend fun setMemberRole(senderDeviceId: String, conversationId: String,
                targetUserId: String, role: String): Boolean {
                mutations++
                return true
            }
        }
        val epoch = FakeMlsRotationStore(native, alice)
        val membership = FakeMlsMembershipStore(native, alice)
        val coordinator = service(epochRemote = FakeMlsEpochEventRemote(emptyList()), epochNative = epoch,
            membershipNative = membership, groupRoleRemote = roles)
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            coordinator.updateGroupMemberRole(conversation, alice, "member"))
        native.localGroup = false
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            coordinator.updateGroupMemberRole(conversation, bob, "admin"))
        native.localGroup = true
        native.localGroupError = true
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            coordinator.updateGroupMemberRole(conversation, bob, "admin"))
        native.localGroupError = false
        remote.current = remote.current?.copy(enabled = false)
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            coordinator.updateGroupMemberRole(conversation, bob, "admin"))
        remote.current = remote.current?.copy(enabled = true,
            roster = roster.map { it.copy(deviceId = "other-phone-01") })
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            coordinator.updateGroupMemberRole(conversation, bob, "admin"))
        assertEquals(0, mutations)
        val badFeed = FakeMlsEpochEventRemote(listOf(MlsEpochEventDto("commit", 1)))
        remote.current = remote.current?.copy(roster = roster)
        val rejected = service(epochRemote = badFeed, epochNative = epoch,
            membershipNative = membership, groupRoleRemote = roles)
        assertEquals(MlsGroupRoleOutcome.Unavailable,
            rejected.updateGroupMemberRole(conversation, bob, "admin"))
        assertEquals(0, mutations, "a malformed server Commit cannot be skipped for a role write")
    }

    @Test
    fun deviceSyncReservesOnlyTheNewInstallationAndRetriesItsExactNativeIntent() = runTest {
        val tablet = "bob-tablet-02"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        val next = old.map { if (it.userId == bob) it.copy(revision = 2) else it } +
            MlsWireRecipientDto(bob, 2, tablet, "key-three", "metochat:mls:v1:$bob:$tablet")
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = next.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val coordinator = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory)
        verified = false
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.reconcileDevices(conversation))
        assertEquals(1, membership.reservationCalls)
        assertEquals(1, membership.reserved?.intent?.toMembershipRevision)
        assertEquals(next, membership.reserved?.intent?.toRoster)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.reconcileDevices(conversation))
        assertEquals(1, membership.reservationCalls, "retry must reuse the same SQLCipher Commit ID")
        // Server activation alone is not evidence of our OWN native predecessor. Only the
        // exact prepared device-only Commit is eligible for an activation-response retry.
        remote.current = MlsConversationStateDto(true, groupId, 2, 1, next)
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        membership.preparedForRecovery = MlsProtectedMembership(alice, MlsPreparedEpochCommitDto(
            conversation, membership.reserved!!.intent.commitId, device, 1, groupId, 1, next,
            fromMembershipRevision = 1, fromRoster = old, commitWire = "opaque-device-commit",
        ))
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.reconcileDevices(conversation))
        assertEquals(1, membership.reservationCalls, "an activated server row is never a new local intent")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            coordinator.sendText(conversation, client, "a device Commit cannot verify an identity"))
    }

    @Test
    fun offlineAuthorRetiresOnlyAnExactActivatedOutboxBeforeReplayingLaterSignedCommit() = runTest {
        val tablet = "bob-tablet-02"
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        val next = old + MlsWireRecipientDto(bob, 1, tablet, "key-three",
            "metochat:mls:v1:$bob:$tablet")
        val moment = Instant.parse("2027-01-17T12:00:00Z")
        val target = com.metoly.metochat.core.network.e2ee.MlsWelcomeRecipientDto(bob, tablet, "ref-tablet")
        val initial = MlsConversationStateDto(true, groupId, 1, 1, old)
        remote.current = MlsConversationStateDto(true, groupId, 3, 1, next)
        val membership = FakeMlsMembershipStore(native, alice)
        membership.reserveMembership(alice, conversation, client, initial, 1, next)
        val prepared = MlsPreparedEpochCommitDto(conversation, client, device, 1, groupId, 1,
            next, fromMembershipRevision = 1, fromRoster = old,
            commitWire = "original-signed-commit", welcomeRecipients = listOf(target),
            welcomeWire = "original-welcome")
        membership.preparedForRecovery = MlsProtectedMembership(alice, prepared)
        native.advanceRotationForTest(conversation, client, 2) // Native already merged and ACKed ours.
        val published = MlsEpochCommitDto(conversation, client, alice, device, groupId, 1, 2,
            1, 1, old, next, 1, prepared.commitWire, prepared.welcomeWire,
            listOf(target), 2, moment, activatedAt = moment)
        val laterId = "55555555-5555-5555-5555-555555555555"
        val later = MlsEpochCommitEventDto(conversation, laterId, bob, "bob-phone-01",
            groupId, 2, 3, 1, 1, next, next, "later-signed-rotation", 1, 3, moment)
        val transport = object : FakeMlsEpochEventRemote(listOf(
            MlsEpochEventDto("commit", 3, epochCommit = later))) {
            var confirmed: MlsEpochCommitDto? = published.copy(activatedAt = null)
            override suspend fun confirm(conversationId: String, commitId: String,
                senderDeviceId: String): MlsEpochCommitDto? = confirmed
        }
        val rotation = FakeMlsRotationStore(native, alice)
        val guardedRotation = object : MlsNativeEpochStore by rotation {
            override suspend fun applyRotation(ownerId: String, row: MlsEpochCommitEventDto): Boolean {
                check(membership.pendingMemberships(ownerId).isEmpty()) {
                    "a later signed Commit cannot be processed before the author's outbox closes"
                }
                return rotation.applyRotation(ownerId, row)
            }
        }
        val coordinator = service(epochRemote = transport, epochNative = guardedRotation,
            membershipNative = membership, directoryRemote = FakeMlsDirectory())
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation),
            "a pending server activation is not proof the author's outbox is finished")
        transport.confirmed = published.copy(commitWire = "a different Commit")
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation),
            "an activated ID without identical native bytes cannot retire the outbox")
        assertEquals(emptyList(), transport.devices, "neither invalid receipt may replay future events")
        assertEquals(emptyList(), rotation.applied)
        assertEquals(1, membership.pendingMemberships(alice).size)

        transport.confirmed = published
        assertEquals(MlsEpochRotationOutcome.Activated(3), coordinator.reconcileDevices(conversation))
        assertEquals(emptyList(), membership.pendingMemberships(alice))
        assertEquals(listOf(laterId), rotation.applied)
        assertEquals(listOf(laterId), transport.acknowledged)
        assertEquals(MlsReceiveCursor(3, laterId), native.receiveCursor(alice, conversation))
        assertEquals(1, membership.reservationCalls, "catch-up never creates another membership")
        assertEquals(0, native.prepareCalls, "no application is prepared before native catch-up")
    }

    @Test
    fun deviceSyncRevocationDoesNotRemoveAnAccountAndReportsAlreadyCurrent() = runTest {
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
            MlsWireRecipientDto(bob, 1, "bob-tablet-02", "key-three", "metochat:mls:v1:$bob:bob-tablet-02"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory().apply {
            rows = old.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, 1) }
        }
        val membership = FakeMlsMembershipStore(native, alice)
        val coordinator = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.reconcileDevices(conversation),
            "a relay-directory match alone is not native signed-tree freshness")
        native.localSnapshot = MlsNativeComparisonSnapshot(groupId, 2, 1, device,
            old, listOf(false, false, false))
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation),
            "a stale or future native epoch cannot be called current")
        native.localSnapshot = MlsNativeComparisonSnapshot(groupId, 1, 1, device,
            old, listOf(false, false, false))
        assertEquals(MlsEpochRotationOutcome.AlreadyCurrent, coordinator.reconcileDevices(conversation))
        assertEquals(0, membership.reservationCalls)
        val remaining = listOf(old.first(), old[1].copy(revision = 2))
        directory.rows = remaining.map { MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
            it.signatureKey, it.credentialIdentity, 1) }
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.reconcileDevices(conversation))
        assertEquals(1, membership.reservationCalls)
        assertEquals(remaining, membership.reserved?.intent?.toRoster)
        assertEquals(1, membership.reserved?.intent?.toMembershipRevision,
            "revoking an installation is NOT an account membership revision")
    }

    @Test
    fun deviceSyncRejectsAccountRevisionAndRetainedSignerChangesBeforeNativeReservation() = runTest {
        val old = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, old)
        val directory = FakeMlsDirectory()
        val membership = FakeMlsMembershipStore(native, alice)
        val coordinator = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            membershipNative = membership, directoryRemote = directory)
        fun rows(roster: List<MlsWireRecipientDto>, revision: Int = 1) = roster.map {
            MlsDeviceDirectoryRowDto(it.userId, it.revision, it.deviceId,
                it.signatureKey, it.credentialIdentity, revision)
        }
        directory.rows = rows(old + MlsWireRecipientDto(
            "cccccccc-cccc-cccc-cccc-cccccccccccc", 1, "carol-phone-01", "key-three",
            "metochat:mls:v1:cccccccc-cccc-cccc-cccc-cccccccccccc:carol-phone-01"))
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        directory.rows = rows(old + old.last().copy(deviceId = "bob-tablet-02", signatureKey = "key-three",
            credentialIdentity = "metochat:mls:v1:$bob:bob-tablet-02"), revision = 2)
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        directory.rows = rows(listOf(old.first(), old.last().copy(signatureKey = "substituted")))
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        directory.rows = rows(listOf(old.first(), old.last().copy(revision = 2)))
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        directory.rows = rows(old).map { if (it.userId == bob) it.copy(signatureKey = null,
            credentialIdentity = null) else it }
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation),
            "a signed-out/revoked device with a still-live session must not be silently omitted")
        assertEquals(0, membership.reservationCalls,
            "a device-only button must not reserve a person add, revision change or signer swap")
        // An unfinished admin mutation must not be driven forward by this different button.
        membership.reserveMembership(alice, conversation, client, remote.current!!, 2,
            old + MlsWireRecipientDto("cccccccc-cccc-cccc-cccc-cccccccccccc", 1,
                "carol-phone-01", "key-three",
                "metochat:mls:v1:cccccccc-cccc-cccc-cccc-cccccccccccc:carol-phone-01"))
        directory.rows = rows(old)
        val beforeFetches = directory.fetches
        assertEquals(MlsEpochRotationOutcome.Conflict, coordinator.reconcileDevices(conversation))
        assertEquals(beforeFetches, directory.fetches)
        assertEquals(1, membership.reservationCalls)
    }

    @Test
    fun explicitSameRosterRotationReservesOneNativeCommitAndNeverGrantsSendPermission() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val epoch = FakeMlsRotationStore(native, alice, canPrepare = true)
        val membership = FakeMlsMembershipStore(native, alice)
        val coordinator = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            epochNative = epoch, membershipNative = membership)
        verified = false
        assertFalse(coordinator.hasPendingRotation(conversation))
        assertEquals(MlsEpochRotationOutcome.Unavailable, coordinator.retryPendingRotation(conversation),
            "a retry-only action may not stage a fresh Commit")
        assertEquals(0, epoch.preparations)
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.rotateEpoch(conversation))
        assertTrue(coordinator.hasPendingRotation(conversation))
        val prepared = epoch.pending.single().prepared
        assertEquals(1, epoch.preparations)
        assertEquals(roster, prepared.fromRoster)
        assertEquals(roster, prepared.roster)
        assertEquals(1, prepared.fromMembershipRevision)
        assertEquals(1, prepared.membershipRevision)
        assertNull(membership.reserved, "self-update may not create a group-account/device intent")
        assertEquals(MlsEpochRotationOutcome.RetryExactCommit, coordinator.retryPendingRotation(conversation))
        assertEquals(1, epoch.preparations, "uncertain transport must reuse the exact native Commit")
        assertEquals(prepared.commitId, epoch.pending.single().prepared.commitId)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            coordinator.sendText(conversation, client, "epoch change cannot independently verify a signer"))
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun sameRosterRotationWaitsForReceiptsAndClaimsActivationOnlyAfterTheExactCommit() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val epoch = FakeMlsRotationStore(native, alice, canPrepare = true)
        val now = Instant.parse("2026-12-08T12:00:00Z")
        val transport = object : FakeMlsEpochEventRemote(emptyList()) {
            var published: MlsEpochCommitDto? = null
            var publications = 0
            var acknowledgments = 0
            var permitActivation = false
            var wrongRosterOnActivation = false

            override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto {
                check(published == null && prepared.fromRoster == prepared.roster)
                publications++
                return MlsEpochCommitDto(prepared.conversationId, prepared.commitId, alice,
                    prepared.senderDeviceId, prepared.groupId, prepared.fromEpoch, prepared.fromEpoch + 1,
                    prepared.membershipRevision, prepared.membershipRevision, prepared.roster,
                    prepared.roster, 1, prepared.commitWire, null, emptyList(), 1, now).also {
                    published = it
                    remote.current = remote.current?.copy(transitionPending = true)
                }
            }
            override suspend fun confirm(conversationId: String, commitId: String,
                senderDeviceId: String): MlsEpochCommitDto? = published?.takeIf {
                it.conversationId == conversationId && it.commitId == commitId &&
                    it.senderDeviceId == senderDeviceId
            }
            override suspend fun eventsAfter(conversationId: String, recipientDeviceId: String,
                afterDeliveryOrder: Long?, limit: Int): List<MlsEpochEventDto> {
                val row = published ?: return emptyList()
                if (recipientDeviceId != device || conversationId != row.conversationId ||
                    afterDeliveryOrder != null && afterDeliveryOrder >= row.deliveryOrder
                ) return emptyList()
                val event = MlsEpochCommitEventDto(row.conversationId, row.commitId, alice,
                    row.senderDeviceId, row.groupId, row.fromEpoch, row.toEpoch,
                    row.fromMembershipRevision, row.toMembershipRevision,
                    row.fromRoster, row.toRoster, row.commitWire, 1, row.deliveryOrder, row.createdAt)
                return listOf(MlsEpochEventDto("commit", row.deliveryOrder, epochCommit = event))
            }
            override suspend fun acknowledgeCommit(conversationId: String, commitId: String,
                recipientDeviceId: String): Boolean {
                check(conversationId == this@MlsApplicationMessagesTest.conversation &&
                    commitId == published?.commitId && recipientDeviceId == device)
                acknowledgments++
                return true
            }
            override suspend fun activate(conversationId: String, commitId: String,
                senderDeviceId: String): Boolean {
                val row = published ?: return false
                if (!permitActivation || acknowledgments == 0 || conversationId != row.conversationId ||
                    commitId != row.commitId || senderDeviceId != row.senderDeviceId) return false
                published = row.copy(activatedAt = now)
                remote.current = remote.current?.copy(epoch = row.toEpoch,
                    roster = if (wrongRosterOnActivation) row.toRoster.reversed() else row.toRoster,
                    transitionPending = false)
                return true
            }
        }
        val coordinator = service(epochRemote = transport, epochNative = epoch)
        verified = false
        assertEquals(MlsEpochRotationOutcome.AwaitingReceipts, coordinator.rotateEpoch(conversation))
        assertEquals(1, epoch.preparations)
        assertEquals(1, transport.publications)
        assertEquals(1, transport.acknowledgments,
            "only a native-applied Commit can create the sender receipt")
        assertEquals(1L, native.receiveCursor(alice, conversation)?.deliveryOrder)
        assertEquals(1L, remote.current?.epoch, "the relay receipt cannot activate the group alone")
        transport.permitActivation = true
        transport.wrongRosterOnActivation = true
        assertEquals(MlsEpochRotationOutcome.AwaitingReceipts, coordinator.rotateEpoch(conversation),
            "a matching activated Commit is insufficient when server state has a different roster")
        assertEquals(1, epoch.pending.size, "do not discard the native intent on a mismatched state")
        transport.wrongRosterOnActivation = false
        coordinator.resumePending() // A foreground tick, without a chat screen or another tap.
        assertEquals(1, epoch.preparations, "recipient ACK retry cannot stage a new self-update")
        assertEquals(1, transport.publications)
        assertEquals(2L, remote.current?.epoch)
        assertTrue(epoch.pending.isEmpty())
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            coordinator.sendText(conversation, client, "relay activation is not device identity"))
    }

    @Test
    fun manualSelfUpdateRejectsPendingMembershipAndTamperedChangedRosterAttempt() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val epoch = FakeMlsRotationStore(native, alice, canPrepare = true)
        val membership = FakeMlsMembershipStore(native, alice)
        membership.reserveMembership(alice, conversation, client, remote.current!!, 2,
            roster + MlsWireRecipientDto("cccccccc-cccc-cccc-cccc-cccccccccccc", 1,
                "carol-phone-01", "key-three",
                "metochat:mls:v1:cccccccc-cccc-cccc-cccc-cccccccccccc:carol-phone-01"))
        val feed = FakeMlsEpochEventRemote(emptyList())
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service(epochRemote = feed, epochNative = epoch, membershipNative = membership)
                .rotateEpoch(conversation))
        assertEquals(0, epoch.preparations)
        epoch.pending = listOf(MlsProtectedRotation(alice, MlsPreparedEpochCommitDto(
            conversation, client, device, 1, groupId, 1, roster,
            fromMembershipRevision = 2, fromRoster = roster, commitWire = "changed-revision",
        )))
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service(epochRemote = feed, epochNative = epoch,
                membershipNative = FakeMlsMembershipStore(native, alice)).rotateEpoch(conversation))
        epoch.pending = listOf(MlsProtectedRotation(alice, epoch.pending.single().prepared.copy(
            fromMembershipRevision = 1, fromRoster = roster.reversed())))
        assertEquals(MlsEpochRotationOutcome.Conflict,
            service(epochRemote = feed, epochNative = epoch,
                membershipNative = FakeMlsMembershipStore(native, alice)).rotateEpoch(conversation))
        assertEquals(0, epoch.preparations)
    }

    @Test
    fun pendingRemoteTransitionStopsNewRotationAndReconciliationBeforeNativePreparation() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster,
            transitionPending = true)
        val nativeEpoch = FakeMlsRotationStore(native, alice)
        val nativeMembership = FakeMlsMembershipStore(native, alice)
        val service = service(epochRemote = FakeMlsEpochEventRemote(emptyList()),
            epochNative = nativeEpoch, membershipNative = nativeMembership,
            directoryRemote = FakeMlsDirectory())
        assertEquals(MlsEpochRotationOutcome.Conflict, service.rotateEpoch(conversation))
        assertEquals(MlsEpochRotationOutcome.Conflict, service.reconcileMembership(conversation))
        assertEquals(0, nativeMembership.reservationCalls,
            "an observed server mutation cannot become an independent local intent")
    }

    @Test
    fun groupRoleDoesNotPublishAnotherOwnersCacheAfterTheRpcReply() = runTest {
        val roster = listOf(
            MlsWireRecipientDto(alice, 1, device, "key-one", "metochat:mls:v1:$alice:$device"),
            MlsWireRecipientDto(bob, 1, "bob-phone-01", "key-two", "metochat:mls:v1:$bob:bob-phone-01"),
        )
        remote.current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val roles = object : MlsGroupRoleRemoteDataSource {
            override suspend fun setMemberRole(senderDeviceId: String, conversationId: String,
                targetUserId: String, role: String): Boolean {
                owner.userId.value = bob
                return true
            }
        }
        assertEquals(MlsGroupRoleOutcome.SessionChanged, service(
            epochRemote = FakeMlsEpochEventRemote(emptyList()),
            epochNative = FakeMlsRotationStore(native, alice),
            membershipNative = FakeMlsMembershipStore(native, alice), groupRoleRemote = roles,
        ).updateGroupMemberRole(conversation, bob, "admin"))
    }

    @Test
    fun ownerChangeDuringFetchDoesNotCommitAnotherAccountsWire() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999993", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "must not show")
        remote.onFetch = { owner.userId.value = bob }
        watch(service())
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))
    }
}

/** Orchestration-only fake; cryptographic verification is covered by native Rust tests. */
private class FakeMlsRotationStore(
    private val application: FakeMlsApplicationStore, private val owner: String,
    private val canPrepare: Boolean = false,
) : MlsNativeEpochStore {
    val applied = mutableListOf<String>()
    var pending = emptyList<MlsProtectedRotation>()
    var preparations = 0
        private set
    private val awaiting = mutableListOf<MlsRotationReceipt>()

    override suspend fun prepareRotation(ownerId: String, conversationId: String, commitId: String,
        state: MlsConversationStateDto): MlsProtectedRotation {
        check(canPrepare && ownerId == owner && pending.isEmpty())
        preparations++
        return MlsProtectedRotation(ownerId, MlsPreparedEpochCommitDto(
            conversationId, commitId, "alice-phone-01", state.epoch, state.groupId,
            state.membershipRevision, state.roster, commitWire = "opaque-test-rotation",
        )).also { pending = listOf(it) }
    }
    override suspend fun pendingRotations(ownerId: String): List<MlsProtectedRotation> = pending
    override suspend fun applyRotation(ownerId: String, row: MlsEpochCommitEventDto): Boolean {
        check(ownerId == owner && row.commitId !in applied)
        application.advanceRotationForTest(row.conversationId, row.commitId, row.deliveryOrder)
        applied += row.commitId
        awaiting += MlsRotationReceipt(row.conversationId, row.commitId)
        return true
    }
    override suspend fun unacknowledgedRotations(ownerId: String): List<MlsRotationReceipt> {
        check(ownerId == owner)
        return awaiting.toList()
    }
    override suspend fun markRotationAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(ownerId == owner && awaiting.remove(receipt))
    }
    override suspend fun markRotationActivated(ownerId: String, receipt: MlsRotationReceipt) {
        check(canPrepare && ownerId == owner && pending.singleOrNull()?.prepared?.commitId == receipt.commitId)
        pending = emptyList()
    }
}

/** Only the product ordering/ACK seam is faked; Rust tests cover OpenMLS signatures. */
private class FakeMlsMembershipStore(
    private val application: FakeMlsApplicationStore, private val owner: String,
) : MlsNativeMembershipStore {
    val applied = mutableListOf<String>()
    private val awaiting = mutableListOf<MlsRotationReceipt>()
    var reserved: MlsReservedMembership? = null
        private set
    var preparedForRecovery: MlsProtectedMembership? = null
    var reservationCalls = 0
        private set

    override suspend fun reserveMembership(ownerId: String, conversationId: String, commitId: String,
        state: MlsConversationStateDto,
        toRevision: Int, toRoster: List<MlsWireRecipientDto>,
    ): MlsReservedMembership {
        check(ownerId == owner && reserved == null)
        reservationCalls++
        return MlsReservedMembership(ownerId, MlsMembershipIntent(conversationId, commitId,
            state.groupId, state.epoch, state.membershipRevision, toRevision, toRoster)).also {
            reserved = it
        }
    }
    override suspend fun pendingMemberships(ownerId: String): List<MlsReservedMembership> {
        check(ownerId == owner)
        return listOfNotNull(reserved)
    }
    override suspend fun prepareMembership(ownerId: String, conversationId: String,
        claimed: List<MlsClaimedKeyPackageDto>): MlsProtectedMembership = error("Unused")
    override suspend fun loadPreparedMembership(ownerId: String,
        conversationId: String): MlsProtectedMembership? = preparedForRecovery
    override suspend fun applyMembership(ownerId: String, row: MlsEpochCommitEventDto): Boolean {
        check(ownerId == owner && row.commitId !in applied)
        application.advanceRotationForTest(row.conversationId, row.commitId, row.deliveryOrder)
        applied += row.commitId
        awaiting += MlsRotationReceipt(row.conversationId, row.commitId)
        return true
    }
    override suspend fun unacknowledgedMemberships(ownerId: String): List<MlsRotationReceipt> {
        check(ownerId == owner)
        return awaiting.toList()
    }
    override suspend fun markMembershipAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(ownerId == owner && awaiting.remove(receipt))
    }
    override suspend fun markMembershipActivated(ownerId: String, receipt: MlsRotationReceipt) {
        check(ownerId == owner && reserved?.intent?.conversationId == receipt.conversationId &&
            reserved?.intent?.commitId == receipt.commitId &&
            preparedForRecovery?.prepared?.commitId == receipt.commitId &&
            receipt !in awaiting)
        reserved = null
        preparedForRecovery = null
    }
}

private open class FakeMlsEpochEventRemote(
    private val rows: List<MlsEpochEventDto>,
) : MlsEpochCommitRemoteDataSource {
    val cursors = mutableListOf<Long?>()
    val devices = mutableListOf<String>()
    val acknowledged = mutableListOf<String>()
    val inboxRows = mutableListOf<MlsPendingCommitInboxDto>()
    val inboxCursors = mutableListOf<Pair<Instant?, String?>>()
    var onInbox: () -> Unit = {}
    var failNextAcknowledge = false
    var onAcknowledge: suspend () -> Unit = {}

    override suspend fun eventsAfter(
        conversationId: String, recipientDeviceId: String,
        afterDeliveryOrder: Long?, limit: Int,
    ): List<MlsEpochEventDto> {
        cursors += afterDeliveryOrder
        devices += recipientDeviceId
        return rows.filter { afterDeliveryOrder == null || it.deliveryOrder > afterDeliveryOrder }.take(limit)
    }

    override suspend fun claimPackage(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        recipientUserId: String, recipientDeviceId: String, expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto = error("Unused")

    override suspend fun claimPackages(senderDeviceId: String, conversationId: String,
        commitId: String, fromEpoch: Long, targets: List<MlsWireRecipientDto>):
        List<MlsClaimedKeyPackageDto> = error("Unused")

    override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto = error("Unused")
    override suspend fun confirm(conversationId: String, commitId: String,
        senderDeviceId: String): MlsEpochCommitDto? = error("Unused")
    override suspend fun welcome(conversationId: String, commitId: String,
        recipientDeviceId: String): MlsEpochWelcomeDto? = error("Unused")
    override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> = error("Unused")
    override suspend fun acknowledgedTargetActivationInbox(recipientDeviceId: String,
        beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int):
        List<com.metoly.metochat.core.network.e2ee.MlsAckedTargetActivationHintDto> = error("Unused")
    override suspend fun acknowledgeCommit(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean {
        onAcknowledge()
        if (failNextAcknowledge) {
            failNextAcknowledge = false
            error("Simulated ACK timeout after native commit")
        }
        acknowledged += commitId
        return true
    }
    override suspend fun pendingCommitInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsPendingCommitInboxDto> {
        check(recipientDeviceId == "alice-phone-01")
        inboxCursors += beforeCreatedAt to beforeCommitId
        onInbox()
        return inboxRows.filter { row -> row.commitId !in acknowledged &&
            (beforeCreatedAt == null || row.createdAt < beforeCreatedAt ||
                row.createdAt == beforeCreatedAt && row.commitId < beforeCommitId.orEmpty())
        }.take(limit)
    }
    override suspend fun acknowledgeWelcome(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean = error("Unused")
    override suspend fun activate(conversationId: String, commitId: String,
        senderDeviceId: String): Boolean = error("Unused")
}
