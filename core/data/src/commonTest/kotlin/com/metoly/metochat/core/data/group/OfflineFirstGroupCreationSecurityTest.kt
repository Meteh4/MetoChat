@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.conversation.MlsNativePreviewOpener
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsApplicationDelivery
import com.metoly.metochat.core.data.e2ee.toMessage
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationRemote
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNamedGroupOutcome
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.data.media.FileKitLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus
import com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsLeaveStatus
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** A legacy RPC must not be invoked when the group title/roster has no MLS implementation. */
internal class OfflineFirstGroupCreationSecurityTest {
    private val userId = "11111111-1111-1111-1111-111111111111"
    private val chatId = ConversationId("22222222-2222-2222-2222-222222222222")
    private val owner = FakeLocalDataOwner(userId)
    private val network = FakeNetworkMonitor(true)
    private val routingRemote = FakeMlsRoutingRemoteDataSource()
    private val cached = FakeConversationDao()

    private fun TestScope.repository(
        nativeGroups: MlsNativeApplicationStore? = null,
        nativePreviews: MlsNativePreviewOpener? = null,
        groupRemote: GroupRemoteDataSource = NoGroupRemote(),
        mlsMessages: MlsApplicationMessages? = null,
        namedGroupCreation: (suspend (String, List<String>) -> MlsNamedGroupOutcome)? = null,
        namedGroupResume: (suspend (String, String, List<String>) -> MlsNamedGroupOutcome)? = null,
        leave: MlsGroupSelfLeaveRemoteDataSource? = null,
    ) = OfflineFirstGroupRepository(
        remote = groupRemote, // All other legacy group RPCs throw in these tests.
        media = FakeMediaRemoteDataSource(),
        files = FileKitLocalFileStore(),
        conversationsRemote = FakeConversationRemote(rows = { emptyList() }),
        conversations = cached,
        pagingStates = FakePagingStateDao(),
        transactions = ImmediateTransactions, owner = owner, network = network,
        applicationScope = backgroundScope,
        mlsRouting = MlsRoutingGate(routingRemote, owner),
        nativeGroups = nativeGroups,
        nativePreviews = nativePreviews,
        mlsMessages = mlsMessages,
        namedGroupCreation = namedGroupCreation,
        namedGroupResume = namedGroupResume,
        mlsLeave = leave,
        installationId = { "test-device" },
    )

    @Test
    fun titleNeverReachesLegacyGroupCreationRpc() = runTest {
        val repo = repository()
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.createGroup("Private family plans", listOf(UserId("friend"))))
        assertEquals(AppResult.Failure(GroupError.InvalidTitle), repo.createGroup("  ", listOf(UserId("friend"))))
        assertEquals(emptyList(), cached.rows.value.values.toList())
    }

    @Test
    fun titledGroupNeverReportsSuccessUntilTheExactNativeTitleIsAcknowledged() = runTest {
        val calls = mutableListOf<Pair<String, List<String>>>()
        var state: MlsNamedGroupOutcome = MlsNamedGroupOutcome.WaitingForOtherDevices(chatId.value)
        val repo = repository(namedGroupCreation = { title, members ->
            calls += title to members
            state
        })
        val friendId = "33333333-3333-3333-3333-333333333333"
        val members = listOf(UserId(friendId))
        assertEquals(AppResult.Failure(GroupError.CreationPending(chatId, GroupError.AwaitingEncryption)),
            repo.createGroup(" Family ", members))
        state = MlsNamedGroupOutcome.VerificationRequired(chatId.value)
        assertEquals(AppResult.Failure(GroupError.CreationPending(chatId, GroupError.VerificationRequired)),
            repo.createGroup(" Family ", members))
        state = MlsNamedGroupOutcome.ConfirmationUnknown(chatId.value)
        assertEquals(AppResult.Failure(GroupError.CreationPending(chatId, GroupError.ConfirmationUnknown)),
            repo.createGroup(" Family ", members))
        assertEquals(emptyList(), cached.rows.value.values.toList())
        assertEquals(List(3) { "Family" to listOf(friendId) }, calls)
        state = MlsNamedGroupOutcome.Ready(chatId.value)
        assertEquals(AppResult.Success(chatId), repo.createGroup(" Family ", members))
        assertEquals(4, calls.size)
    }

    @Test
    fun pendingDraftRetriesOnlyItsNativeIdAndRejectsACrossGroupResult() = runTest {
        val members = listOf(UserId("33333333-3333-3333-3333-333333333333"))
        var reservations = 0
        val resumed = mutableListOf<Triple<String, String, List<String>>>()
        var outcome: MlsNamedGroupOutcome = MlsNamedGroupOutcome.WaitingForOtherDevices(chatId.value)
        val repo = repository(
            namedGroupCreation = { _, _ ->
                reservations++
                MlsNamedGroupOutcome.WaitingForOtherDevices(chatId.value)
            },
            namedGroupResume = { id, title, requested ->
                resumed += Triple(id, title, requested)
                outcome
            },
        )
        assertEquals(AppResult.Failure(GroupError.CreationPending(chatId, GroupError.AwaitingEncryption)),
            repo.createGroup("Family", members))
        assertEquals(AppResult.Failure(GroupError.CreationPending(chatId, GroupError.AwaitingEncryption)),
            repo.resumeGroupCreation(chatId, "Family", members))
        outcome = MlsNamedGroupOutcome.Ready("44444444-4444-4444-4444-444444444444")
        assertEquals(AppResult.Failure(GroupError.ConfirmationUnknown),
            repo.resumeGroupCreation(chatId, "Family", members))
        outcome = MlsNamedGroupOutcome.Ready(chatId.value)
        assertEquals(AppResult.Success(chatId), repo.resumeGroupCreation(chatId, "Family", members))
        assertEquals(1, reservations, "a foreground title ACK must not create another group")
        assertEquals(List(3) { Triple(chatId.value, "Family", members.map { it.value }) }, resumed)
    }

    @Test
    fun firstReleaseRefusesMetadataAndRosterWritesEvenForAnExplicitLegacyRoute() = runTest {
        val repo = repository() // Fake routing reports Legacy; remote throws if any writer is called.
        val unavailable = AppResult.Failure(GroupError.EncryptionUnavailable)
        assertEquals(unavailable, repo.renameGroup(chatId, "Never send this title"))
        assertEquals(unavailable, repo.addMembers(chatId, listOf(UserId("peer"))))
        assertEquals(unavailable, repo.removeMember(chatId, UserId("peer")))
        assertEquals(unavailable, repo.updateMemberRole(chatId, UserId("peer"), ConversationRole.Admin))
        assertEquals(unavailable, repo.leaveGroup(chatId))
        val picked = LocalFile("picked/unsent.jpg", "unsent.jpg", 12, "image/jpeg")
        assertEquals(unavailable, repo.updateGroupPhoto(chatId, picked))
        assertEquals(unavailable, repo.updateGroupCreationPhoto(chatId, picked,
            "55555555-5555-5555-5555-555555555555"))
        assertEquals(AppResult.Failure(GroupError.InvalidPhoto),
            repo.updateGroupCreationPhoto(chatId, picked, "not-an-mls-client-id"))
    }

    @Test
    fun aLocalMlsGroupOrLockedVaultBlocksLegacyGroupMutationsDespiteServerLegacyClaim() = runTest {
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        val repo = repository(native)
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Private family name"))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.addMembers(chatId, listOf(UserId("new member"))))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.removeGroupPhoto(chatId))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
        native.localGroupError = true
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Still private"))
        assertEquals(emptyList(), cached.rows.value.values.toList())
    }

    @Test
    fun leaveKeepsTheGroupAndDoesNotReportSuccessUntilThePeerActivates() = runTest {
        routingRemote.protectedConversations += chatId.value
        cached.store(chatId.value, activityMicros = 1_000, kind = "group")
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        var state = MlsLeaveStatus.NotRequested
        var requests = 0
        var finishes = 0
        var soleMemberActivated = false
        val leave = object : MlsGroupSelfLeaveRemoteDataSource {
            override suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus {
                assertEquals("test-device", deviceId)
                assertEquals(chatId.value, conversationId)
                return state
            }
            override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus {
                requests++
                state = MlsLeaveStatus.Pending
                return state
            }
            override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus {
                finishes++
                if (soleMemberActivated) state = MlsLeaveStatus.Left
                return state // Rechecks the existing request; never creates new consent.
            }
            override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> =
                emptyList()
            override suspend fun next(deviceId: String, conversationId: String): String? =
                error("The leaving installation must not commit its own removal")
        }
        val repo = repository(nativeGroups = native, leave = leave)
        assertEquals(AppResult.Success(GroupLeaveStatus.NotRequested), repo.leaveStatus(chatId))
        assertEquals(0, requests, "opening settings never submits a leave request")
        assertEquals(AppResult.Failure(GroupError.LeavePending), repo.leaveGroup(chatId))
        assertEquals(1, requests)
        assertEquals(AppResult.Success(GroupLeaveStatus.Pending), repo.leaveStatus(chatId))
        assertEquals(AppResult.Failure(GroupError.LeavePending), repo.leaveGroup(chatId))
        assertEquals(1, requests, "a pending retry cannot submit new consent or plaintext")
        assertEquals(1, finishes)
        assertEquals(chatId.value, cached.get(chatId.value)?.id)
        soleMemberActivated = true
        assertEquals(AppResult.Success(Unit), repo.leaveGroup(chatId),
            "terminal response, not the earlier participant deletion, authorizes exit")
        assertEquals(1, requests)
        assertEquals(2, finishes)
        assertEquals(null, cached.get(chatId.value), "only a confirmed server exit removes the local preview")
        assertEquals(AppResult.Success(GroupLeaveStatus.Left), repo.leaveStatus(chatId))
    }

    @Test
    fun ordinaryMemberExitsImmediatelyWhenServerRevokesMembershipWithoutAPeerCommit() = runTest {
        routingRemote.protectedConversations += chatId.value
        cached.store(chatId.value, activityMicros = 1_000, kind = "group")
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        var state = MlsLeaveStatus.NotRequested
        var consentCalls = 0
        val leave = object : MlsGroupSelfLeaveRemoteDataSource {
            override suspend fun status(deviceId: String, conversationId: String): MlsLeaveStatus = state
            override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus {
                assertEquals("test-device", deviceId)
                assertEquals(chatId.value, conversationId)
                consentCalls++
                state = MlsLeaveStatus.Left // Server revoked membership; peer rekey is independent.
                return state
            }
            override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("No earlier consent exists")
            override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> =
                emptyList()
            override suspend fun next(deviceId: String, conversationId: String): String? =
                error("The leaving member cannot author their own removal Commit")
        }
        val repo = repository(nativeGroups = native, leave = leave)
        assertEquals(AppResult.Success(GroupLeaveStatus.NotRequested), repo.leaveStatus(chatId))
        assertEquals(0, consentCalls, "opening settings is not exit consent")
        assertEquals(AppResult.Success(Unit), repo.leaveGroup(chatId))
        assertEquals(1, consentCalls)
        assertNull(cached.get(chatId.value), "the server revoke, not a UI-only hide, ends membership")
        assertEquals(AppResult.Success(GroupLeaveStatus.Left), repo.leaveStatus(chatId))
        assertEquals(AppResult.Success(Unit), repo.leaveGroup(chatId), "lost replies are idempotent")
        assertEquals(1, consentCalls)
    }

    @Test
    fun lastMemberLeavesOnlyAfterTheAuthenticatedTerminalRpcReturnsLeft() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        var calls = 0
        val leave = object : MlsGroupSelfLeaveRemoteDataSource {
            override suspend fun status(deviceId: String, conversationId: String) = MlsLeaveStatus.NotRequested
            override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus {
                assertEquals("test-device", deviceId)
                assertEquals(chatId.value, conversationId)
                calls++
                return MlsLeaveStatus.Left // Sole member; no recipient to rekey.
            }
            override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("No earlier consent exists")
            override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> =
                emptyList()
            override suspend fun next(deviceId: String, conversationId: String): String? =
                error("Never attempt to commit one's own removal")
        }
        val repo = repository(nativeGroups = native, leave = leave)
        assertEquals(AppResult.Success(GroupLeaveStatus.NotRequested), repo.leaveStatus(chatId))
        assertEquals(0, calls, "a status read is never exit consent")
        assertEquals(AppResult.Success(Unit), repo.leaveGroup(chatId))
        assertEquals(1, calls)
    }

    @Test
    fun aDowngradedOrMissingNativeGroupNeverSubmitsLeaveConsent() = runTest {
        val leave = object : MlsGroupSelfLeaveRemoteDataSource {
            override suspend fun status(deviceId: String, conversationId: String) = MlsLeaveStatus.NotRequested
            override suspend fun request(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("Missing or legacy-routed native group must not submit consent")
            override suspend fun finishExisting(deviceId: String, conversationId: String): MlsLeaveStatus =
                error("No earlier consent exists")
            override suspend fun pendingDepartures(deviceId: String, conversationId: String): List<String> =
                emptyList()
            override suspend fun next(deviceId: String, conversationId: String): String? = null
        }
        val repo = repository(leave = leave)
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
        routingRemote.protectedConversations += chatId.value
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
    }

    @Test
    fun groupListOpensTheAuthenticatedPreviewButRoomRetainsOnlyItsOriginalRow() = runTest {
        network.isOnline.value = false
        cached.store(chatId.value, activityMicros = 1_000, kind = "group")
        val original = cached.get(chatId.value)!!
        cached.upsert(listOf(original.copy(
            lastMessageId = "legacy-id", lastMessageSenderId = userId,
            lastMessageKind = "Text", lastMessageText = "untrusted server title",
            lastMessageSentMicros = 1_000,
        )))
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        val row = FakeMlsApplicationRemote(userId, "test-group").row(
            "native-group-message", "native-client", chatId.value, userId,
        )
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("opened group line"), SealedContent.Context(chatId.value, row.clientId),
        )
        native.stage(userId, row)
        native.complete(userId, row)
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            cached::get, FakeMetadataDao(), owner, backgroundScope)
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), network,
            MlsRoutingGate(routingRemote, owner))
        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository(native, opener).observeGroups()
                .first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertEquals("opened group line", page.items.single().lastMessage?.text)
        assertEquals("untrusted server title", cached.get(chatId.value)?.lastMessageText)
    }

    @Test
    fun nativeWelcomeReopensTheGroupListWithoutARealtimeSignalOrPlaintextCache() = runTest {
        network.isOnline.value = false
        cached.store(chatId.value, activityMicros = 1_000, kind = "group")
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
            .apply { localGroup = false }
        val relay = FakeMlsApplicationRemote(userId, "test-group")
        val cannotSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val messages = MlsApplicationMessages(
            native = native, remote = relay,
            delivery = MlsApplicationDelivery(native, relay, owner, cannotSend),
            owner = owner, applicationScope = backgroundScope,
            verifiedForSend = cannotSend, installationId = { "test-device" },
        )
        val repo = repository(native, nativeOpener(native), mlsMessages = messages)
        val observed = mutableListOf<PagedList<ConversationPreview>>()
        backgroundScope.launch {
            repo.observeGroups().collect { if (it is AppResult.Success) observed += it.data }
        }
        runCurrent()
        assertNull(observed.last().items.single().title)

        // The authenticated title is staged only after a durable native join. Neither the
        // server row nor Room emits a change; the ACK itself also sends no Realtime signal.
        native.localGroup = true
        addNativeTitle(native, chatId.value, 0, "Recipient's private group")
        messages.nativeGroupJoined(userId, chatId.value)
        runCurrent()
        assertEquals("Recipient's private group", observed.last().items.single().title)
        assertNull(cached.get(chatId.value)?.title)
    }

    @Test
    fun nativeWelcomeFetchesAMissedGroupRowWithoutWaitingForAnotherMessage() = runTest {
        val pages = GroupPages(emptyList())
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
            .apply { localGroup = false }
        val relay = FakeMlsApplicationRemote(userId, "test-group")
        val cannotSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val messages = MlsApplicationMessages(
            native = native, remote = relay,
            delivery = MlsApplicationDelivery(native, relay, owner, cannotSend),
            owner = owner, applicationScope = backgroundScope,
            verifiedForSend = cannotSend, installationId = { "test-device" },
        )
        val repo = repository(native, nativeOpener(native), pages, mlsMessages = messages)
        val observed = mutableListOf<PagedList<ConversationPreview>>()
        backgroundScope.launch {
            repo.observeGroups().collect { if (it is AppResult.Success) observed += it.data }
        }
        runCurrent()
        assertEquals(1, pages.requests.size)
        assertTrue(observed.last().items.isEmpty())

        // The server created the group but its Realtime broadcast was missed. The native
        // Welcome is durable: refresh server membership while opening only native metadata.
        pages.rows = listOf(groupRow(0, "Forged server name"))
        native.localGroup = true
        addNativeTitle(native, groupId(0), 0, "Private joined name")
        messages.nativeGroupJoined(userId, groupId(0))
        runCurrent()
        assertEquals(2, pages.requests.size)
        assertEquals("Private joined name", observed.last().items.single().title)
        assertNull(cached.get(groupId(0))?.title)
    }

    @Test
    fun metadataAndMemberChangesCannotBypassEncryptedCommitWhenMlsRequired() = runTest {
        routingRemote.protectedConversations += chatId.value
        val repo = repository()
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Do not leak this title"))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.addMembers(chatId, listOf(UserId("new member"))))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.updateMemberRole(chatId, UserId("peer"), ConversationRole.Admin))
        assertEquals(listOf(chatId.value), routingRemote.checked) // Positive MLS routing is sticky.
    }

    @Test
    fun renamedMlsGroupUsesNativeSenderWithoutWritingItsTitleToServerOrRoom() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "alice-phone-01", "test-group")
        val transport = FakeMlsApplicationRemote(userId, "test-group")
        val checked: suspend (String, String) -> Boolean = { user, chat -> user == userId && chat == chatId.value }
        val sender = MlsApplicationMessages(native, transport,
            MlsApplicationDelivery(native, transport, owner, checked), owner, backgroundScope, checked)
        val groupRemote = GroupPages(listOf(groupRow(0, "Untrusted old server title")
            .copy(conversationId = chatId.value, currentUserRole = "admin")))
        val result = repository(nativeGroups = native, groupRemote = groupRemote,
            mlsMessages = sender).renameGroup(chatId, "  Private family plans  ")
        assertEquals(AppResult.Success(Unit), result)
        assertEquals(1, transport.sent.size)
        assertEquals(1, native.prepareCalls)
        assertNull(cached.get(chatId.value)?.title)
        assertEquals("Private family plans", (native.history(userId, chatId.value, null, 1)
            .single().toMessage(chatId.value)
            .content as MessageContent.System).event.newTitle)
    }

    @Test
    fun renamedMlsGroupWaitsForVerificationWithoutTouchingLegacyWriters() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "alice-phone-01", "test-group")
        val transport = FakeMlsApplicationRemote(userId, "test-group")
        val neverVerified: suspend (String, String) -> Boolean = { _, _ -> false }
        val sender = MlsApplicationMessages(native, transport,
            MlsApplicationDelivery(native, transport, owner, neverVerified), owner, backgroundScope, neverVerified)
        val groupRemote = GroupPages(listOf(groupRow(0, "Untrusted title")
            .copy(conversationId = chatId.value, currentUserRole = "admin")))
        val result = repository(nativeGroups = native, groupRemote = groupRemote,
            mlsMessages = sender).renameGroup(chatId, "Private family plans")
        assertEquals(AppResult.Failure(GroupError.VerificationRequired), result)
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), transport.sent)
        assertNull(cached.get(chatId.value))
    }

    @Test
    fun mlsPhotoRemovalSendsAnAuthenticatedEventInsteadOfAStorageOrLegacyPhotoRpc() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "alice-phone-01", "test-group")
        val transport = FakeMlsApplicationRemote(userId, "test-group").apply { senderWasGroupAdmin = true }
        val checked: suspend (String, String) -> Boolean = { _, _ -> true }
        val sender = MlsApplicationMessages(native, transport,
            MlsApplicationDelivery(native, transport, owner, checked), owner, backgroundScope, checked)
        val remote = GroupPages(listOf(groupRow(0, "Untrusted server title").copy(
            conversationId = chatId.value, currentUserRole = "admin",
            groupPhotoPath = "relay/old-photo.jpg",
        )))
        val repo = repository(nativeGroups = native, groupRemote = remote, mlsMessages = sender)
        assertEquals(AppResult.Success(Unit), repo.removeGroupPhoto(chatId))
        assertEquals(1, transport.sent.size)
        val event = (native.history(userId, chatId.value, null, 10).single()
            .toMessage(chatId.value).content as MessageContent.System).event
        assertEquals(GroupMembershipEvent.Kind.PhotoChanged, event.kind)
        assertNull(event.newPhoto)
        assertNull(cached.get(chatId.value)?.groupPhotoPath, "MLS photo bytes/path cannot enter Room")
    }

    @Test
    fun unverifiedDevicesCannotRemoveAnMlsGroupPhotoOrTriggerLegacyRemoval() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "alice-phone-01", "test-group")
        val transport = FakeMlsApplicationRemote(userId, "test-group").apply { senderWasGroupAdmin = true }
        val neverVerified: suspend (String, String) -> Boolean = { _, _ -> false }
        val sender = MlsApplicationMessages(native, transport,
            MlsApplicationDelivery(native, transport, owner, neverVerified), owner, backgroundScope, neverVerified)
        val remote = GroupPages(listOf(groupRow(0, "Untrusted server title")
            .copy(conversationId = chatId.value, currentUserRole = "admin")))
        assertEquals(AppResult.Failure(GroupError.VerificationRequired), repository(
            nativeGroups = native, groupRemote = remote, mlsMessages = sender,
        ).removeGroupPhoto(chatId))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), transport.sent)
    }

    @Test
    fun nonAdministratorCannotPrepareAnMlsGroupRename() = runTest {
        routingRemote.protectedConversations += chatId.value
        val native = FakeMlsApplicationStore(userId, "alice-phone-01", "test-group")
        val transport = FakeMlsApplicationRemote(userId, "test-group")
        val checked: suspend (String, String) -> Boolean = { _, _ -> true }
        val sender = MlsApplicationMessages(native, transport,
            MlsApplicationDelivery(native, transport, owner, checked), owner, backgroundScope, checked)
        val remote = GroupPages(listOf(groupRow(0, "Untrusted title")
            .copy(conversationId = chatId.value, currentUserRole = "member")))
        assertEquals(AppResult.Failure(GroupError.PermissionDenied),
            repository(nativeGroups = native, groupRemote = remote,
                mlsMessages = sender).renameGroup(chatId, "Private plans"))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), transport.sent)
    }

    @Test
    fun titleSearchScansUnfilteredPagesBeyondStoredGroupsWithoutSendingTheTerm() = runTest {
        val indexes = setOf(1, 51, 100)
        val remote = GroupPages(List(120) { index -> groupRow(index,
            if (index in indexes) "Private family plans" else "Public group") })
        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository(groupRemote = remote).searchGroups("private family", null),
        ).data
        assertEquals(indexes.sorted().map(::groupId), page.items.map { it.id.value })
        assertEquals(false, page.hasMore)
        assertNull(page.nextCursor)
        assertEquals(3, remote.requests.size) // The match on the third server page was found.
        assertEquals(listOf(null, groupId(49), groupId(99)), remote.requests.map { it?.id })
    }

    @Test
    fun localTitleSearchUsesLastMatchCursorAcrossResultPages() = runTest {
        val remote = GroupPages(List(110) { groupRow(it, "Private title") })
        val repo = repository(groupRemote = remote)
        val first = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", null),
        ).data
        assertEquals(50, first.items.size)
        assertEquals(true, first.hasMore)
        val cursor1 = first.nextCursor!!
        assertEquals(groupId(49), cursor1.id.value)
        val second = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", cursor1),
        ).data
        assertEquals(50, second.items.size)
        assertEquals(true, second.hasMore)
        val cursor2 = second.nextCursor!!
        assertEquals(groupId(99), cursor2.id.value)
        val last = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", cursor2),
        ).data
        assertEquals((100..109).map(::groupId), last.items.map { it.id.value })
        assertEquals(false, last.hasMore)
    }

    @Test
    fun groupSearchFoldsTurkishCaseBeforeLocalMatching() = runTest {
        val remote = GroupPages(listOf(groupRow(0, "İstanbul family")))
        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository(groupRemote = remote).searchGroups("istanbul", null),
        ).data
        assertEquals(listOf(groupId(0)), page.items.map { it.id.value })
    }

    @Test
    fun missingPreviewHostCannotDisplayOrSearchServerSuppliedMlsGroupMetadata() = runTest {
        val id = groupId(0)
        routingRemote.protectedConversations += id
        val untrusted = groupRow(0, "Private server title").copy(
            lastMessageId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            lastMessageSenderId = userId, lastMessageKind = "Text",
            lastMessageBody = "Untrusted server body", lastMessageCreatedAt = Instant.fromEpochSeconds(1_800_000_001L),
            groupPhotoPath = "group/private-server-photo.jpg",
        )
        val repo = repository(groupRemote = GroupPages(listOf(untrusted)))
        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repo.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertNull(page.items.single().title)
        assertNull(page.items.single().groupPhotoPath)
        assertNull(page.items.single().lastMessage)
        assertNull(cached.get(id)?.title, "an MLS title must not enter Room even briefly")
        assertNull(cached.get(id)?.groupPhotoPath)
        assertNull(cached.get(id)?.lastMessageText)
        assertNull(cached.get(id)?.lastMessageId)
        val search = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private server", null),
        ).data
        assertEquals(emptyList(), search.items)
    }

    @Test
    fun anExplicitLegacyGroupWithoutALocalMlsTreeStillKeepsItsHistoricalTitle() = runTest {
        val id = groupId(1)
        val repo = repository(groupRemote = GroupPages(listOf(groupRow(1, "Historical legacy name"))))
        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repo.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertEquals("Historical legacy name", page.items.single().title)
        assertEquals("Historical legacy name", cached.get(id)?.title)
    }

    @Test
    fun localMlsGroupStillHidesMetadataWhenServerFalselyReportsLegacyAndPreviewHostIsMissing() = runTest {
        val id = groupId(0)
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        native.groupConversations = setOf(id)
        val repo = repository(nativeGroups = native,
            groupRemote = GroupPages(listOf(groupRow(0, "Untrusted server title"))))
        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repo.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertNull(page.items.single().title)
        assertNull(cached.get(id)?.title, "a locally protected group outranks false legacy routing")
        native.localGroupError = true
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("untrusted", null),
        ).data.items)
    }

    @Test
    fun searchMatchesOnlyTheNativeOpenedGroupTitleWithoutPersistingIt() = runTest {
        val id = groupId(0)
        routingRemote.protectedConversations += id
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        native.groupConversations = setOf(id)
        val row = FakeMlsApplicationRemote(userId, "test-group").row(
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
            id, userId,
        ).copy(senderWasGroupAdmin = true)
        native.incomingContent[row.id] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", "Private plans"),
        ), SealedContent.Context(id, row.clientId))
        native.stage(userId, row)
        native.complete(userId, row)
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            cached::get, FakeMetadataDao(), owner, backgroundScope)
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), network,
            MlsRoutingGate(routingRemote, owner))
        val repo = repository(native, opener, GroupPages(listOf(groupRow(0, "Forged public title"))))
        val matches = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", null)).data.items
        assertEquals(listOf("Private plans"), matches.map { it.title })
        assertNull(cached.get(id)?.title)
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("forged", null)).data.items)
    }

    @Test
    fun searchNeverMatchesAServerSuppliedTitleForAMlsGroup() = runTest {
        val remote = GroupPages(listOf(
            groupRow(0, "Private server-supplied MLS name"),
            groupRow(1, "Private legacy name"),
        ))
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        native.groupConversations = setOf(groupId(0))
        routingRemote.protectedConversations += groupId(0)
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            cached::get, FakeMetadataDao(), owner, backgroundScope)
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), network,
            MlsRoutingGate(routingRemote, owner))
        val result = repository(native, opener, remote).searchGroups("private", null)
        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(result).data
        assertEquals(listOf(groupId(1)), page.items.map { it.id.value })
    }

    @Test
    fun offlineGroupSearchUsesOnlyTheNativeTitleIndexAndNeverRoomOrRelayTitles() = runTest {
        val id = groupId(0)
        cached.store(id, activityMicros = 1_800_000_000_000_000L, kind = "group")
        cached.upsert(listOf(cached.get(id)!!.copy(title = "forged Room title")))
        network.isOnline.value = false
        routingRemote.failure = IllegalStateException("offline")
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        native.groupConversations = setOf(id)
        val titleId = addNativeTitle(native, id, 0, "Private offline plans")
        val remote = GroupPages(emptyList())
        val repo = repository(native, nativeOpener(native), remote)
        val opened = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", null),
        ).data
        assertEquals(listOf(id), opened.items.map { it.id.value })
        assertEquals("Private offline plans", opened.items.single().title)
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("forged", null),
        ).data.items)
        native.hideForMe(userId, id, listOf(titleId))
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", null),
        ).data.items)
        assertEquals("forged Room title", cached.get(id)?.title,
            "Opening native titles must not persist plaintext back to Room")
        assertEquals(emptyList(), remote.requests)
        assertEquals(emptyList(), routingRemote.checked)
    }

    @Test
    fun offlineGroupSearchPagesByLastOpenedMatchWithoutAListRequest() = runTest {
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        val ids = (0..51).map(::groupId)
        native.groupConversations = ids.toSet()
        for ((index, id) in ids.withIndex()) {
            cached.store(id, activityMicros = 1_800_000_000_000_000L - index, kind = "group")
            addNativeTitle(native, id, index, "Private title $index")
        }
        network.isOnline.value = false
        routingRemote.failure = IllegalStateException("offline")
        val remote = GroupPages(emptyList())
        val repo = repository(native, nativeOpener(native), remote)
        val first = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", null),
        ).data
        assertEquals(ids.take(50), first.items.map { it.id.value })
        assertEquals(groupId(49), first.nextCursor?.id?.value)
        val second = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchGroups("private", first.nextCursor),
        ).data
        assertEquals(ids.drop(50), second.items.map { it.id.value })
        assertEquals(false, second.hasMore)
        assertEquals(emptyList(), remote.requests)
    }

    @Test
    fun offlineGroupSearchDropsAStaleOwnerAfterTheLocalSnapshot() = runTest {
        network.isOnline.value = false
        cached.store(groupId(0), activityMicros = 1_000, kind = "group")
        cached.afterSearchSnapshot = { owner.userId.value = "other-user" }
        assertFailsWith<CancellationException> { repository().searchGroups("private", null) }
    }

    @Test
    fun ownerSwitchDuringUnfilteredSearchCannotPublishThePreviousAccountsGroup() = runTest {
        val remote = GroupPages(listOf(groupRow(0, "Private group")))
        remote.afterFetch = { owner.userId.value = "99999999-9999-9999-9999-999999999999" }
        assertFailsWith<CancellationException> { repository(groupRemote = remote).searchGroups("private", null) }
    }

    private suspend fun addNativeTitle(
        native: FakeMlsApplicationStore, conversationId: String, index: Int, title: String,
    ): String {
        val suffix = index.toString().padStart(12, '0')
        val row = FakeMlsApplicationRemote(userId, "test-group").row(
            "aaaaaaaa-aaaa-aaaa-aaaa-$suffix", "bbbbbbbb-bbbb-bbbb-bbbb-$suffix",
            conversationId, userId, senderWasGroupAdmin = true,
        )
        native.incomingContent[row.id] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", title),
        ), SealedContent.Context(conversationId, row.clientId))
        native.stage(userId, row)
        native.complete(userId, row)
        return row.id
    }

    private fun TestScope.nativeOpener(native: FakeMlsApplicationStore): MlsNativePreviewOpener {
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            cached::get, FakeMetadataDao(), owner, backgroundScope)
        return MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), network,
            MlsRoutingGate(routingRemote, owner))
    }

    private fun groupId(index: Int): String = "00000000-0000-0000-0000-${index.toString().padStart(12, '0')}"

    private fun groupRow(index: Int, title: String): ConversationPreviewDto = ConversationPreviewDto(
        conversationId = groupId(index),
        createdAt = Instant.fromEpochSeconds(1_800_000_000L - index),
        conversationKind = "group",
        conversationTitle = title,
    )

    private class GroupPages(var rows: List<ConversationPreviewDto>) : GroupRemoteDataSource by NoGroupRemote() {
        val requests = mutableListOf<ConversationCursorDto?>()
        var afterFetch: (() -> Unit)? = null

        override suspend fun fetchGroup(conversationId: String): ConversationPreviewDto? =
            rows.singleOrNull { it.conversationId == conversationId }

        override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> {
            requests += before
            val start = if (before == null) 0 else rows.indexOfFirst {
                it.conversationId == before.id && it.createdAt == before.lastActivityAt
            }.let { index ->
                check(index >= 0) { "Unexpected group cursor" }
                index + 1
            }
            return rows.drop(start).take(limit).also { afterFetch?.invoke() }
        }
    }
}
