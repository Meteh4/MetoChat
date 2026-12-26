@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthState
import io.github.jan.supabase.auth.status.SessionStatus

/**
 * Folds the Supabase [SessionStatus] and the local recovery flag into [AuthState].
 *
 * - `RefreshFailure` is always transient (the network, or a 5xx; Supabase keeps retrying, e.g.
 *   while offline — a revoked refresh token clears the session instead, which is `NotAuthenticated`).
 *   It keeps a signed-in user signed in, and on a cold start it keeps the splash screen: the stored
 *   session is still the user's, and [AuthState.SignedOut] would erase the device database
 *   (`SessionLocalDataOwner`) over a flaky connection. The next successful refresh signs the user in.
 */
internal fun SessionStatus.toAuthState(previous: AuthState, recoveryInProgress: Boolean): AuthState =
    when (this) {
        SessionStatus.Initializing -> AuthState.Loading
        is SessionStatus.RefreshFailure -> when (previous) {
            is AuthState.SignedIn, is AuthState.PasswordRecovery -> previous
            AuthState.Loading -> AuthState.Loading
            AuthState.SignedOut -> AuthState.SignedOut
        }
        is SessionStatus.NotAuthenticated -> AuthState.SignedOut
        is SessionStatus.Authenticated -> {
            val user = session.user?.toAuthUser()
            when {
                user == null -> previous.takeIf { it is AuthState.SignedIn } ?: AuthState.Loading
                recoveryInProgress -> AuthState.PasswordRecovery(user)
                else -> AuthState.SignedIn(user)
            }
        }
    }
