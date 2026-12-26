@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.verifyemail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ResendSignUpCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.VerifySignUpCodeUseCase
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.feature.auth.impl.ui.common.blocksResend
import com.metoly.metochat.feature.auth.impl.ui.common.launchCooldown
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Confirms a new account with the emailed OTP. On success Supabase issues a session and the app
 * root switches to the main graph automatically.
 */
internal class VerifyEmailViewModel(
    email: String,
    codeJustSent: Boolean,
    private val verifySignUpCode: VerifySignUpCodeUseCase,
    private val resendSignUpCode: ResendSignUpCodeUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(VerifyEmailUiState(email = email, codeJustSent = codeJustSent))
    val state: StateFlow<VerifyEmailUiState> = _state.asStateFlow()

    private var cooldownJob: Job? = null

    init {
        // Supabase rejects another email for the same address within 60 s of the sign-up email.
        if (codeJustSent) startCooldown()
    }

    fun onAction(action: VerifyEmailAction) {
        when (action) {
            is VerifyEmailAction.Submit -> submit(action.code)
            VerifyEmailAction.ResendClicked -> resend()
            VerifyEmailAction.CodeEdited -> _state.update {
                it.copy(codeError = null, error = it.error.takeUnless { error -> error == AuthError.InvalidOrExpiredCode })
            }
            VerifyEmailAction.ErrorDismissed -> _state.update { it.copy(error = null) }
        }
    }

    private fun submit(code: String) {
        val current = _state.value
        if (current.isSubmitting) return
        val codeError = OtpCodeValidator.validate(code)
        if (codeError != null) {
            _state.update { it.copy(codeError = codeError, error = null) }
            return
        }
        _state.update { it.copy(isSubmitting = true, error = null, codeResent = false) }
        viewModelScope.launch {
            val result = verifySignUpCode(current.email, code)
            _state.update {
                it.copy(isSubmitting = false, error = (result as? AppResult.Failure)?.error)
            }
        }
    }

    private fun resend() {
        val current = _state.value
        if (current.isResending || current.resendCooldownSeconds > 0) return
        _state.update { it.copy(isResending = true, error = null, codeResent = false) }
        viewModelScope.launch {
            when (val result = resendSignUpCode(current.email)) {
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
}
