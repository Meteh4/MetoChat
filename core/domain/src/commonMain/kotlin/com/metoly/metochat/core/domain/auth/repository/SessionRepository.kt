@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.flow.StateFlow

/** Observes and ends the current session. */
public interface SessionRepository {

    public val authState: StateFlow<AuthState>

    public suspend fun signOut(): EmptyResult<AuthError>

    /**
     * Sends a one-time reauthentication code to the signed-in user's verified email address
     * (used before irreversible actions such as account deletion, ADR 0036).
     */
    public suspend fun sendReauthenticationCode(): EmptyResult<AuthError>
}
