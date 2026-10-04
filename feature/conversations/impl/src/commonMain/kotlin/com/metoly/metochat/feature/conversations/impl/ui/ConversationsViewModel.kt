package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Placeholder until the chat feature lands: shows the signed-in user and allows signing out. */
internal class ConversationsViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    private val signOut: SignOutUseCase,
) : ViewModel() {

    private val isSigningOut = MutableStateFlow(false)

    val state: StateFlow<ConversationsUiState> =
        combine(observeAuthState(), isSigningOut) { authState, signingOut ->
            val user = (authState as? AuthState.SignedIn)?.user
            ConversationsUiState(displayName = user?.displayName, email = user?.email, isSigningOut = signingOut)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationsUiState())

    fun onAction(action: ConversationsAction) {
        when (action) {
            ConversationsAction.SignOutClicked -> {
                if (isSigningOut.value) return
                isSigningOut.value = true
                // On success the app root switches back to the auth graph.
                viewModelScope.launch {
                    signOut()
                    isSigningOut.value = false
                }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
