@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveArchivedUnreadCountUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationPinnedUseCase
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * The Archive pill as a list of its own (ADR 0033): choosing it changes which list feeds the rows,
 * and it must not carry the previous list's footer — a failed "more" of the chat list is not news
 * about the Archive — nor leave the previous list's matches on screen while a term is live.
 *
 * Also the confirmation: archiving is meant to feel reversible, so the screen hears that it
 * happened (and can offer the way back) instead of watching a row silently leave.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    private val chat = ConversationPreview(
        id = ConversationId(CHAT),
        peer = jane,
        lastActivityAt = NOW,
    )

    private val archivedChat = ConversationPreview(
        id = ConversationId(ARCHIVED),
        peer = john,
        lastActivityAt = NOW,
        archivedAt = NOW,
    )

    private val repository = FakeConversationRepository(
        rows = mutableMapOf(
            ConversationList.Chats to listOf(chat),
            ConversationList.Archive to listOf(archivedChat),
        ),
    )
    private val connectivity = FakeConnectivityRepository()
    private val presence = FakePresenceRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        conversationRepository: ConversationRepository = repository,
        connection: ConnectivityRepository = connectivity,
    ): ConversationsViewModel = ConversationsViewModel(
        observeConversations = ObserveConversationsUseCase(conversationRepository),
        observeOnlineUsers = ObserveOnlineUsersUseCase(presence),
        observeConnectivity = ObserveConnectivityUseCase(connection),
        loadMoreConversations = LoadMoreConversationsUseCase(conversationRepository),
        searchConversations = SearchConversationsUseCase(conversationRepository),
        deleteConversation = DeleteConversationUseCase(conversationRepository),
        setConversationPinned = SetConversationPinnedUseCase(conversationRepository),
        setConversationArchived = SetConversationArchivedUseCase(conversationRepository),
        observeArchivedUnreadCount = ObserveArchivedUnreadCountUseCase(conversationRepository),
        clock = object : Clock {
            override fun now(): Instant = NOW
        },
    )

    @Test
    fun deletingThenExplicitlyReopeningTheSameIdShowsItWithoutRestartingTheScreen() = runTest(dispatcher) {
        val viewModel = viewModel()
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })

        viewModel.onAction(ConversationsAction.RequestDeletion(CHAT, "Jane"))
        viewModel.onAction(ConversationsAction.ConfirmDeletion)
        advanceUntilIdle()
        assertTrue(states.last().conversations.isEmpty())

        repository.reopen(chat)
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id },
            "an explicitly reopened direct uses the old ID and must not inherit a UI tombstone")

        val subscriptions = repository.observedLists.size
        viewModel.onAction(ConversationsAction.Resumed)
        advanceUntilIdle()
        assertEquals(listOf(ConversationList.Chats, ConversationList.Archive),
            repository.observedLists.drop(subscriptions),
            "returning to the tab revalidates both lists even when its filter is unchanged")
    }

    @Test
    fun theArchivePillShowsTheArchivedChatsInsteadOfTheChatList() = runTest(dispatcher) {
        val viewModel = viewModel()
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()

        assertEquals(ConversationList.Archive, repository.observedLists.last())
        assertEquals(listOf(ARCHIVED), states.last().conversations.map { it.id })
        assertTrue(states.last().isArchiveSelected)
        // An empty Archive is a list that is empty, not a narrowed chat list.
        assertEquals(false, states.last().isFiltering)
    }

    @Test
    fun emptyArchiveToLoadedChatsNeverFlashesAFalseEmptyStateOrRestartsThePagers() = runTest(dispatcher) {
        val source = FakeConversationRepository(mutableMapOf(
            ConversationList.Chats to listOf(chat), ConversationList.Archive to emptyList(),
        ))
        val viewModel = viewModel(source)
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(2, source.observedLists.size)
        assertEquals(setOf(ConversationList.Chats, ConversationList.Archive), source.observedLists.toSet())
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })

        val beforeArchive = states.size
        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()
        val archived = states.drop(beforeArchive).filter { it.isArchiveSelected }
        assertTrue(archived.isNotEmpty())
        assertTrue(archived.all { it.conversations.isEmpty() && it.isListLoaded && !it.isLoading })

        val beforeChats = states.size
        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.All))
        advanceUntilIdle()
        val chats = states.drop(beforeChats).filter { it.filter == ConversationListFilter.All }
        assertTrue(chats.isNotEmpty())
        assertTrue(chats.all { it.conversations.map { item -> item.id } == listOf(CHAT) &&
            it.isListLoaded && !it.isLoading }, "Returning to All must not show No chats yet")
        assertEquals(2, source.observedLists.size, "Pill changes must not restart either pager")
    }

    @Test
    fun emptyChatsToLoadedArchiveNeverFlashesTheChatsStateInArchive() = runTest(dispatcher) {
        val source = FakeConversationRepository(mutableMapOf(
            ConversationList.Chats to emptyList(), ConversationList.Archive to listOf(archivedChat),
        ))
        val viewModel = viewModel(source)
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(2, source.observedLists.size)
        assertTrue(states.last().conversations.isEmpty())

        val beforeArchive = states.size
        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()
        val archived = states.drop(beforeArchive).filter { it.isArchiveSelected }
        assertTrue(archived.isNotEmpty())
        assertTrue(archived.all { it.conversations.map { item -> item.id } == listOf(ARCHIVED) &&
            it.isListLoaded && !it.isLoading }, "The Archive must not briefly say No archived chats")

        val beforeChats = states.size
        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.All))
        advanceUntilIdle()
        val chats = states.drop(beforeChats).filter { it.filter == ConversationListFilter.All }
        assertTrue(chats.isNotEmpty())
        assertTrue(chats.all { it.conversations.isEmpty() && it.isListLoaded && !it.isLoading })
        assertEquals(2, source.observedLists.size)
    }

    @Test
    fun inactiveListKeepsReceivingChangesWithoutARefreshOnSelection() = runTest(dispatcher) {
        val source = FakeConversationRepository(mutableMapOf(
            ConversationList.Chats to listOf(chat), ConversationList.Archive to emptyList(),
        ))
        val viewModel = viewModel(source)
        val states = recordStates(viewModel)
        advanceUntilIdle()
        source.replace(ConversationList.Archive, listOf(archivedChat))
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()
        assertEquals(listOf(ARCHIVED), states.last().conversations.map { it.id })
        source.replace(ConversationList.Chats, listOf(chat, chat.copy(id = ConversationId("second-chat"))))
        advanceUntilIdle()
        assertEquals(listOf(ARCHIVED), states.last().conversations.map { it.id })

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.All))
        advanceUntilIdle()
        assertEquals(listOf(CHAT, "second-chat"), states.last().conversations.map { it.id })
        assertEquals(2, source.observedLists.size)
    }

    @Test
    fun slowArchiveSnapshotDoesNotDelayChatsOrPretendOfflineArchiveIsEmpty() = runTest(dispatcher) {
        val source = FakeConversationRepository(mutableMapOf(
            ConversationList.Chats to listOf(chat), ConversationList.Archive to listOf(archivedChat),
        )).apply { archiveGate = CompletableDeferred() }
        val viewModel = viewModel(source, FakeConnectivityRepository(isOnline = false))
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })
        assertFalse(states.last().isLoading)
        assertEquals(2, source.observedLists.size)

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()
        assertTrue(states.last().isArchiveSelected)
        assertTrue(states.last().isLoading, "A pending local page is not an empty Archive, even offline")
        assertFalse(states.last().isListLoaded)
        source.archiveGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(ARCHIVED), states.last().conversations.map { it.id })
        assertFalse(states.last().isLoading)
        assertEquals(2, source.observedLists.size)
    }

    @Test
    fun slowChatsSnapshotDoesNotDelayArchiveOrInventAnEmptyAllList() = runTest(dispatcher) {
        val source = FakeConversationRepository(mutableMapOf(
            ConversationList.Chats to listOf(chat), ConversationList.Archive to listOf(archivedChat),
        )).apply { chatGate = CompletableDeferred() }
        val viewModel = viewModel(source)
        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        val states = recordStates(viewModel)
        advanceUntilIdle()
        assertEquals(listOf(ARCHIVED), states.last().conversations.map { it.id })
        assertFalse(states.last().isLoading)

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.All))
        advanceUntilIdle()
        assertTrue(states.last().isLoading)
        assertFalse(states.last().isListLoaded)
        source.chatGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(CHAT), states.last().conversations.map { it.id })
        assertFalse(states.last().isLoading)
        assertEquals(2, source.observedLists.size)
    }

    @Test
    fun aFailedLoadOfTheChatListDoesNotBecomeTheArchivesFooter() = runTest(dispatcher) {
        val viewModel = viewModel()
        val states = recordStates(viewModel)
        advanceUntilIdle()
        repository.loadMoreResult = AppResult.Failure(ConversationError.Network)

        viewModel.onAction(ConversationsAction.LoadMore)
        advanceUntilIdle()
        assertEquals(LoadMoreStatus.Failed, states.last().loadMoreStatus)

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()

        // The footer of the list that was left is not news about the list that was entered.
        assertEquals(LoadMoreStatus.Idle, states.last().loadMoreStatus)
        assertEquals(listOf(ConversationList.Chats, ConversationList.Archive), repository.observedLists)
    }

    @Test
    fun aTermIsAskedAgainInsideTheListThatIsNowOnScreen() = runTest(dispatcher) {
        val viewModel = viewModel()
        recordStates(viewModel)
        advanceUntilIdle()

        viewModel.onAction(ConversationsAction.SearchQueryChanged(QUERY))
        advanceUntilIdle()
        assertEquals(QUERY to ConversationList.Chats, repository.searches.last())

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Archived))
        advanceUntilIdle()

        // Cleared first (a blank term is not asked of the server at all), so the previous list's
        // matches never linger, then asked again inside the Archive.
        assertEquals(listOf(QUERY to ConversationList.Chats, QUERY to ConversationList.Archive), repository.searches)
    }

    @Test
    fun choosingAnotherPillOfTheSameListKeepsTheFooterItHas() = runTest(dispatcher) {
        val viewModel = viewModel()
        val states = recordStates(viewModel)
        advanceUntilIdle()
        repository.loadMoreResult = AppResult.Failure(ConversationError.Network)

        viewModel.onAction(ConversationsAction.LoadMore)
        advanceUntilIdle()

        viewModel.onAction(ConversationsAction.SelectFilter(ConversationListFilter.Unread))
        advanceUntilIdle()

        // Unread is a narrowing of the same list: no new pager, and its failure is still the
        // failure of the list on screen.
        assertEquals(LoadMoreStatus.Failed, states.last().loadMoreStatus)
        assertEquals(ConversationList.Chats, repository.observedLists.last())
    }

    @Test
    fun archivingIsConfirmedSoItCanBeUndone() = runTest(dispatcher) {
        val viewModel = viewModel()
        val effects = mutableListOf<ConversationsEffect>()
        recordStates(viewModel)
        backgroundScope.launch(dispatcher) { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(ConversationsAction.SetArchived(CHAT, archived = true))
        advanceUntilIdle()

        assertEquals(listOf(ConversationsEffect.ConversationArchived(CHAT, archived = true)), effects)
        assertEquals(listOf(CHAT to true), repository.archiveCalls)
    }

    @Test
    fun aRefusedArchiveIsReportedInsteadOfSweetened() = runTest(dispatcher) {
        val viewModel = viewModel()
        val effects = mutableListOf<ConversationsEffect>()
        recordStates(viewModel)
        backgroundScope.launch(dispatcher) { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()
        repository.archiveResult = AppResult.Failure(ConversationError.Network)

        viewModel.onAction(ConversationsAction.SetArchived(CHAT, archived = true))
        advanceUntilIdle()

        assertEquals(listOf(ConversationsEffect.ShowArchiveError(ConversationError.Network)), effects)
    }

    /** Collects the state for the whole test, the way the screen does while it is visible. */
    private fun TestScope.recordStates(
        viewModel: ConversationsViewModel,
    ): List<ConversationsUiState> {
        val states = mutableListOf<ConversationsUiState>()
        backgroundScope.launch(dispatcher) { viewModel.state.collect { states += it } }
        return states
    }

    private companion object {
        const val CHAT = "chat-id"
        const val ARCHIVED = "archived-id"
        const val QUERY = "jane"
        val NOW: Instant = Instant.parse("2026-10-28T10:00:00Z")
        val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane")
        val john = UserProfile(id = UserId("john"), username = "john", displayName = "John")
    }
}

/** The chat lists of a test, one per list, plus what was asked of them. */
private class FakeConversationRepository(
    private val rows: MutableMap<ConversationList, List<ConversationPreview>>,
) : ConversationRepository {

    val observedLists = mutableListOf<ConversationList>()
    val searches = mutableListOf<Pair<String, ConversationList>>()
    val archiveCalls = mutableListOf<Pair<String, Boolean>>()
    var loadMoreResult: EmptyResult<ConversationError> = AppResult.Success(Unit)
    var archiveResult: EmptyResult<ConversationError> = AppResult.Success(Unit)
    var chatGate: CompletableDeferred<Unit>? = null
    var archiveGate: CompletableDeferred<Unit>? = null

    override fun observeConversations(list: ConversationList): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> = flow {
        observedLists += list
        if (list == ConversationList.Archive) archiveGate?.await() else chatGate?.await()
        emitAll(
            channel.map { held ->
                AppResult.Success(PagedList(items = held[list].orEmpty(), hasMore = false, isLoaded = true))
            },
        )
    }

    private val channel = MutableStateFlow(rows.toMap())

    fun replace(list: ConversationList, previews: List<ConversationPreview>) {
        channel.value = channel.value.toMutableMap().apply { this[list] = previews }
    }

    override suspend fun loadMoreConversations(list: ConversationList): EmptyResult<ConversationError> = loadMoreResult

    override fun observeArchivedUnreadCount(): Flow<Int> = channel.map { held ->
        held[ConversationList.Archive].orEmpty().sumOf { it.unreadCount }
    }

    override suspend fun searchConversations(
        query: String,
        after: ConversationCursor?,
        list: ConversationList,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> {
        searches += query to list
        return AppResult.Success(SearchPage(emptyList(), nextCursor = null, hasMore = false))
    }

    override suspend fun setConversationArchived(conversationId: ConversationId, archived: Boolean): EmptyResult<ConversationError> {
        archiveCalls += conversationId.value to archived
        return archiveResult
    }

    override suspend fun setConversationPinned(conversationId: ConversationId, pinned: Boolean): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> {
        channel.value = channel.value.mapValues { (_, items) -> items.filterNot { it.id == conversationId } }.toMutableMap()
        return AppResult.Success(Unit)
    }

    fun reopen(preview: ConversationPreview) {
        channel.value = channel.value.toMutableMap().apply {
            this[ConversationList.Chats] = getValue(ConversationList.Chats) + preview
        }
    }

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> =
        AppResult.Success(ConversationId("new"))

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> = flow {
        emit(AppResult.Success(rows.values.flatten().firstOrNull { it.id == id }))
    }
}

private class FakeConnectivityRepository(private val isOnline: Boolean = true) : ConnectivityRepository {
    override fun observeIsOnline(): Flow<Boolean> = flow { emit(isOnline) }
}

private class FakePresenceRepository : PresenceRepository {
    override fun observeOnlineUserIds(): Flow<Set<UserId>> = flow { emit(emptySet()) }
}
