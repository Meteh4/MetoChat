@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import kotlin.test.Test
import kotlin.test.assertEquals

class RootStateTest {

    private val user = AuthUser(id = "user-1", email = "user@example.com")

    @Test
    fun authStatesMapToTheRightGraph() {
        assertEquals(RootState.Loading, AuthState.Loading.toRootState())
        assertEquals(RootState.Auth, AuthState.SignedOut.toRootState())
        assertEquals(RootState.Main, AuthState.SignedIn(user).toRootState())
    }

    @Test
    fun passwordRecoveryStaysInTheAuthGraph() {
        assertEquals(RootState.Auth, AuthState.PasswordRecovery(user).toRootState())
    }
}
