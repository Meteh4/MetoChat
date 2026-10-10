package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * @property nickname the handle including the "@" prefix, once the profile has loaded.
 * @property isSignOutConfirmationVisible logging out is confirmed first: it is easy to hit and
 * costs a new sign-in (and the offline cache) to undo.
 */
@Immutable
@Serializable
internal data class ProfileUiState(
    val nickname: String? = null,
    val fullName: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val isSigningOut: Boolean = false,
    val isSignOutConfirmationVisible: Boolean = false,
)

@Serializable
internal sealed interface ProfileAction {

    /** Asks for confirmation. */
    @Serializable
    data object SignOutClicked : ProfileAction

    @Serializable
    data object SignOutConfirmed : ProfileAction

    @Serializable
    data object SignOutDismissed : ProfileAction
}

@Serializable
internal sealed interface ProfileEffect {

    @Serializable
    data object SignOutFailed : ProfileEffect
}
