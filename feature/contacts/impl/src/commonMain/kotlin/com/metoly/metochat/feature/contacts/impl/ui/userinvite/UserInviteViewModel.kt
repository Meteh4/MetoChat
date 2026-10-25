@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.userinvite

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.feature.contacts.impl.ui.model.toContactUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Resolves one invite handle and sends a request only after the user confirms the shown identity. */
internal class UserInviteViewModel(
    private val handleArgument: String,
    private val searchUserByUsername: SearchUserByUsernameUseCase,
    private val sendFriendRequest: SendFriendRequestUseCase,
) : ViewModel() {

    private val parsedHandle = UserInviteLink.parse(handleArgument)
    private val initial = UserInviteUiState(
        handle = parsedHandle,
        status = if (parsedHandle == null) InviteLoadStatus.Invalid else InviteLoadStatus.Loading,
    )
    private val mutableState = MutableStateFlow(initial)

    private val _effects = Channel<UserInviteEffect>(Channel.BUFFERED)
    val effects: Flow<UserInviteEffect> = _effects.receiveAsFlow()

    val state: StateFlow<UserInviteUiState> = mutableState.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = initial,
    )

    private var lookupJob: Job? = null

    fun onAction(action: UserInviteAction) {
        when (action) {
            UserInviteAction.RetryClicked -> lookup()
            UserInviteAction.SendRequestClicked -> sendRequest()
        }
    }

    private fun lookup() {
        val handle = initial.handle
        if (handle == null) {
            mutableState.value = initial.copy(status = InviteLoadStatus.Invalid)
            return
        }
        lookupJob?.cancel()
        lookupJob = viewModelScope.launch {
            mutableState.value = initial.copy(status = InviteLoadStatus.Loading)
            when (val result = searchUserByUsername(handle)) {
                is AppResult.Success -> mutableState.value = initial.copy(
                    status = InviteLoadStatus.Ready,
                    user = result.data.toContactUi(),
                )
                is AppResult.Failure -> when (result.error) {
                    FriendError.UserNotFound -> mutableState.value = initial.copy(status = InviteLoadStatus.NotFound)
                    FriendError.CannotAddYourself -> mutableState.value = initial.copy(status = InviteLoadStatus.IsMe)
                    else -> {
                        mutableState.value = initial.copy(status = InviteLoadStatus.Failed, error = result.error)
                        _effects.send(UserInviteEffect.ShowError(result.error))
                    }
                }
            }
        }
    }

    private fun sendRequest() {
        val current = mutableState.value
        val user = current.user ?: return
        if (current.status != InviteLoadStatus.Ready || current.requestStatus != InviteRequestStatus.NotSent) return
        mutableState.update { it.copy(requestStatus = InviteRequestStatus.Sending) }
        viewModelScope.launch {
            when (val result = sendFriendRequest(UserId(user.id))) {
                is AppResult.Success -> {
                    val requestStatus = when (result.data) {
                        FriendRequestOutcome.RequestSent -> InviteRequestStatus.RequestSent
                        FriendRequestOutcome.BecameFriends -> InviteRequestStatus.Friends
                    }
                    mutableState.update { it.copy(requestStatus = requestStatus) }
                    _effects.send(
                        when (result.data) {
                            FriendRequestOutcome.RequestSent -> UserInviteEffect.RequestSent(user.nickname)
                            FriendRequestOutcome.BecameFriends -> UserInviteEffect.NowFriends(user.nickname)
                        },
                    )
                }
                is AppResult.Failure -> {
                    val requestStatus = when (result.error) {
                        FriendError.AlreadyFriends -> InviteRequestStatus.Friends
                        FriendError.RequestAlreadySent -> InviteRequestStatus.RequestSent
                        else -> InviteRequestStatus.NotSent
                    }
                    mutableState.update { it.copy(requestStatus = requestStatus) }
                    _effects.send(
                        if (result.error == FriendError.AlreadyFriends ||
                            result.error == FriendError.RequestAlreadySent
                        ) {
                            UserInviteEffect.ShowInfo(result.error)
                        } else {
                            UserInviteEffect.ShowError(result.error)
                        },
                    )
                }
            }
        }
    }

    // Last: it reads every field declared above (PROJECT_RULES §5.2 initialization ordering).
    init {
        lookup()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS: Long = 5_000L
    }
}
