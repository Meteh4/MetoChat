@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.verifyemail

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.validation.CodeValidationError
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class VerifyEmailUiState(
    val email: String,
    /** False when the user came from sign-in with an unconfirmed account and must request a code. */
    val codeJustSent: Boolean = true,
    val codeError: CodeValidationError? = null,
    val isSubmitting: Boolean = false,
    val isResending: Boolean = false,
    val resendCooldownSeconds: Int = 0,
    val codeResent: Boolean = false,
    val error: AuthError? = null,
)

@Serializable
internal sealed interface VerifyEmailAction {

    @Serializable
    data class Submit(val code: String) : VerifyEmailAction

    @Serializable
    data object ResendClicked : VerifyEmailAction

    @Serializable
    data object CodeEdited : VerifyEmailAction

    @Serializable
    data object ErrorDismissed : VerifyEmailAction
}
