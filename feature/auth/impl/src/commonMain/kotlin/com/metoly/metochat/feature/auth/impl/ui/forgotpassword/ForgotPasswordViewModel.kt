@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.forgotpassword

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.SendPasswordResetCodeUseCase
import com.metoly.metochat.core.domain.validation.EmailValidator
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Requests a recovery code. Supabase answers successfully even for unknown emails, so the UI never
 * reveals whether an account exists (no user enumeration).
 */
internal class ForgotPasswordViewModel(
    private val sendPasswordResetCode: SendPasswordResetCodeUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(ForgotPasswordUiState())
    val state: StateFlow<ForgotPasswordUiState> = _state.asStateFlow()

    private val _effects = Channel<ForgotPasswordEffect>(Channel.BUFFERED)
    val effects: Flow<ForgotPasswordEffect> = _effects.receiveAsFlow()

    fun onAction(action: ForgotPasswordAction) {
        when (action) {
            is ForgotPasswordAction.Submit -> submit(action.email)
            ForgotPasswordAction.EmailEdited -> _state.update { it.copy(emailError = null) }
            ForgotPasswordAction.ErrorDismissed -> _state.update { it.copy(error = null) }
        }
    }

    private fun submit(email: String) {
        if (_state.value.isSubmitting) return
        val emailError = EmailValidator.validate(email)
        if (emailError != null) {
            _state.update { it.copy(emailError = emailError, error = null) }
            return
        }
        _state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = sendPasswordResetCode(email)) {
                is AppResult.Success -> {
                    _state.update { it.copy(isSubmitting = false) }
                    _effects.send(ForgotPasswordEffect.NavigateToResetPassword(EmailValidator.normalize(email)))
                }
                is AppResult.Failure -> _state.update { it.copy(isSubmitting = false, error = result.error) }
            }
        }
    }
}
