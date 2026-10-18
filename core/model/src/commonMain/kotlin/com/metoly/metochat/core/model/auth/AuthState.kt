@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.auth

import kotlinx.serialization.Serializable

/** App-wide authentication state, derived from the Supabase session status. */
@Serializable
public sealed interface AuthState {

    /** The session is being restored from storage or refreshed. */
    @Serializable
    public data object Loading : AuthState

    @Serializable
    public data object SignedOut : AuthState

    @Serializable
    public data class SignedIn(val user: AuthUser) : AuthState

    /**
     * The user verified a password recovery code and holds a temporary session.
     * Only the "set new password" screen may be shown until recovery is completed or cancelled.
     */
    @Serializable
    public data class PasswordRecovery(val user: AuthUser) : AuthState
}
