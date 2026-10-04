package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import io.github.jan.supabase.auth.status.SessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionStatusMapperTest {

    private val user = AuthUser(id = "user-1", email = "user@example.com")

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
}
