package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** @property nickname the handle including the "@" prefix, once the profile has loaded. */
@Immutable
@Serializable
internal data class ProfileUiState(
    val nickname: String? = null,
    val fullName: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val isSigningOut: Boolean = false,
)

@Serializable
internal sealed interface ProfileAction {

    @Serializable
    data object SignOutClicked : ProfileAction
}

@Serializable
internal sealed interface ProfileEffect {

    @Serializable
    data object SignOutFailed : ProfileEffect
}
