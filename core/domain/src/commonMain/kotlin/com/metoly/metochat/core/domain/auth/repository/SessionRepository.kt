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
}
