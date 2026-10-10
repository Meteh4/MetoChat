package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthState
import io.github.jan.supabase.auth.status.SessionStatus

/**
 * Folds the Supabase [SessionStatus] and the local recovery flag into [AuthState].
 *
 * - `RefreshFailure` keeps a signed-in user signed in (Supabase keeps retrying, e.g. while offline);
 *   on a cold start without a confirmed session it falls back to [AuthState.SignedOut] so the user is
 *   never stuck on the splash screen. A later successful refresh moves the state to signed in.
 */
internal fun SessionStatus.toAuthState(previous: AuthState, recoveryInProgress: Boolean): AuthState =
    when (this) {
        SessionStatus.Initializing -> AuthState.Loading
        is SessionStatus.RefreshFailure -> when (previous) {
            is AuthState.SignedIn, is AuthState.PasswordRecovery -> previous
            AuthState.Loading, AuthState.SignedOut -> AuthState.SignedOut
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
