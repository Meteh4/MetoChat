package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class ConversationsUiState(
    val displayName: String? = null,
    val email: String? = null,
    val isSigningOut: Boolean = false,
)

@Serializable
internal sealed interface ConversationsAction {

    @Serializable
    data object SignOutClicked : ConversationsAction
}
