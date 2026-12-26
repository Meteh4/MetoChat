@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.FriendSearchController
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.contacts.impl.ui.model.toContactUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lists friends (stored on the device, live, paged, with presence) and starts or reopens a direct
 * chat with the chosen one.
 *
 * The search box asks the **server** (`SearchFriendsUseCase`): the device only stores the pages it
 * has shown, so filtering what is stored would silently miss friends that were never loaded. While
 * the server cannot be reached, the stored friends are matched instead, so a search offline still
 * finds what the device knows.
 */
internal class CreateChatViewModel(
    observeFriends: ObserveFriendsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    loadMoreFriends: LoadMoreFriendsUseCase,
    searchFriends: SearchFriendsUseCase,
    private val createDirectConversation: CreateDirectConversationUseCase,
) : ViewModel() {

    private val _effects = Channel<CreateChatEffect>(Channel.BUFFERED)
    val effects: Flow<CreateChatEffect> = _effects.receiveAsFlow()

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreFriends() },
        onFailure = { error -> _effects.send(CreateChatEffect.ShowFriendsError(error)) },
    )

    private val search = FriendSearchController(
        scope = viewModelScope,
        search = { query, cursor -> searchFriends(query, cursor) },
        onFailure = { error -> _effects.send(CreateChatEffect.ShowFriendsError(error)) },
    )

    private val selectedFriend = MutableStateFlow<FriendOptionUi?>(null)
    private val isCreating = MutableStateFlow(false)

    /** Not loaded until the list is known; on a failed refresh the last good list is kept. */
    private val friends: Flow<PagedList<UserProfile>> = flow {
        emit(PagedList())
        var lastLoaded: PagedList<UserProfile>? = null
        observeFriends().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(CreateChatEffect.ShowFriendsError(result.error))
                    emit(lastLoaded ?: PagedList(isLoaded = true))
                }
            }
        }
    }

    /**
     * What the sheet lists. A search replaces the stored friends with its matches; when nothing came
     * back from the server yet but a search is running, the list is *not* known ([PagedList.isLoaded]
     * stays `false`, so the sheet shows placeholders instead of "no results").
     */
    private val shownFriends: Flow<ShownFriends> = combine(friends, search.state) { page, searchState ->
        ShownFriends(
            friends = when {
                !searchState.isActive -> page
                searchState.friends.isNotEmpty() -> PagedList(searchState.friends, searchState.hasMore, true)
                !searchState.isLoaded -> PagedList()
                // Nothing from the server (and nothing on its way): the device's own matches.
                else -> PagedList(MetoUserSearch.filter(page.items, searchState.query), isLoaded = true)
            },
            storedPage = page,
            hasFriends = page.items.isNotEmpty(),
            query = searchState.query,
            isSearchActive = searchState.isActive,
        )
    }

    /** The pager's status, unless a search is showing: then the search's own status applies. */
    private val loadMoreStatus = combine(loadMore.status, search.state) { pagerStatus, searchState ->
        if (searchState.isActive) searchState.status else pagerStatus
    }

    val state: StateFlow<CreateChatUiState> = combine(
        shownFriends,
        observeOnlineUsers(),
        selectedFriend,
        isCreating,
        loadMoreStatus,
    ) { shown, online, pickedFriend, creating, loadStatus ->
        val options = shown.friends.items.map { FriendOptionUi(contact = it.toContactUi(), isOnline = it.id in online) }
        val resolvedFriend = resolveSelectedFriend(
            picked = pickedFriend,
            options = options,
            storedPage = shown.storedPage,
            online = online,
            isSearchActive = shown.isSearchActive,
        )
        CreateChatUiState(
            isLoading = !shown.friends.isLoaded,
            friends = options.toImmutableList(),
            // A friend removed meanwhile can no longer be selected, while a friend picked via
            // search or from another page stays selected when returning to the paged list.
            selectedFriendId = resolvedFriend?.contact?.id,
            selectedFriend = resolvedFriend,
            isCreating = creating,
            canLoadMore = shown.friends.hasMore,
            loadMoreStatus = loadStatus,
            hasFriends = shown.hasFriends,
            searchQuery = shown.query,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CreateChatUiState())

    fun onAction(action: CreateChatAction) {
        when (action) {
            is CreateChatAction.FriendClicked -> toggleSelection(action.friendId)
            is CreateChatAction.SearchQueryChanged -> search.search(action.query)
            CreateChatAction.CreateClicked -> create()
            CreateChatAction.LoadMore -> if (search.state.value.isActive) search.loadMore() else loadMore.loadMore()
            CreateChatAction.RetryLoadMore -> if (search.state.value.isActive) search.retry() else loadMore.retry()
        }
    }

    private fun toggleSelection(friendId: String) {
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
        storedPage: PagedList<UserProfile>,
        online: Set<UserId>,
        isSearchActive: Boolean,
    ): FriendOptionUi? {
        if (picked == null) return null
        val id = picked.contact.id
        options.firstOrNull { it.contact.id == id }?.let { return it }
        storedPage.items.firstOrNull { it.id.value == id }?.let { profile ->
            return FriendOptionUi(contact = profile.toContactUi(), isOnline = profile.id in online)
        }
        return if (isSearchActive || storedPage.hasMore || !storedPage.isLoaded) picked else null
    }

    private fun create() {
        val current = state.value
        val friendId = current.selectedFriendId ?: return
        if (current.isCreating) return
        isCreating.value = true

        viewModelScope.launch {
            when (val result = createDirectConversation(UserId(friendId))) {
                // Stays "creating" while the sheet closes, so the button cannot be tapped twice.
                is AppResult.Success -> _effects.send(CreateChatEffect.ChatCreated(result.data.value))
                is AppResult.Failure -> {
                    isCreating.value = false
                    _effects.send(CreateChatEffect.ShowCreateError(result.error))
                }
            }
        }
    }

    /** The list the sheet shows, and what is known about the friends behind it. */
    private data class ShownFriends(
        val friends: PagedList<UserProfile>,
        val storedPage: PagedList<UserProfile>,
        val hasFriends: Boolean,
        val query: String,
        val isSearchActive: Boolean,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
