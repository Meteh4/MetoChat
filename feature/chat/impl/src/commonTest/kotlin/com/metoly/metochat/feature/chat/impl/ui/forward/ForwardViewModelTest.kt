@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConnectivityRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ForwardViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val sourceMessageId = MessageId("m1")
    private lateinit var conversations: FakeConversationRepository
    private lateinit var messages: FakeMessageRepository
    private lateinit var connectivity: FakeConnectivityRepository

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        conversations = FakeConversationRepository()
        messages = FakeMessageRepository()
        connectivity = FakeConnectivityRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(
        stored: List<ConversationPreview> = listOf(directChat("c1"), groupChat("g1", title = "Team")),
    ): Pair<ForwardViewModel, List<ForwardEffect>> {
        conversations.conversations.value =
            AppResult.Success(PagedList(items = stored, hasMore = true, isLoaded = true))
        val viewModel = ForwardViewModel(
            sourceMessageId = sourceMessageId.value,
            observeConversations = ObserveConversationsUseCase(conversations),
            loadMoreConversations = LoadMoreConversationsUseCase(conversations),
            searchConversations = SearchConversationsUseCase(conversations),
            observeConnectivity = ObserveConnectivityUseCase(connectivity),
            forwardMessage = ForwardMessageUseCase(messages),
        )
        val effects = mutableListOf<ForwardEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun theStoredChatsAreListedAsTargets() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "g1"), state.targets.map { it.conversationId })
        assertFalse(state.isLoading)
        assertTrue(state.canLoadMore)
        assertNull(state.forwardingTargetId)
    }

    @Test
    fun aTermIsAskedOfTheServerNotMatchedAgainstTheStoredPages() = runTest(dispatcher) {
        conversations.searchResult = AppResult.Success(SearchPage(items = listOf(groupChat("g9", title = "Jane's team"))))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()

        assertEquals(listOf("jane"), conversations.searches)
        // The server answered, so the stored chats — which do match on the device — stay out of it.
        assertEquals(listOf("g9"), viewModel.state.value.targets.map { it.conversationId })
        assertEquals("jane", viewModel.state.value.query)
    }

    @Test
    fun offlineTheStoredPagesAnswerTheTerm() = runTest(dispatcher) {
        connectivity.isOnline.value = false
        conversations.searchResult = AppResult.Failure(ConversationError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("team"))
        advanceUntilIdle()

        // A network failure is the signal to fall back, not something to report (R-PAGE-8).
        assertTrue(effects.isEmpty())
        val state = viewModel.state.value
        assertEquals(listOf("g1"), state.targets.map { it.conversationId })
        assertTrue(state.isOffline)
        assertFalse(state.isSearchFailed)
    }

    @Test
    fun aTermTheServerCouldNotAnswerOffersTheRetryInsteadOfAnEmptyResult() = runTest(dispatcher) {
        conversations.searchResult = AppResult.Failure(ConversationError.Unknown)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.targets.isEmpty())
        assertTrue(state.isSearchFailed)
        assertEquals(LoadMoreStatus.Failed, state.loadMoreStatus)
        assertEquals(listOf(ForwardEffect.ShowListError(ConversationError.Unknown)), effects)
    }

    @Test
    fun tappingAChatForwardsTheMessageAndNamesItInTheConfirmation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(sourceMessageId to ConversationId("g1")), messages.forwarded)
        assertEquals(listOf(ForwardEffect.Forwarded("Team")), effects)
        // The sheet closes on the confirmation; the row keeps its spinner until it does.
        assertEquals("g1", viewModel.state.value.forwardingTargetId)
    }

    @Test
    fun aSecondTapWhileAForwardIsRunningIsIgnored() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        messages.forwardGate = gate
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("c1", "Jane Doe"))
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(sourceMessageId to ConversationId("c1")), messages.forwarded)
        assertEquals(listOf(ForwardEffect.Forwarded("Jane Doe")), effects)
    }

    @Test
    fun aRefusedForwardIsReportedAndReleasesTheRow() = runTest(dispatcher) {
        messages.actionResult = AppResult.Failure(MessageError.Blocked)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("c1", "Jane Doe"))
        advanceUntilIdle()

        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.Blocked)), effects)
        assertNull(viewModel.state.value.forwardingTargetId)
        assertFalse(viewModel.state.value.isForwarding)

        // The row is released, so the user can pick another chat — or the same one again.
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals(2, messages.forwarded.size)
    }

    @Test
    fun moreContinuesThePagerWithoutATermAndTheMatchesWithOne() = runTest(dispatcher) {
        val cursor = ConversationCursor(lastActivityAt = FixturesNow, id = ConversationId("g1"))
        conversations.searchResult = AppResult.Success(
            SearchPage(items = listOf(groupChat("g9")), nextCursor = cursor, hasMore = true),
        )
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.LoadMore)
        advanceUntilIdle()
        assertEquals(listOf(ConversationList.Chats), conversations.loadedLists)
        assertTrue(conversations.searches.isEmpty())

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canLoadMore)

        viewModel.onAction(ForwardAction.LoadMore)
        advanceUntilIdle()
        // The next page of matches is the search's question, asked with the cursor it answered with.
        assertEquals(listOf("jane", "jane"), conversations.searches)
        assertEquals(listOf(ConversationList.Chats), conversations.loadedLists)
        assertEquals(2, viewModel.state.value.targets.size)
    }
}
