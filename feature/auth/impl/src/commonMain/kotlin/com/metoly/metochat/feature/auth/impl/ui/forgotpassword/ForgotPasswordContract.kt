@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.forgotpassword

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.validation.EmailValidationError
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class ForgotPasswordUiState(
    val emailError: EmailValidationError? = null,
    val isSubmitting: Boolean = false,
    val error: AuthError? = null,
)

@Serializable
internal sealed interface ForgotPasswordAction {

    @Serializable
    data class Submit(val email: String) : ForgotPasswordAction

    @Serializable
    data object EmailEdited : ForgotPasswordAction

    @Serializable
    data object ErrorDismissed : ForgotPasswordAction
}

@Serializable
internal sealed interface ForgotPasswordEffect {

    @Serializable
    data class NavigateToResetPassword(val email: String) : ForgotPasswordEffect
}
