@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.feature.contacts.impl.ui.model.toContactUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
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
 * Finds users by nickname, sends friend requests and answers incoming ones; it also knows the
 * signed-in user's own username, which the sheet offers to copy for friends to find them by.
 *
 * Incoming requests are a realtime stream, stored on the device and read page by page. Answered
 * requests are hidden right away (optimistically) instead of waiting for the realtime refresh, and
 * stay hidden if the refresh still lists them.
 */
internal class AddFriendViewModel(
    observeIncomingRequests: ObserveIncomingFriendRequestsUseCase,
    loadMoreIncomingRequests: LoadMoreIncomingFriendRequestsUseCase,
    private val searchUserByUsername: SearchUserByUsernameUseCase,
    private val sendFriendRequest: SendFriendRequestUseCase,
    private val respondToFriendRequest: RespondToFriendRequestUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
) : ViewModel() {

    private val _effects = Channel<AddFriendEffect>(Channel.BUFFERED)
    val effects: Flow<AddFriendEffect> = _effects.receiveAsFlow()

    private val search = MutableStateFlow(UserSearchUiState())
    private val respondingRequestIds = MutableStateFlow<Set<String>>(emptySet())
    private val answeredRequestIds = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null

    private val loadMoreRequests = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreIncomingRequests() },
        onFailure = { error -> _effects.send(AddFriendEffect.ShowError(error)) },
    )

    /** Not loaded until the list is known; on a failed refresh the last good list is kept. */
    private val incomingRequests: Flow<PagedList<FriendRequest>> = flow {
        emit(PagedList())
        var lastLoaded: PagedList<FriendRequest>? = null
        observeIncomingRequests().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(AddFriendEffect.ShowError(result.error))
                    emit(lastLoaded ?: PagedList(isLoaded = true))
                }
            }
        }
    }

    private val incomingRequestsState: Flow<IncomingRequestsUiState> = combine(
        incomingRequests,
        respondingRequestIds,
        answeredRequestIds,
        loadMoreRequests.status,
    ) { requests, responding, answered, loadMoreStatus ->
        IncomingRequestsUiState(
            isLoading = !requests.isLoaded,
            canLoadMore = requests.hasMore,
            loadMoreStatus = loadMoreStatus,
            requests = requests.items
                .filterNot { it.id.value in answered }
                .map { request ->
                    IncomingRequestUi(
                        id = request.id.value,
                        requester = request.requester.toContactUi(),
                        isResponding = request.id.value in responding,
                    )
                }
                .toImmutableList(),
        )
    }

    val state: StateFlow<AddFriendUiState> =
        combine(search, incomingRequestsState, observeCurrentUserProfile()) { search, incoming, me ->
            AddFriendUiState(search = search, incomingRequests = incoming, me = me?.toContactUi())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), AddFriendUiState())

    fun onAction(action: AddFriendAction) {
        when (action) {
            is AddFriendAction.SearchClicked -> search(action.nickname)
            AddFriendAction.NicknameEdited -> {
                searchJob?.cancel()
                searchJob = null
                search.update { it.copy(nicknameError = null, isSearching = false, foundUser = null) }
            }
            AddFriendAction.SendRequestClicked -> sendRequestToFoundUser()
            is AddFriendAction.RespondClicked -> respond(action.requestId, action.accept)
            AddFriendAction.LoadMoreRequests -> loadMoreRequests.loadMore()
            AddFriendAction.RetryLoadMoreRequests -> loadMoreRequests.retry()
        }
    }

    private fun search(nickname: String) {
        val validationError = UsernameValidator.validate(nickname)
        if (validationError != null) {
            searchJob?.cancel()
            searchJob = null
            search.update { it.copy(nicknameError = validationError, isSearching = false, foundUser = null) }
            return
        }
        // A new search replaces the running one and makes its old result unavailable immediately.
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            search.update { it.copy(nicknameError = null, isSearching = true, foundUser = null) }
            when (val result = searchUserByUsername(nickname)) {
                is AppResult.Success -> search.update {
                    it.copy(isSearching = false, foundUser = FoundUserUi(user = result.data.toContactUi()))
                }
                is AppResult.Failure -> {
                    search.update { it.copy(isSearching = false, foundUser = null) }
                    _effects.send(AddFriendEffect.ShowError(result.error))
                }
            }
        }
    }

    private fun sendRequestToFoundUser() {
        val target = search.value.foundUser ?: return
        if (target.requestStatus != OutgoingRequestStatus.NotSent) return
        setRequestStatus(target.user.id, OutgoingRequestStatus.Sending)

        viewModelScope.launch {
            when (val result = sendFriendRequest(UserId(target.user.id))) {
                is AppResult.Success -> {
                    setRequestStatus(target.user.id, OutgoingRequestStatus.Sent)
                    val effect = when (result.data) {
                        FriendRequestOutcome.RequestSent -> AddFriendEffect.RequestSent(target.user.nickname)
                        FriendRequestOutcome.BecameFriends -> AddFriendEffect.NowFriends(target.user.nickname)
                    }
                    _effects.send(effect)
                }
                is AppResult.Failure -> {
                    // Nothing left to send for these: show the row as done instead of offering a retry.
                    val nothingToSend = result.error == FriendError.AlreadyFriends ||
                        result.error == FriendError.RequestAlreadySent
                    setRequestStatus(
                        target.user.id,
                        if (nothingToSend) OutgoingRequestStatus.Sent else OutgoingRequestStatus.NotSent,
                    )
                    _effects.send(AddFriendEffect.ShowError(result.error))
                }
            }
        }
    }

    /** Updates the found user only if it is still [userId]: the user may have searched again meanwhile. */
    private fun setRequestStatus(userId: String, status: OutgoingRequestStatus) {
        search.update { current ->
            val found = current.foundUser
            if (found?.user?.id == userId) current.copy(foundUser = found.copy(requestStatus = status)) else current
        }
    }

    private fun respond(requestId: String, accept: Boolean) {
        if (requestId in respondingRequestIds.value) return
        val requester = state.value.incomingRequests.requests.firstOrNull { it.id == requestId }?.requester ?: return
        respondingRequestIds.update { it + requestId }

        viewModelScope.launch {
            when (val result = respondToFriendRequest(FriendRequestId(requestId), accept)) {
                is AppResult.Success -> {
                    answeredRequestIds.update { it + requestId }
                    _effects.send(
                        if (accept) AddFriendEffect.NowFriends(requester.nickname) else AddFriendEffect.RequestRejected,
                    )
                }
                is AppResult.Failure -> {
                    // Already answered or withdrawn elsewhere: it is gone either way.
                    if (result.error == FriendError.RequestNotFound) answeredRequestIds.update { it + requestId }
                    _effects.send(AddFriendEffect.ShowError(result.error))
                }
            }
            respondingRequestIds.update { it - requestId }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
