@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth.nativesignin

import com.metoly.metochat.core.model.auth.SocialProvider

/**
 * Used on platforms without a native sign-in SDK (desktop JVM). Every provider goes through the
 * system browser with a loopback redirect and PKCE, as recommended by RFC 8252 (OAuth for native apps).
 */
internal object UnsupportedNativeIdTokenSource : NativeIdTokenSource {
    override fun isAvailable(provider: SocialProvider): Boolean = false
    override suspend fun requestIdToken(provider: SocialProvider): NativeIdTokenResult = NativeIdTokenResult.Unavailable
    override suspend fun signOut(): Unit = Unit
}
