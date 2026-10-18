@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.signup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveExternalAuthErrorsUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithProviderUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignUpWithEmailUseCase
import com.metoly.metochat.core.domain.validation.DisplayNameValidator
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.auth.SignUpResult
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SignUpViewModel(
    private val signUpWithEmail: SignUpWithEmailUseCase,
    private val signInWithProvider: SignInWithProviderUseCase,
    observeExternalAuthErrors: ObserveExternalAuthErrorsUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SignUpUiState())
    val state: StateFlow<SignUpUiState> = _state.asStateFlow()

    private val _effects = Channel<SignUpEffect>(Channel.BUFFERED)
    val effects: Flow<SignUpEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            observeExternalAuthErrors().collect { error ->
                _state.update { it.copy(error = error, socialInProgress = null) }
            }
        }
    }

    fun onAction(action: SignUpAction) {
        when (action) {
            is SignUpAction.Submit -> submit(action)
            is SignUpAction.SocialSignInClicked -> signInWith(action.provider)
            SignUpAction.DisplayNameEdited -> _state.update { it.copy(displayNameError = null) }
            SignUpAction.EmailEdited -> _state.update { it.copy(emailError = null) }
            SignUpAction.PasswordEdited -> _state.update { it.copy(passwordError = null) }
            SignUpAction.ConfirmPasswordEdited -> _state.update { it.copy(confirmPasswordError = null) }
            SignUpAction.ErrorDismissed -> _state.update { it.copy(error = null) }
        }
    }

    private fun submit(form: SignUpAction.Submit) {
        if (_state.value.isBusy) return
        val displayNameError = DisplayNameValidator.validate(form.displayName)
        val emailError = EmailValidator.validate(form.email)
        val passwordError = PasswordPolicy.validate(form.password)
        val confirmError = PasswordPolicy.validateConfirmation(form.password, form.confirmPassword)
        if (displayNameError != null || emailError != null || passwordError != null || confirmError != null) {
            _state.update {
                it.copy(
                    displayNameError = displayNameError,
                    emailError = emailError,
                    passwordError = passwordError,
                    confirmPasswordError = confirmError,
                    error = null,
                )
            }
            return
        }
        _state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = signUpWithEmail(form.email, form.password, form.displayName)) {
                is AppResult.Success -> {
                    _state.update { it.copy(isSubmitting = false) }
                    when (val outcome = result.data) {
                        // Session issued immediately: the app root switches to the main graph.
                        SignUpResult.SignedIn -> Unit
                        is SignUpResult.ConfirmationRequired ->
                            _effects.send(SignUpEffect.NavigateToVerifyEmail(outcome.email))
                    }
                }
                is AppResult.Failure -> _state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }

    private fun signInWith(provider: SocialProvider) {
        if (_state.value.isBusy) return
        _state.update { it.copy(socialInProgress = provider, error = null) }
        viewModelScope.launch {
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
