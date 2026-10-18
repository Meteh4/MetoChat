@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.signin

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import com.metoly.metochat.core.model.validation.EmailValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class SignInUiState(
    val emailError: EmailValidationError? = null,
    val passwordError: PasswordValidationError? = null,
    val isSubmitting: Boolean = false,
    val socialInProgress: SocialProvider? = null,
    val error: AuthError? = null,
) {
    val isBusy: Boolean get() = isSubmitting || socialInProgress != null
}

@Serializable
internal sealed interface SignInAction {

    @Serializable
    data class Submit(val email: String, val password: String) : SignInAction

    @Serializable
    data class SocialSignInClicked(val provider: SocialProvider) : SignInAction

    @Serializable
    data object EmailEdited : SignInAction

    @Serializable
    data object PasswordEdited : SignInAction

    @Serializable
    data object ErrorDismissed : SignInAction
}

@Serializable
internal sealed interface SignInEffect {

    /** The account exists but its email is unconfirmed; a fresh code has been requested. */
    @Serializable
    data class NavigateToVerifyEmail(val email: String) : SignInEffect
}
