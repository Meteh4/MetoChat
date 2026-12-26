@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.serialization.Serializable

/** Which navigation graph the app shows. Each graph has its own back stack. */
@Serializable
internal enum class RootState {
    /** Restoring the session; nothing interactive is shown. */
    Loading,

    /** Signed out, or finishing a password recovery. */
    Auth,

    /** Signed in. */
    Main,
}

internal fun AuthState.toRootState(): RootState = when (this) {
    AuthState.Loading -> RootState.Loading
    AuthState.SignedOut, is AuthState.PasswordRecovery -> RootState.Auth
    is AuthState.SignedIn -> RootState.Main
}
