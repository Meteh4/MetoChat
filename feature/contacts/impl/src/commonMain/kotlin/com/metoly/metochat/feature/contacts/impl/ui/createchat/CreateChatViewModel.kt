package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.FriendSearchController
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.matchesUserQuery
import com.metoly.metochat.feature.contacts.impl.ui.model.toContactUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Starts a direct conversation with a picked friend (ADR 0024): combines the friend list and the
 * online-user set into single-choice options and creates (or reuses) the conversation on confirm.
 */
internal class CreateChatViewModel(
    observeFriends: ObserveFriendsUseCase,
    loadMoreFriends: LoadMoreFriendsUseCase,
    searchFriends: SearchFriendsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    private val createDirectConversation: CreateDirectConversationUseCase,
) : ViewModel() {

    private val selectedFriend = MutableStateFlow<FriendOptionUi?>(null)
    private val isCreating = MutableStateFlow(false)
    private val effectsChannel = Channel<CreateChatEffect>(Channel.BUFFERED)
    val effects: Flow<CreateChatEffect> = effectsChannel.receiveAsFlow()

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        loadMore = loadMoreFriends::invoke,
        onError = ::sendFriendsError,
    )

    private val search = FriendSearchController(
        scope = viewModelScope,
        search = searchFriends::invoke,
        onError = ::sendFriendsError,
    )

    private val friendPage = MutableStateFlow(PagedList<UserProfile>())

    private val friendsWithOnline = combine(
        friendPage,
        observeOnlineUsers().distinctUntilChanged(),
        search.state,
    ) { page, onlineIds, searchState ->
        Triple(page, onlineIds, searchState)
    }

    val state: StateFlow<CreateChatUiState> = combine(
        friendsWithOnline,
        selectedFriend,
        isCreating,
        loadMore.status,
    ) { (page, onlineIds, searchState), pickedFriend, creating, loadMoreStatus ->
        val profiles = when {
            !searchState.isActive -> page.items
            searchState.isFallbackToStored -> page.items.filter { it.matchesUserQuery(searchState.query) }
            else -> searchState.items
        }
        val options = profiles.map { profile ->
            FriendOptionUi(
                contact = profile.toContactUi(),
                isOnline = profile.id in onlineIds,
            )
        }.toImmutableList()

        val resolvedFriend = resolveSelectedFriend(
            picked = pickedFriend,
            options = options,
            page = page,
            onlineIds = onlineIds,
            isSearchActive = searchState.isActive,
        )

        CreateChatUiState(
            isLoading = if (searchState.isActive) searchState.isSearching else !page.isLoaded,
            friends = options,
            selectedFriendId = resolvedFriend?.contact?.id,
            selectedFriend = resolvedFriend,
            isCreating = creating,
            canLoadMore = if (searchState.isActive) searchState.canLoadMore else page.hasMore,
            loadMoreStatus = if (searchState.isActive) searchState.loadMoreStatus else loadMoreStatus,
            hasFriends = page.items.isNotEmpty() || (searchState.isActive && searchState.items.isNotEmpty()),
            searchQuery = searchState.query,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = CreateChatUiState(),
    )

    init {
        viewModelScope.launch {
            observeFriends()
                .onEach { result ->
                    when (result) {
                        is AppResult.Success -> {
                            friendPage.value = result.data
                            search.setHasStoredFriends(result.data.items.isNotEmpty())
                        }
                        is AppResult.Failure -> sendFriendsError(result.error)
                    }
                }
                .collect {}
        }
    }

    fun onAction(action: CreateChatAction) {
        when (action) {
            is CreateChatAction.FriendClicked -> toggleSelection(action.friendId)
            CreateChatAction.CreateClicked -> createConversation()
            is CreateChatAction.SearchQueryChanged -> search.onQueryChanged(action.query)
            CreateChatAction.LoadMore -> loadNextPage(retry = false)
            CreateChatAction.RetryLoadMore -> loadNextPage(retry = true)
        }
    }

    private fun toggleSelection(friendId: String) {
        if (isCreating.value) return
        val currentOptions = state.value.friends
        selectedFriend.update { current ->
            if (current?.contact?.id == friendId) {
                null
            } else {
                currentOptions.firstOrNull { it.contact.id == friendId } ?: current
            }
        }
    }

    private fun resolveSelectedFriend(
        picked: FriendOptionUi?,
        options: List<FriendOptionUi>,
        page: PagedList<UserProfile>,
        onlineIds: Set<UserId>,
        isSearchActive: Boolean,
    ): FriendOptionUi? {
        if (picked == null) return null
        val id = picked.contact.id
        options.firstOrNull { it.contact.id == id }?.let { return it }
        page.items.firstOrNull { it.id.value == id }?.let { profile ->
            return FriendOptionUi(contact = profile.toContactUi(), isOnline = profile.id in onlineIds)
        }
        // Preserve a friend picked from a later page or server search unless the entire friend
        // list is loaded locally and no longer contains them (unfriended).
        return if (isSearchActive || page.hasMore || !page.isLoaded) picked else null
    }

    private fun loadNextPage(retry: Boolean) {
        val current = state.value
        if (current.isLoading || !current.canLoadMore) return
        if (search.state.value.isActive) {
            if (retry) search.retryLoadMore() else search.loadMore()
        } else {
            if (retry) loadMore.retry() else loadMore.request()
        }
    }

    private fun createConversation() {
        val friendId = state.value.selectedFriendId ?: return
        if (!isCreating.compareAndSet(expect = false, update = true)) return

        viewModelScope.launch {
            when (val result = createDirectConversation(UserId(friendId))) {
                is AppResult.Success -> {
                    effectsChannel.send(CreateChatEffect.ChatCreated(result.data.id.value))
                }
                is AppResult.Failure -> {
                    isCreating.value = false
                    effectsChannel.send(CreateChatEffect.ShowCreateError(result.error))
                }
            }
        }
    }

    private suspend fun sendFriendsError(error: FriendError) {
        effectsChannel.send(CreateChatEffect.ShowFriendsError(error))
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
