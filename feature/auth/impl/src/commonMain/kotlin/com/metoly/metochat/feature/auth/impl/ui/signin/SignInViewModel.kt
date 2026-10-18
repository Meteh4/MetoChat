@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveExternalAuthErrorsUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithProviderUseCase
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A successful sign-in needs no navigation here: the session change switches the app root
 * from the auth graph to the main graph.
 */
internal class SignInViewModel(
    private val signInWithEmail: SignInWithEmailUseCase,
    private val signInWithProvider: SignInWithProviderUseCase,
    observeExternalAuthErrors: ObserveExternalAuthErrorsUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SignInUiState())
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    private val _effects = Channel<SignInEffect>(Channel.BUFFERED)
    val effects: Flow<SignInEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            observeExternalAuthErrors().collect { error ->
                _state.update { it.copy(error = error, socialInProgress = null) }
            }
        }
    }

    fun onAction(action: SignInAction) {
        when (action) {
            is SignInAction.Submit -> submit(action.email, action.password)
            is SignInAction.SocialSignInClicked -> signInWith(action.provider)
            SignInAction.EmailEdited -> _state.update { if (it.emailError == null) it else it.copy(emailError = null) }
            SignInAction.PasswordEdited ->
                _state.update { if (it.passwordError == null) it else it.copy(passwordError = null) }
            SignInAction.ErrorDismissed -> _state.update { it.copy(error = null) }
        }
    }

    private fun submit(email: String, password: String) {
        if (_state.value.isBusy) return
        val emailError = EmailValidator.validate(email)
        val passwordError = PasswordPolicy.validateForSignIn(password)
        if (emailError != null || passwordError != null) {
            _state.update { it.copy(emailError = emailError, passwordError = passwordError, error = null) }
            return
        }
        _state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            val result = signInWithEmail(email, password)
            when {
                result is AppResult.Failure && result.error == AuthError.EmailNotConfirmed -> {
                    // No automatic resend: it would silently spend the project's email quota.
                    // The verification screen lets the user request a code and shows the outcome.
                    _state.update { it.copy(isSubmitting = false) }
                    _effects.send(SignInEffect.NavigateToVerifyEmail(EmailValidator.normalize(email)))
                }
                result is AppResult.Failure -> _state.update { it.copy(isSubmitting = false, error = result.error) }
                else -> _state.update { it.copy(isSubmitting = false) }
            }
        }
    }

    private fun signInWith(provider: SocialProvider) {
        if (_state.value.isBusy) return
        _state.update { it.copy(socialInProgress = provider, error = null) }
        viewModelScope.launch {
            // Native flows complete with the session active; browser fallbacks complete once the
            // browser is open and the session arrives via the auth redirect.
            val result = signInWithProvider(provider)
            _state.update {
                it.copy(
                    socialInProgress = null,
                    error = (result as? AppResult.Failure)?.error ?: it.error,
                )
            }
        }
    }
}
