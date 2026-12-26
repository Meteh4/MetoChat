@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.flow.StateFlow

/** Observes and ends the current session. */
public interface SessionRepository {

    public val authState: StateFlow<AuthState>

    /**
     * Ends the current session on this device.
     *
     * The local clear is unconditional: an unreachable backend never keeps a signed-in installation signed in
     * (P02-030). The remote half is best effort, and its failure is deliberately not surfaced here — there is no
     * retry a person can act on while they are already out of the app, and the reachable place for "that device
     * could not be signed out" is the Devices screen, which owns the other sessions (P02-029 keeps the two
     * operations apart; P02-054 keeps the two list semantics apart).
     *
     * So a caller must not report that the server session was revoked (P02-031): it cannot know that. The
     * [EmptyResult] this returns is a flattening of the local outcome, not a promise about the server.
     */
    public suspend fun signOut(): EmptyResult<AuthError>

    /**
     * Sends a one-time reauthentication code to the signed-in user's verified email address
     * (used before irreversible actions such as account deletion, ADR 0036).
     */
    public suspend fun sendReauthenticationCode(): EmptyResult<AuthError>
}
