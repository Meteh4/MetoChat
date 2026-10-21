@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun themePreferenceResolvesDarkFlagAndWindowOverride() {
        assertNull(ThemePreference.System.darkThemeOverride)
        assertFalse(ThemePreference.System.resolveDarkTheme(systemDark = false))
        assertTrue(ThemePreference.System.resolveDarkTheme(systemDark = true))

        assertEquals(false, ThemePreference.Light.darkThemeOverride)
        assertFalse(ThemePreference.Light.resolveDarkTheme(systemDark = false))
        assertFalse(ThemePreference.Light.resolveDarkTheme(systemDark = true))

        assertEquals(true, ThemePreference.Dark.darkThemeOverride)
        assertTrue(ThemePreference.Dark.resolveDarkTheme(systemDark = false))
        assertTrue(ThemePreference.Dark.resolveDarkTheme(systemDark = true))
    }
}
