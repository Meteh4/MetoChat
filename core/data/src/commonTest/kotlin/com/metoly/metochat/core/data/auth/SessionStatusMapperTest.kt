@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import io.github.jan.supabase.auth.status.RefreshFailureCause
import io.github.jan.supabase.auth.status.SessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionStatusMapperTest {

    private val user = AuthUser(id = "user-1", email = "user@example.com")
    private val refreshFailure =
        SessionStatus.RefreshFailure(RefreshFailureCause.NetworkError(IllegalStateException("offline")))

    @Test
    fun initializingMapsToLoading() {
        assertEquals(AuthState.Loading, SessionStatus.Initializing.toAuthState(AuthState.SignedOut, false))
    }

    @Test
    fun notAuthenticatedMapsToSignedOut() {
        assertEquals(
            AuthState.SignedOut,
            SessionStatus.NotAuthenticated(isSignOut = true).toAuthState(AuthState.SignedIn(user), false),
        )
    }

    @Test
    fun refreshFailureKeepsTheSignedInUser() {
        val signedIn = AuthState.SignedIn(user)
        assertEquals(signedIn, refreshFailure.toAuthState(signedIn, false))
    }

    @Test
    fun refreshFailureOnColdStartKeepsLoading() {
        // The stored session is still the user's; signing out here would erase the device database.
        assertEquals(AuthState.Loading, refreshFailure.toAuthState(AuthState.Loading, false))
    }

    @Test
    fun refreshFailureAfterSignOutStaysSignedOut() {
        assertEquals(AuthState.SignedOut, refreshFailure.toAuthState(AuthState.SignedOut, false))
    }
}
