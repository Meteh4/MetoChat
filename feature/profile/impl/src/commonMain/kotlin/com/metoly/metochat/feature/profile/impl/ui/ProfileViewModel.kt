package com.metoly.metochat.feature.profile.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The signed-in user's own profile. Placeholder: shows who is signed in and allows logging out. */
internal class ProfileViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
    private val signOut: SignOutUseCase,
) : ViewModel() {

    private val _effects = Channel<ProfileEffect>(Channel.BUFFERED)
    val effects: Flow<ProfileEffect> = _effects.receiveAsFlow()

    private val isSigningOut = MutableStateFlow(false)
    private val isSignOutConfirmationVisible = MutableStateFlow(false)

    val state: StateFlow<ProfileUiState> =
        combine(
            observeAuthState(),
            observeCurrentUserProfile(),
            isSigningOut,
            isSignOutConfirmationVisible,
        ) { authState, profile, signingOut, confirmingSignOut ->
            val user = (authState as? AuthState.SignedIn)?.user
            ProfileUiState(
                nickname = profile?.username?.let { "@$it" },
                fullName = profile?.displayName ?: user?.displayName,
                email = user?.email,
                avatarUrl = profile?.avatarUrl ?: user?.avatarUrl,
                isSigningOut = signingOut,
                isSignOutConfirmationVisible = confirmingSignOut,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    fun onAction(action: ProfileAction) {
        when (action) {
            ProfileAction.SignOutClicked -> if (!isSigningOut.value) isSignOutConfirmationVisible.value = true
            ProfileAction.SignOutConfirmed -> {
                isSignOutConfirmationVisible.value = false
                signOutUser()
            }
            ProfileAction.SignOutDismissed -> isSignOutConfirmationVisible.value = false
        }
    }

    private fun signOutUser() {
        if (isSigningOut.value) return
        isSigningOut.value = true
        viewModelScope.launch {
            // On success the app root switches to the auth graph and this screen is disposed.
            if (signOut() is AppResult.Failure) {
                isSigningOut.value = false
                _effects.send(ProfileEffect.SignOutFailed)
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
