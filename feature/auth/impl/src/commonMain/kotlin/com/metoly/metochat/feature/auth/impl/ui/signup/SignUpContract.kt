@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.signup

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import com.metoly.metochat.core.model.validation.ConfirmPasswordValidationError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class SignUpUiState(
    val displayNameError: DisplayNameValidationError? = null,
    val emailError: EmailValidationError? = null,
    val passwordError: PasswordValidationError? = null,
    val confirmPasswordError: ConfirmPasswordValidationError? = null,
    val isSubmitting: Boolean = false,
    val socialInProgress: SocialProvider? = null,
    val error: AuthError? = null,
) {
    val isBusy: Boolean get() = isSubmitting || socialInProgress != null
}

@Serializable
internal sealed interface SignUpAction {

    @Serializable
    data class Submit(
        val displayName: String,
        val email: String,
        val password: String,
        val confirmPassword: String,
    ) : SignUpAction

    @Serializable
    data class SocialSignInClicked(val provider: SocialProvider) : SignUpAction

    @Serializable
    data object DisplayNameEdited : SignUpAction

    @Serializable
    data object EmailEdited : SignUpAction

    @Serializable
    data object PasswordEdited : SignUpAction

    @Serializable
    data object ConfirmPasswordEdited : SignUpAction

    @Serializable
    data object ErrorDismissed : SignUpAction
}

@Serializable
internal sealed interface SignUpEffect {

    @Serializable
    data class NavigateToVerifyEmail(val email: String) : SignUpEffect
}
