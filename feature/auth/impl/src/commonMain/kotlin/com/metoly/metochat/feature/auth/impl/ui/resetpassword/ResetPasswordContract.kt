@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.resetpassword

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.ConfirmPasswordValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class ResetPasswordUiState(
    val email: String,
    /** `true` once the recovery code was accepted; only the new password is needed then. */
    val codeVerified: Boolean = false,
    val codeError: CodeValidationError? = null,
    val passwordError: PasswordValidationError? = null,
    val confirmPasswordError: ConfirmPasswordValidationError? = null,
    val isSubmitting: Boolean = false,
    val isResending: Boolean = false,
    val resendCooldownSeconds: Int = 0,
    val codeResent: Boolean = false,
    val error: AuthError? = null,
)

@Serializable
internal sealed interface ResetPasswordAction {

    @Serializable
    data class Submit(val code: String, val password: String, val confirmPassword: String) : ResetPasswordAction

    @Serializable
    data object ResendClicked : ResetPasswordAction

    @Serializable
    data object CodeEdited : ResetPasswordAction

    @Serializable
    data object PasswordEdited : ResetPasswordAction

    @Serializable
    data object ConfirmPasswordEdited : ResetPasswordAction

    @Serializable
    data object ErrorDismissed : ResetPasswordAction
}
