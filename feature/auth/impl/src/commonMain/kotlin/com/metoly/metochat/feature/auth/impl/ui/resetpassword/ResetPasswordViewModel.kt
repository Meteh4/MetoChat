@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.resetpassword

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.CancelPasswordRecoveryUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResetPasswordUseCase
import com.metoly.metochat.core.domain.auth.usecase.SendPasswordResetCodeUseCase
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.feature.auth.impl.ui.common.blocksResend
import com.metoly.metochat.feature.auth.impl.ui.common.launchCooldown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * OTP password recovery: code + new password in a single step.
 *
 * Safety net: if this screen is left (back, cancel, process of leaving the auth graph) while the
 * temporary recovery session is still active, the session is discarded in [onCleared] so a
 * half-finished recovery never turns into a signed-in session.
 */
internal class ResetPasswordViewModel(
    email: String,
    private val observeAuthState: ObserveAuthStateUseCase,
    private val resetPassword: ResetPasswordUseCase,
    private val sendPasswordResetCode: SendPasswordResetCodeUseCase,
    private val cancelPasswordRecovery: CancelPasswordRecoveryUseCase,
    private val applicationScope: CoroutineScope,
) : ViewModel() {

    private val _state = MutableStateFlow(ResetPasswordUiState(email = email))
    val state: StateFlow<ResetPasswordUiState> = _state.asStateFlow()

    private var cooldownJob: Job? = null

    init {
        startCooldown()
        viewModelScope.launch {
            observeAuthState().collect { authState ->
                _state.update { it.copy(codeVerified = authState is AuthState.PasswordRecovery) }
            }
        }
    }

    fun onAction(action: ResetPasswordAction) {
        when (action) {
            is ResetPasswordAction.Submit -> submit(action)
            ResetPasswordAction.ResendClicked -> resend()
            ResetPasswordAction.CodeEdited -> _state.update {
                it.copy(codeError = null, error = it.error.takeUnless { error -> error == AuthError.InvalidOrExpiredCode })
            }
            ResetPasswordAction.PasswordEdited -> _state.update { it.copy(passwordError = null) }
            ResetPasswordAction.ConfirmPasswordEdited -> _state.update { it.copy(confirmPasswordError = null) }
            ResetPasswordAction.ErrorDismissed -> _state.update { it.copy(error = null) }
        }
    }

    private fun submit(form: ResetPasswordAction.Submit) {
        val current = _state.value
        if (current.isSubmitting) return
        val codeError = if (current.codeVerified) null else OtpCodeValidator.validate(form.code)
        val passwordError = PasswordPolicy.validate(form.password)
        val confirmError = PasswordPolicy.validateConfirmation(form.password, form.confirmPassword)
        if (codeError != null || passwordError != null || confirmError != null) {
            _state.update {
                it.copy(
                    codeError = codeError,
                    passwordError = passwordError,
                    confirmPasswordError = confirmError,
                    error = null,
                )
            }
            return
        }
        _state.update { it.copy(isSubmitting = true, error = null, codeResent = false) }
        viewModelScope.launch {
            val result = if (current.codeVerified) {
                resetPassword.updatePassword(form.password)
            } else {
                resetPassword(email = current.email, code = form.code, newPassword = form.password)
            }
            // Success: recovery completes and the app root switches to the main graph.
            _state.update { it.copy(isSubmitting = false, error = (result as? AppResult.Failure)?.error) }
        }
    }

    private fun resend() {
        val current = _state.value
        if (current.codeVerified || current.isResending || current.resendCooldownSeconds > 0) return
        _state.update { it.copy(isResending = true, error = null, codeResent = false) }
        viewModelScope.launch {
            when (val result = sendPasswordResetCode(current.email)) {
                is AppResult.Success -> {
                    _state.update { it.copy(isResending = false, codeResent = true) }
                    startCooldown()
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(isResending = false, error = result.error) }
                    if (result.error.blocksResend()) startCooldown()
                }
            }
        }
    }

    private fun startCooldown() {
        cooldownJob = viewModelScope.launchCooldown(previous = cooldownJob) { remaining ->
            _state.update { it.copy(resendCooldownSeconds = remaining) }
        }
    }

    override fun onCleared() {
        if (observeAuthState().value is AuthState.PasswordRecovery) {
            applicationScope.launch { cancelPasswordRecovery() }
        }
        super.onCleared()
    }
}
