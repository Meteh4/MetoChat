package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.LoadMoreController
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
 */
internal class CreateChatViewModel(
    observeFriends: ObserveFriendsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    loadMoreFriends: LoadMoreFriendsUseCase,
    private val createDirectConversation: CreateDirectConversationUseCase,
) : ViewModel() {

    private val _effects = Channel<CreateChatEffect>(Channel.BUFFERED)
    val effects: Flow<CreateChatEffect> = _effects.receiveAsFlow()

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreFriends() },
        onFailure = { error -> _effects.send(CreateChatEffect.ShowFriendsError(error)) },
    )

    private val selectedFriendId = MutableStateFlow<String?>(null)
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

    val state: StateFlow<CreateChatUiState> = combine(
        friends,
        observeOnlineUsers(),
        selectedFriendId,
        isCreating,
        loadMore.status,
    ) { friends, online, selectedId, creating, loadMoreStatus ->
        val options = friends.items.map { FriendOptionUi(contact = it.toContactUi(), isOnline = it.id in online) }
        CreateChatUiState(
            isLoading = !friends.isLoaded,
            friends = options.toImmutableList(),
            // A friend removed meanwhile can no longer be selected.
            selectedFriendId = selectedId?.takeIf { id -> options.any { it.contact.id == id } },
            isCreating = creating,
            canLoadMore = friends.hasMore,
            loadMoreStatus = loadMoreStatus,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CreateChatUiState())

    fun onAction(action: CreateChatAction) {
        when (action) {
            is CreateChatAction.FriendClicked -> selectedFriendId.update { current ->
                if (current == action.friendId) null else action.friendId
            }
            CreateChatAction.CreateClicked -> create()
            CreateChatAction.LoadMore -> loadMore.loadMore()
            CreateChatAction.RetryLoadMore -> loadMore.retry()
        }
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

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
