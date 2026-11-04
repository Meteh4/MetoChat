@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.MlsApplicationDelivery
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationRemote
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeMessageRepository
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.FakePendingReadDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.database.entity.ComposerDraftEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.database.entity.PendingReadEntity
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The two lists of the Chats tab and the archive that moves a chat between them (ADR 0033): the
 * stored row follows the user's tap at once, a refusal puts it back, and the lists never show the
 * same chat — the Archive's reconciliation must not touch the chat list's rows, or the other way
 * round.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstConversationRepositoryTest {

    private val conversations = FakeConversationDao()
    private val messages = FakeMessageDao()
    private val drafts = FakeComposerDraftDao()
    private val remote = FakeConversationRemote(rows = { conversations.rows.value.values.toList() })
    private val isOnline = FakeNetworkMonitor(isOnline = true)
    private val pendingReads = FakePendingReadDao()
    private val metadata = FakeMetadataDao()
    private val owner = FakeLocalDataOwner(USER_ID)
    private val readAuth = ReadAuthorization()

    private class ReadAuthorization : MessageRepository by FakeMessageRepository() {
        var mlsMode: Boolean? = false
        var authenticated: Boolean? = true
        var receiveHead: String? = null
        var deliveryOrder = 1L
        val checked = mutableListOf<Pair<ConversationId, MessageId>>()

        override suspend fun isNativeMlsConversation(conversationId: ConversationId): Boolean? = mlsMode

        override suspend fun mlsReadBoundary(conversationId: ConversationId, messageId: MessageId): MlsReadBoundary {
            checked += conversationId to messageId
            return when (authenticated) {
                true -> MlsReadBoundary.Ready(MessageId(receiveHead ?: messageId.value), deliveryOrder)
                false -> MlsReadBoundary.Invalid
                null -> MlsReadBoundary.Unavailable
            }
        }
    }

    private fun e2eeManager() = E2eeKeyManager(
        crypto = CryptoPlatform(),
        deviceKeys = FakeDeviceKeyRemoteDataSource(),
        conversationOf = conversations::get,
        metadata = metadata,
        owner = FakeLocalDataOwner(USER_ID),
        // The repository's own background loops live as long as the app, not as long as a test.
        applicationScope = CoroutineScope(Dispatchers.Unconfined),
    )

    /** A clock that stands still, so the optimistic instants are predictable. */
    private val clock = object : Clock {
        override fun now(): Instant = Instant.parse("2026-10-28T10:00:00Z")
    }

    private fun TestScope.repository(
        e2ee: E2eeKeyManager = e2eeManager(),
        nativePreviews: MlsNativePreviewOpener? = null,
        mlsMessages: MlsApplicationMessages? = null,
        readCommits: MlsReadCommitListener? = null,
        remoteOverride: ConversationRemoteDataSource = remote,
    ): OfflineFirstConversationRepository = OfflineFirstConversationRepository(
        remote = remoteOverride,
        messageRepository = readAuth,
        e2ee = e2ee,
        sealedPreviews = SealedPreviewOpener(
            crypto = CryptoPlatform(),
            e2ee = e2eeManager(),
            owner = FakeLocalDataOwner(USER_ID),
        ),
        groupRemote = NoGroupRemote(),
        conversations = conversations,
        messages = messages,
        outbox = FakeOutboxDao(),
        drafts = drafts,
        pendingReads = pendingReads,
        pagingStates = FakePagingStateDao(),
        transactions = ImmediateTransactions,
        owner = owner,
        network = isOnline,
        clock = clock,
        // The repository's own background loops live as long as the app, not as long as a test.
        applicationScope = backgroundScope,
        nativePreviews = nativePreviews,
        mlsReadCommitListener = readCommits,
        mlsMessages = mlsMessages,
    )

    @Test
    fun aMissedPeerBroadcastIsReconciledWhileTheInboxStaysOpen() = runTest {
        val pages = DirectPages(emptyList())
        val repository = repository(remoteOverride = pages)
        val observed = mutableListOf<PagedList<ConversationPreview>>()
        backgroundScope.launch {
            repository.observeConversations(ConversationList.Chats).collect { result ->
                if (result is AppResult.Success) observed += result.data
            }
        }
        runCurrent()
        assertEquals(1, pages.requests.size)
        assertTrue(observed.last().items.isEmpty())

        pages.rows = listOf(directRow(0, "Server-only preview"))
        // No Realtime event was emitted by the peer: the bounded online read still discovers it.
        advanceTimeBy(OfflineFirstConversationRepository.INBOX_FALLBACK_REFRESH_MILLIS)
        runCurrent()
        assertEquals(2, pages.requests.size)
        assertEquals(listOf(searchChatId(0)), observed.last().items.map { it.id.value })
    }

    @Test
    fun directListUsesAuthenticatedNativeHistoryWithoutPersistingTheOpenedPreview() = runTest {
        isOnline.isOnline.value = false
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 1)
        val original = conversations.get(CHAT)!!
        conversations.upsert(listOf(original.copy(
            lastMessageId = "old-id", lastMessageSenderId = "peer-$CHAT",
            lastMessageKind = "Text", lastMessageText = "untrusted Room body",
            lastMessageSentMicros = 1_000,
        )))
        val native = FakeMlsApplicationStore(USER_ID, "device", "test-group")
        val row = FakeMlsApplicationRemote(USER_ID, "test-group").row(
            "native-message", "native-client", CHAT, "peer-$CHAT",
        )
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("opened locally"), SealedContent.Context(CHAT, row.clientId),
        )
        native.stage(USER_ID, row)
        native.complete(USER_ID, row)
        val opened = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2eeManager(), owner), isOnline,
            MlsRoutingGate(FakeMlsRoutingRemoteDataSource(), owner))
        val list = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository(nativePreviews = opened).observeConversations(ConversationList.Chats)
                .first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertEquals("opened locally", list.items.single().lastMessage?.text)
        assertEquals("native-message", list.items.single().lastMessage?.id?.value)
        assertEquals("untrusted Room body", conversations.get(CHAT)?.lastMessageText)
        assertEquals("old-id", conversations.get(CHAT)?.lastMessageId)
    }

    @Test
    fun nativeWelcomeReopensDirectListAndHeaderWithoutRealtimeOrARoomMessage() = runTest {
        isOnline.isOnline.value = false
        readAuth.mlsMode = true
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 1)
        val native = FakeMlsApplicationStore(USER_ID, "device", "test-group")
            .apply { localGroup = false }
        val relay = FakeMlsApplicationRemote(USER_ID, "test-group")
        val cannotSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val mlsMessages = MlsApplicationMessages(
            native = native, remote = relay,
            delivery = MlsApplicationDelivery(native, relay, owner, cannotSend),
            owner = owner, applicationScope = backgroundScope,
            verifiedForSend = cannotSend, installationId = { "device" },
        )
        val routingRemote = FakeMlsRoutingRemoteDataSource().apply { protectedConversations += CHAT }
        val opened = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2eeManager(), owner), isOnline,
            MlsRoutingGate(routingRemote, owner))
        val repo = repository(nativePreviews = opened, mlsMessages = mlsMessages)
        val list = mutableListOf<PagedList<ConversationPreview>>()
        val header = mutableListOf<ConversationPreview>()
        backgroundScope.launch {
            repo.observeConversations(ConversationList.Chats).collect { result ->
                if (result is AppResult.Success) list += result.data
            }
        }
        backgroundScope.launch {
            repo.observeConversation(ConversationId(CHAT)).collect { result ->
                if (result is AppResult.Success) result.data?.let(header::add)
            }
        }
        runCurrent()
        assertNull(list.last().items.single().lastMessage)
        assertNull(header.last().lastMessage)

        native.localGroup = true
        val row = relay.row("native-message", "native-client", CHAT, "peer-$CHAT")
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("opened after join"), SealedContent.Context(CHAT, row.clientId),
        )
        native.stage(USER_ID, row)
        native.complete(USER_ID, row)
        mlsMessages.nativeGroupJoined(USER_ID, CHAT)
        runCurrent()
        assertEquals("opened after join", list.last().items.single().lastMessage?.text)
        assertEquals("opened after join", header.last().lastMessage?.text)
        assertNull(conversations.get(CHAT)?.lastMessageText,
            "The recipient's plaintext may not enter the Room list cache")
    }

    @Test
    fun missingNativeOpenerNeverCachesOrDisplaysARelayBodyForAnMlsChat() = runTest {
        readAuth.mlsMode = true
        val pages = DirectPages(listOf(directRow(0, "Forged private text", id = CHAT)))
        val repository = repository(remoteOverride = pages)
        val list = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository.observeConversations(ConversationList.Chats)
                .first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertNull(list.items.single().lastMessage)
        assertNull(conversations.get(CHAT)?.lastMessageText)
        assertNull(conversations.get(CHAT)?.lastMessageId)
        val search = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("forged private"),
        ).data
        assertEquals(emptyList(), search.items)
    }

    @Test
    fun unknownRoutingAlsoKeepsARelayBodyOutOfTheDirectInboxCache() = runTest {
        readAuth.mlsMode = null
        val pages = DirectPages(listOf(directRow(0, "Unverified body", id = CHAT)))
        val repository = repository(remoteOverride = pages)
        val list = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository.observeConversations(ConversationList.Chats)
                .first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertNull(list.items.single().lastMessage)
        assertNull(conversations.get(CHAT)?.lastMessageText)
        assertNull(conversations.get(CHAT)?.lastMessageId)
    }

    @Test
    fun privateInboxSearchScansUnfilteredPagesAndKeepsPinnedOrder() = runTest {
        val matching = setOf(0, 51, 100)
        val pages = DirectPages(List(115) { index -> directRow(index,
            if (index in matching) "Private family plans" else "Other chat",
            pinned = index < 2) })
        val result = repository(remoteOverride = pages).searchConversations("PRIVATE", list = ConversationList.Chats)
        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(result).data
        assertEquals(matching.sorted().map(::searchChatId), page.items.map { it.id.value })
        assertEquals(false, page.hasMore)
        assertNull(page.nextCursor)
        assertEquals(3, pages.requests.size)
        assertEquals(listOf(null, searchChatId(49), searchChatId(99)), pages.requests.map { it.first?.id })
    }

    @Test
    fun privateInboxSearchPagesByLastMatchAndScopesArchiveSeparately() = runTest {
        val pages = DirectPages(List(71) { index -> directRow(index, "Private plan",
            pinned = index < 3, archived = index == 70) })
        val repository = repository(remoteOverride = pages)
        val first = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("private", list = ConversationList.Chats),
        ).data
        assertEquals(30, first.items.size)
        assertEquals(searchChatId(29), first.nextCursor?.id?.value)
        val second = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("private", first.nextCursor, ConversationList.Chats),
        ).data
        assertEquals(30, second.items.size)
        assertEquals(searchChatId(59), second.nextCursor?.id?.value)
        val last = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("private", second.nextCursor, ConversationList.Chats),
        ).data
        assertEquals((60..69).map(::searchChatId), last.items.map { it.id.value })
        assertEquals(false, last.hasMore)

        val archived = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("private", list = ConversationList.Archive),
        ).data
        assertEquals(listOf(searchChatId(70)), archived.items.map { it.id.value })
        assertEquals(true, pages.requests.last().second)
    }

    @Test
    fun inboxSearchOnlyMatchesAuthenticatedNativePreviewNotRelayBody() = runTest {
        val pages = DirectPages(listOf(directRow(0, "Forged server-only text", id = CHAT)))
        val native = FakeMlsApplicationStore(USER_ID, "device", "group-id")
        native.groupConversations = setOf(CHAT)
        val row = FakeMlsApplicationRemote(USER_ID, "group-id").row(
            "native-id", "native-client", CHAT, PEER,
        )
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("İstanbul verified plan"), SealedContent.Context(CHAT, row.clientId),
        )
        native.stage(USER_ID, row)
        native.complete(USER_ID, row)
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2eeManager(), owner), isOnline,
            MlsRoutingGate(FakeMlsRoutingRemoteDataSource(), owner))
        val repository = repository(nativePreviews = opener, remoteOverride = pages)
        val opened = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("istanbul"),
        ).data
        assertEquals(listOf(CHAT), opened.items.map { it.id.value })
        assertEquals("İstanbul verified plan", opened.items.single().lastMessage?.text)
        val forged = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repository.searchConversations("server-only"),
        ).data
        assertEquals(emptyList(), forged.items)
    }

    @Test
    fun offlineInboxSearchUsesNativeHistoryNotOldRoomBodyAndMakesNoListRequest() = runTest {
        isOnline.isOnline.value = false
        conversations.store(CHAT, activityMicros = 1_000)
        val original = conversations.get(CHAT)!!
        conversations.upsert(listOf(original.copy(lastMessageId = "forged-row",
            lastMessageSenderId = "peer-$CHAT", lastMessageKind = "Text",
            lastMessageText = "forged Room secret", lastMessageSentMicros = 1_000)))
        val native = FakeMlsApplicationStore(USER_ID, "device", "test-group")
        native.groupConversations = setOf(CHAT)
        val row = FakeMlsApplicationRemote(USER_ID, "test-group").row(
            "opened-row", "opened-client", CHAT, "peer-$CHAT")
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("offline native secret"), SealedContent.Context(CHAT, row.clientId))
        native.stage(USER_ID, row)
        native.complete(USER_ID, row)
        val routing = FakeMlsRoutingRemoteDataSource().apply { failure = IllegalStateException("offline") }
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2eeManager(), owner), isOnline,
            MlsRoutingGate(routing, owner))
        val pages = DirectPages(emptyList())
        val repo = repository(nativePreviews = opener, remoteOverride = pages)
        val opened = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("native secret"),
        ).data
        assertEquals(listOf(CHAT), opened.items.map { it.id.value })
        assertEquals("offline native secret", opened.items.single().lastMessage?.text)
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("forged Room"),
        ).data.items)
        assertEquals(emptyList(), pages.requests)
        assertEquals(emptyList(), routing.checked)
        assertEquals("forged Room secret", conversations.get(CHAT)?.lastMessageText,
            "Opening a preview must not write plaintext to Room")
    }

    @Test
    fun missingNativeOpenerNeverTrustsAStaleRoomMessageOrCallsRoutingOffline() = runTest {
        isOnline.isOnline.value = false
        readAuth.mlsMode = null // No offline routing/cryptographic answer can authorize plaintext.
        conversations.store(CHAT, activityMicros = 1_000)
        conversations.upsert(listOf(conversations.get(CHAT)!!.copy(
            lastMessageId = "stale", lastMessageSenderId = "peer-$CHAT",
            lastMessageKind = "Text", lastMessageText = "stale Room body", lastMessageSentMicros = 1_000,
        )))
        val pages = DirectPages(emptyList())
        val repo = repository(remoteOverride = pages)
        assertEquals(emptyList(), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("stale Room"),
        ).data.items)
        assertEquals(listOf(CHAT), assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("peer_"),
        ).data.items.map { it.id.value })
        assertEquals(emptyList(), pages.requests)
    }

    @Test
    fun offlineInboxSearchPagesByPinnedOrderAndSeparatesArchive() = runTest {
        isOnline.isOnline.value = false
        for (index in 0..70) conversations.store(searchChatId(index),
            activityMicros = 1_800_000_000_000_000L - index,
            pinnedAtMicros = if (index < 2) 1L else null,
            archivedAtMicros = if (index == 70) 1L else null)
        val pages = DirectPages(emptyList())
        val repo = repository(remoteOverride = pages)
        val first = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("peer_"),
        ).data
        assertEquals((0..29).map(::searchChatId), first.items.map { it.id.value })
        assertEquals(searchChatId(29), first.nextCursor?.id?.value)
        val second = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("peer_", first.nextCursor),
        ).data
        assertEquals((30..59).map(::searchChatId), second.items.map { it.id.value })
        val third = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("peer_", second.nextCursor),
        ).data
        assertEquals((60..69).map(::searchChatId), third.items.map { it.id.value })
        assertEquals(false, third.hasMore)
        val archived = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(
            repo.searchConversations("peer_", list = ConversationList.Archive),
        ).data
        assertEquals(listOf(searchChatId(70)), archived.items.map { it.id.value })
        assertEquals(emptyList(), pages.requests)
    }

    @Test
    fun offlineInboxSearchDropsAStaleOwnerAfterTheLocalSnapshot() = runTest {
        conversations.store(CHAT, activityMicros = 1_000)
        isOnline.isOnline.value = false
        conversations.afterSearchSnapshot = { owner.userId.value = "other-user" }
        assertFailsWith<CancellationException> { repository().searchConversations("peer_") }
    }

    @Test
    fun privateInboxSearchStopsOnAccountChangeWithoutPublishingOldRows() = runTest {
        val pages = DirectPages(listOf(directRow(0, "Private plan")))
        pages.afterFetch = { owner.userId.value = "other-user" }
        assertFailsWith<CancellationException> {
            repository(remoteOverride = pages).searchConversations("private")
        }
    }

    private fun searchChatId(index: Int): String = "00000000-0000-0000-0000-${index.toString().padStart(12, '0')}"

    private fun directRow(
        index: Int, body: String, pinned: Boolean = false, archived: Boolean = false,
        id: String = searchChatId(index),
    ): ConversationPreviewDto {
        val at = Instant.fromEpochSeconds(1_800_000_000L - index)
        return ConversationPreviewDto(
            conversationId = id, createdAt = at, lastMessageAt = at,
            peerId = PEER, peerUsername = "peer_$index", lastMessageId = "message_$index",
            lastMessageSenderId = PEER, lastMessageKind = "text", lastMessageBody = body,
            lastMessageCreatedAt = at,
            pinnedAt = if (pinned) at else null,
            archivedAt = if (archived) at else null,
        )
    }

    /** The fake accepts only exact list cursors, and has no term-bearing search method. */
    private class DirectPages(var rows: List<ConversationPreviewDto>) :
        ConversationRemoteDataSource by FakeConversationRemote() {
        val requests = mutableListOf<Pair<ConversationCursorDto?, Boolean>>()
        var afterFetch: (() -> Unit)? = null
        var fetchGate: CompletableDeferred<Unit>? = null

        override suspend fun deleteConversation(conversationId: String) {
            rows = rows.filterNot { it.conversationId == conversationId }
        }

        override suspend fun fetchMyConversations(
            before: ConversationCursorDto?, limit: Int, archived: Boolean,
        ): List<ConversationPreviewDto> {
            requests += before to archived
            val ordered = rows.filter { (it.archivedAt != null) == archived }
                .sortedWith(compareByDescending<ConversationPreviewDto> { it.pinnedAt != null }
                    .thenByDescending { it.lastMessageAt ?: it.createdAt }
                    .thenByDescending { it.conversationId })
            val start = if (before == null) 0 else ordered.indexOfFirst {
                it.conversationId == before.id && (it.lastMessageAt ?: it.createdAt) == before.lastActivityAt &&
                    (it.pinnedAt != null) == before.pinned
            }.let { index ->
                check(index >= 0) { "Unexpected chat cursor" }
                index + 1
            }
            val page = ordered.drop(start).take(limit).also { afterFetch?.invoke() }
            fetchGate?.await()
            return page
        }
    }

    /** No native MLS store may ever create a legacy direct chat, even as an intermediate ID. */
    @Test
    fun noNativeStoreRefusesBeforeCreatingAnyConversationOrWritingDesignation() = runTest {
        val result = repository().createDirectConversation(UserId(PEER))

        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable), result)
        assertEquals(emptyList(), remote.createDirectCalls)
        assertNull(metadata.rows.value[E2eeKeyManager.DESIGNATED_PREFIX + remote.createdConversationId])
    }

    @Test
    fun offlineHintCannotHideMissingMlsProviderOrAllowLegacyCreation() = runTest {
        isOnline.isOnline.value = false
        val result = repository().createDirectConversation(UserId(PEER))

        // Connectivity polling is only a hint. Without native MLS the real request still
        // fails closed locally, never creating a legacy conversation or claiming no internet.
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable), result)
        assertEquals(emptyList(), remote.createDirectCalls)
    }

    @Test
    fun deletionReconcilesAFirstPageThatWasFetchedBeforeTheServerHide() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        val oldPage = directRow(0, "Old server snapshot", id = CHAT)
        val pages = DirectPages(listOf(oldPage))
        val heldFetch = CompletableDeferred<Unit>()
        pages.fetchGate = heldFetch
        val repository = repository(remoteOverride = pages)
        backgroundScope.launch { repository.observeConversations(ConversationList.Chats).collect { } }
        runCurrent()
        assertEquals(1, pages.requests.size, "a stale read began before deletion")

        val deletion = async { repository.deleteConversation(ConversationId(CHAT)) }
        runCurrent()
        assertNull(conversations.get(CHAT), "the local row is removed without waiting for that old read")
        pages.fetchGate = null
        heldFetch.complete(Unit)
        runCurrent()
        assertEquals(AppResult.Success(Unit), deletion.await())
        assertNull(conversations.get(CHAT), "a final locked refresh removes the stale read's row")
        assertTrue(pages.requests.size >= 3, "the Chats and Archive pages were both reconciled")
    }

    @Test
    fun deletingAChatForgetsItsComposerDraft() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        drafts.upsert(
            ComposerDraftEntity(
                conversationId = CHAT,
                text = "Half a thought",
                replyJson = null,
                updatedAtMicros = 5_000,
            ),
        )
        val repository = repository()

        val result = repository.deleteConversation(ConversationId(CHAT))

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT), remote.deleteCalls)
        assertNull(drafts.get(CHAT))
    }

    @Test
    fun anArchivedChatLeavesTheChatListAndAppearsInTheArchive() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to true), remote.archiveCalls)
        assertTrue((conversations.archivedAt(CHAT) ?: 0) > 0)
        assertEquals(emptyList(), conversations.observeFirstPinned(KIND, LIMIT).first())
        assertEquals(listOf(CHAT), conversations.observeFirstArchived(KIND, LIMIT).first().map { it.id })
    }

    @Test
    fun aRefusedArchivePutsTheStoredRowBackInTheChatList() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        remote.failArchiveWith = IllegalStateException("the server said no")
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertIs<AppResult.Failure<ConversationError>>(result)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    @Test
    fun offlineAnArchiveIsRefusedWithoutTouchingAnything() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        isOnline.isOnline.value = false
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertEquals(AppResult.Failure(ConversationError.Network), result)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(emptyList(), remote.archiveCalls)
    }

    @Test
    fun unarchivingBringsTheChatBackToItsOwnListAndKeepsThePin() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, pinnedAtMicros = 42, archivedAtMicros = 99)
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = false)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to false), remote.archiveCalls)
        assertNull(conversations.archivedAt(CHAT))
        // The pin is a separate per-participant state: archiving and unarchiving leave it alone.
        assertEquals(42L, conversations.pinnedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    @Test
    fun theArchiveCountsOnlyItsOwnUnreadMessages() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 2)
        conversations.store(id = ARCHIVED, activityMicros = 2_000, unreadCount = 3, archivedAtMicros = 5)
        val repository = repository()

        assertEquals(3, repository.observeArchivedUnreadCount().first())
    }

    @Test
    fun pinningRefreshesTheChatListAndNeverMovesTheChat() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        val repository = repository()

        val result = repository.setConversationPinned(ConversationId(CHAT), pinned = true)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to true), remote.pinCalls)
        assertTrue((conversations.pinnedAt(CHAT) ?: 0) > 0)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    private suspend fun legacyMessage(id: String = "legacy-message", chat: String = CHAT) {
        messages.upsert(listOf(MessageEntity(
            id = id, conversationId = chat, senderId = PEER, clientId = "legacy-client",
            sentAtMicros = 1_000, contentJson = "{}",
        )))
    }

    @Test
    fun legacyReadsRequireARoomMessageInThatConversationEvenWhenRoutingSaysLegacy() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 2)
        val repository = repository()
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            repository.markAsRead(ConversationId(CHAT), MessageId("unopened-mls-id")))
        legacyMessage(id = "foreign-chat-id", chat = ARCHIVED)
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            repository.markAsRead(ConversationId(CHAT), MessageId("foreign-chat-id")))
        assertEquals(2, conversations.get(CHAT)?.unreadCount)
        assertTrue(remote.readCalls.isEmpty())

        legacyMessage()
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("legacy-message")))
        runCurrent()
        assertEquals(listOf(CHAT to "legacy-message"), remote.readCalls)
        assertTrue(pendingReads.rows.value.isEmpty())
    }

    @Test
    fun queuedMlsReadCannotBeSentAsLegacyAfterALostNativeGroupAndRouteDowngrade() = runTest {
        isOnline.isOnline.value = false
        readAuth.mlsMode = true
        val repository = repository()
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("native-only-id")))
        readAuth.mlsMode = false
        isOnline.isOnline.value = true
        runCurrent()
        assertTrue(remote.readCalls.isEmpty())
        assertTrue(pendingReads.rows.value.isEmpty(), "Without a legacy row, the queued MLS ID is unsafe")
    }

    @Test
    fun mlsReadRequiresAnOpenedNativeMessageBeforeClearingUnreadOrQueueingAnId() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 3)
        readAuth.mlsMode = true
        readAuth.authenticated = false
        val repository = repository()

        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            repository.markAsRead(ConversationId(CHAT), MessageId("unopened-wire")))
        assertEquals(3, conversations.get(CHAT)?.unreadCount)
        assertTrue(pendingReads.rows.value.isEmpty())
        assertTrue(remote.readCalls.isEmpty())
        assertEquals(listOf(ConversationId(CHAT) to MessageId("unopened-wire")), readAuth.checked)
    }

    @Test
    fun unknownMlsRouteOrLockedVaultCannotClearUnreadOrSendAnOldReadRpc() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 4)
        val repository = repository()
        readAuth.mlsMode = null
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            repository.markAsRead(ConversationId(CHAT), MessageId("unverified")))
        readAuth.mlsMode = true
        readAuth.authenticated = null
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            repository.markAsRead(ConversationId(CHAT), MessageId("locked")))
        assertEquals(4, conversations.get(CHAT)?.unreadCount)
        assertTrue(pendingReads.rows.value.isEmpty())
        assertTrue(remote.readCalls.isEmpty())
    }

    @Test
    fun authenticatedMlsReadQueuesOfflineAndIsRecheckedBeforeItsServerReceipt() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 5)
        isOnline.isOnline.value = false
        readAuth.mlsMode = true
        readAuth.authenticated = true
        val repository = repository()

        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("opened-wire")))
        assertEquals(0, conversations.get(CHAT)?.unreadCount)
        assertEquals(PendingReadEntity(CHAT, "opened-wire"), pendingReads.rows.value[CHAT])
        assertTrue(remote.readCalls.isEmpty())
        isOnline.isOnline.value = true
        runCurrent()

        assertEquals(listOf(CHAT to "opened-wire"), remote.readCalls)
        assertTrue(pendingReads.rows.value.isEmpty())
        assertEquals(2, readAuth.checked.size, "The replayed receipt must recheck native history")
    }

    @Test
    fun onlyAnAcceptedMlsReceiptPublishesItsAuthenticatedOrderToTheOs() = runTest {
        val commits = mutableListOf<Triple<String, String, Long>>()
        val listener = MlsReadCommitListener { user, chat, order -> commits += Triple(user, chat, order) }
        readAuth.mlsMode = true
        readAuth.receiveHead = "contiguous-mls-head"
        readAuth.deliveryOrder = 42L
        remote.confirmedReadOrder = 42L
        isOnline.isOnline.value = false
        val repository = repository(readCommits = listener)

        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("opened-message")))
        runCurrent()
        assertTrue(commits.isEmpty(), "A queued read alone cannot suppress a delayed OS alert")
        isOnline.isOnline.value = true
        runCurrent()
        assertEquals(listOf(CHAT to "contiguous-mls-head"), remote.mlsReadCalls)
        assertTrue(remote.legacyReadCalls.isEmpty(), "No MLS read may reach the legacy void RPC")
        assertEquals(listOf(Triple(USER_ID, CHAT, 42L)), commits)

        remote.failReadWith = IllegalStateException("The read was rejected")
        readAuth.deliveryOrder = 43L
        readAuth.receiveHead = "next-mls-head"
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("next-opened")))
        runCurrent()
        assertEquals(listOf(Triple(USER_ID, CHAT, 42L)), commits,
            "A server refusal must never advance the local notification tombstone")
        assertEquals(PendingReadEntity(CHAT, "next-mls-head"), pendingReads.rows.value[CHAT],
            "A missing confirmation RPC should retain the native receipt for later retry")

        remote.failReadWith = null
        remote.confirmedReadOrder = 0L // The void RPC would have returned success for this no-op.
        readAuth.deliveryOrder = 44L
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("prejoin-wire")))
        runCurrent()
        assertEquals(listOf(Triple(USER_ID, CHAT, 42L)), commits,
            "A pre-join or revoked zero confirmation must not suppress an alert")
        remote.confirmedReadOrder = 99L
        readAuth.deliveryOrder = 45L
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("mismatched-order")))
        runCurrent()
        assertEquals(listOf(Triple(USER_ID, CHAT, 42L)), commits,
            "The server's order must match the native-authenticated ID before OS dismissal")

        readAuth.mlsMode = false
        legacyMessage(id = "old-chat-row")
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("old-chat-row")))
        runCurrent()
        assertEquals(listOf(Triple(USER_ID, CHAT, 42L)), commits,
            "A legacy read must not pretend to be an MLS delivery boundary")
    }

    @Test
    fun notificationHookFailureCannotResendAnAlreadyAcceptedRead() = runTest {
        readAuth.mlsMode = true
        val repository = repository(readCommits = MlsReadCommitListener { _, _, _ ->
            error("notification centre unavailable")
        })
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("native-head")))
        runCurrent()
        assertEquals(listOf(CHAT to "native-head"), remote.readCalls)
        assertTrue(pendingReads.rows.value.isEmpty(), "The server-accepted read is not a notification retry")
    }

    @Test
    fun aReadAcceptedWhileTheAccountChangesCannotDismissTheNewOwnersAlert() = runTest {
        val commits = mutableListOf<Triple<String, String, Long>>()
        readAuth.mlsMode = true
        readAuth.deliveryOrder = 9L
        remote.confirmedReadOrder = 9L
        remote.afterRead = { owner.userId.value = "another-owner" }
        val repository = repository(readCommits = MlsReadCommitListener { user, chat, order ->
            commits += Triple(user, chat, order)
        })
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("authenticated")))
        runCurrent()
        assertEquals(listOf(CHAT to "authenticated"), remote.readCalls)
        assertTrue(commits.isEmpty(), "The old owner's in-flight RPC must not update the new owner's OS alerts")
    }

    @Test
    fun mlsReadUsesTheAuthenticatedDeliveryHeadNotTheNewestTimestamp() = runTest {
        isOnline.isOnline.value = false
        readAuth.mlsMode = true
        readAuth.receiveHead = "latest-delivery"
        val repository = repository()
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("latest-timestamp")))
        assertEquals(PendingReadEntity(CHAT, "latest-delivery"), pendingReads.rows.value[CHAT])
        isOnline.isOnline.value = true
        runCurrent()
        assertEquals(listOf(CHAT to "latest-delivery"), remote.readCalls)
        assertEquals(listOf(ConversationId(CHAT) to MessageId("latest-timestamp"),
            ConversationId(CHAT) to MessageId("latest-delivery")), readAuth.checked)
    }

    @Test
    fun anOfflineMlsReadCanAdvanceToANewerAuthenticatedCursorBeforeRetry() = runTest {
        isOnline.isOnline.value = false
        readAuth.mlsMode = true
        readAuth.receiveHead = "first-delivery"
        val repository = repository()
        assertEquals(AppResult.Success(Unit), repository.markAsRead(ConversationId(CHAT), MessageId("visible-message")))
        readAuth.receiveHead = "newer-delivery"
        isOnline.isOnline.value = true
        runCurrent()
        assertEquals(listOf(CHAT to "newer-delivery"), remote.readCalls)
        assertTrue(pendingReads.rows.value.isEmpty())
    }

    @Test
    fun staleOrLockedNativeHistoryCannotBeReplayedAfterRestart() = runTest {
        readAuth.mlsMode = true
        readAuth.authenticated = false
        pendingReads.upsert(PendingReadEntity(CHAT, "stale-wire"))
        repository()
        runCurrent()
        assertTrue(remote.readCalls.isEmpty())
        assertTrue(pendingReads.rows.value.isEmpty(), "A missing authenticated row is not a read boundary")
    }

    @Test
    fun temporarilyUnavailableNativeHistoryKeepsTheReceiptUntilItCanBeVerified() = runTest {
        readAuth.mlsMode = true
        readAuth.authenticated = null
        pendingReads.upsert(PendingReadEntity(CHAT, "opened-wire"))
        repository()
        runCurrent()
        assertTrue(remote.readCalls.isEmpty())
        assertEquals(PendingReadEntity(CHAT, "opened-wire"), pendingReads.rows.value[CHAT])
        readAuth.authenticated = true
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(CHAT to "opened-wire"), remote.readCalls)
        assertTrue(pendingReads.rows.value.isEmpty())
    }

    private companion object {
        const val USER_ID = "user-id"
        const val CHAT = "chat-id"
        const val PEER = "peer-id"
        const val ARCHIVED = "archived-id"
        const val KIND = "direct"
        const val LIMIT = 50
    }
}
