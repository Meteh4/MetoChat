@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.contacts.impl.fake.FakeConversationRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakeFriendRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakePresenceRepository
import com.metoly.metochat.feature.contacts.impl.fake.loaded
import com.metoly.metochat.feature.contacts.impl.fake.profile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class CreateChatViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val jane = profile("jane-id", username = "jane")
    private val bob = profile("bob-id", username = "bob")
    private lateinit var friends: FakeFriendRepository
    private lateinit var conversations: FakeConversationRepository
    private lateinit var presence: FakePresenceRepository

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        friends = FakeFriendRepository().apply { this.friends.value = loaded(jane, bob) }
        conversations = FakeConversationRepository()
        presence = FakePresenceRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(): Pair<CreateChatViewModel, List<CreateChatEffect>> {
        val viewModel = CreateChatViewModel(
            observeFriends = ObserveFriendsUseCase(friends),
            loadMoreFriends = LoadMoreFriendsUseCase(friends),
            searchFriends = SearchFriendsUseCase(friends),
            observeOnlineUsers = ObserveOnlineUsersUseCase(presence),
            createDirectConversation = CreateDirectConversationUseCase(conversations),
        )
        val effects = mutableListOf<CreateChatEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun friendsAreListedWithPresence() = runTest(dispatcher) {
        presence.onlineUserIds.value = setOf(UserId("bob-id"))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(listOf("@jane" to false, "@bob" to true), state.friends.map { it.contact.nickname to it.isOnline })
    }

    @Test
    fun selectionIsSingleChoiceAndToggles() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.FriendClicked("jane-id"))
        advanceUntilIdle()
        assertEquals("jane-id", viewModel.state.value.selectedFriendId)

        viewModel.onAction(CreateChatAction.FriendClicked("bob-id"))
        advanceUntilIdle()
        assertEquals("bob-id", viewModel.state.value.selectedFriendId)

        viewModel.onAction(CreateChatAction.FriendClicked("bob-id"))
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedFriendId)
        assertFalse(viewModel.state.value.canCreate)
    }

    @Test
    fun removedFriendCannotStaySelected() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()
        viewModel.onAction(CreateChatAction.FriendClicked("jane-id"))
        advanceUntilIdle()

        friends.friends.value = loaded(bob)
        advanceUntilIdle()

        assertNull(viewModel.state.value.selectedFriendId)
    }

    @Test
    fun friendPickedFromSearchRemainsSelectedWhenSearchClearsOnPagedList() = runTest(dispatcher) {
        val distantFriend = profile("zeynep-id", username = "zeynep")
        friends.friends.value = loaded(jane, bob, hasMore = true)
        friends.searchResult = AppResult.Success(SearchPage(items = listOf(distantFriend)))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.SearchQueryChanged("zeynep"))
        advanceUntilIdle()
        viewModel.onAction(CreateChatAction.FriendClicked("zeynep-id"))
        advanceUntilIdle()
        assertEquals("zeynep-id", viewModel.state.value.selectedFriendId)
        assertEquals("@zeynep", viewModel.state.value.selectedFriend?.contact?.nickname)

        viewModel.onAction(CreateChatAction.SearchQueryChanged(""))
        advanceUntilIdle()

        assertEquals("zeynep-id", viewModel.state.value.selectedFriendId)
        assertEquals("@zeynep", viewModel.state.value.selectedFriend?.contact?.nickname)
        assertTrue(viewModel.state.value.canCreate)
    }

    @Test
    fun creatingAChatReportsTheConversation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.FriendClicked("jane-id"))
        advanceUntilIdle()
        viewModel.onAction(CreateChatAction.CreateClicked)
        advanceUntilIdle()

        assertEquals(listOf(UserId("jane-id")), conversations.createdWith)
        assertEquals(listOf<CreateChatEffect>(CreateChatEffect.ChatCreated("conversation-1")), effects)
        assertTrue(viewModel.state.value.isCreating, "Stays busy while the sheet closes")
    }

    @Test
    fun failedCreationCanBeRetried() = runTest(dispatcher) {
        conversations.createResult = AppResult.Failure(ConversationError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.FriendClicked("jane-id"))
        advanceUntilIdle()
        viewModel.onAction(CreateChatAction.CreateClicked)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isCreating)
        assertTrue(viewModel.state.value.canCreate)
        assertEquals(listOf<CreateChatEffect>(CreateChatEffect.ShowCreateError(ConversationError.Network)), effects)
    }

    @Test
    fun nextPageIsLoadedOnlyWhileMoreFriendsExist() = runTest(dispatcher) {
        friends.friends.value = loaded(jane, bob, hasMore = true)
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canLoadMore)

        viewModel.onAction(CreateChatAction.LoadMore)
        advanceUntilIdle()
        assertEquals(1, friends.friendPageLoads)

        friends.friends.value = loaded(jane, bob)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canLoadMore)
    }

    @Test
    fun searchingAsksTheServerAndListsTheMatches() = runTest(dispatcher) {
        friends.searchResult = AppResult.Success(SearchPage(items = listOf(bob)))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.SearchQueryChanged("@bob"))
        advanceUntilIdle()

        assertEquals(listOf("bob"), friends.searchQueries)
        val state = viewModel.state.value
        assertEquals(listOf("@bob"), state.friends.map { it.contact.nickname })
        assertEquals("bob", state.searchQuery)
        assertTrue(state.hasFriends, "The stored friends are still known")
    }

    @Test
    fun aSearchWithoutMatchesShowsNoResultsInsteadOfTheEmptyFriendList() = runTest(dispatcher) {
        friends.searchResult = AppResult.Success(SearchPage(items = emptyList()))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.SearchQueryChanged("unknown"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertTrue(state.hasFriends, "The device knows friends, the query simply matched none")
        assertTrue(state.friends.isEmpty())
    }

    @Test
    fun anOfflineSearchFallsBackToTheStoredFriends() = runTest(dispatcher) {
        friends.searchResult = AppResult.Failure(FriendError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.SearchQueryChanged("jane"))
        advanceUntilIdle()

        // The stored list answers the query, so searching offline still finds the friends it knows —
        // and the failure is not worth a toast while the fallback is showing them.
        assertEquals(listOf("@jane"), viewModel.state.value.friends.map { it.contact.nickname })
        assertEquals(LoadMoreStatus.Failed, viewModel.state.value.loadMoreStatus)
        assertEquals(emptyList(), effects)
    }

    @Test
    fun failedPageLoadWaitsForRetry() = runTest(dispatcher) {
        friends.friends.value = loaded(jane, bob, hasMore = true)
        friends.loadMoreResult = AppResult.Failure(FriendError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(CreateChatAction.LoadMore)
        advanceUntilIdle()
        viewModel.onAction(CreateChatAction.LoadMore)
        advanceUntilIdle()

        assertEquals(1, friends.friendPageLoads, "No automatic retry after a failure")
        assertEquals(LoadMoreStatus.Failed, viewModel.state.value.loadMoreStatus)
        assertEquals(listOf<CreateChatEffect>(CreateChatEffect.ShowFriendsError(FriendError.Network)), effects)

        friends.loadMoreResult = AppResult.Success(Unit)
        viewModel.onAction(CreateChatAction.RetryLoadMore)
        advanceUntilIdle()

        assertEquals(2, friends.friendPageLoads)
        assertEquals(LoadMoreStatus.Idle, viewModel.state.value.loadMoreStatus)
    }
}
