@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.nativesignin

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenResult
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Adapts the callback based Swift [IosNativeSignInBridge] to the suspending [NativeIdTokenSource]. */
internal class IosNativeIdTokenSource(
    private val bridge: IosNativeSignInBridge,
) : NativeIdTokenSource {

    private val log = Logger.withTag("IosNativeIdTokenSource")

    override fun isAvailable(provider: SocialProvider): Boolean = when (provider) {
        SocialProvider.Google -> bridge.isGoogleSignInAvailable()
        SocialProvider.Apple -> bridge.isAppleSignInAvailable()
    }

    override suspend fun requestIdToken(provider: SocialProvider): NativeIdTokenResult =
        // UIKit / AuthenticationServices must be driven from the main thread.
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val callback = IosNativeSignInCallback { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                when (provider) {
                    SocialProvider.Google -> bridge.signInWithGoogle(callback)
                    SocialProvider.Apple -> bridge.signInWithApple(callback)
                }
            }
        }

    override suspend fun signOut() {
        withContext(Dispatchers.Main) {
            runCatching { bridge.signOutFromGoogle() }
                .onFailure { log.w(it) { "Google sign-out failed" } }
        }
    }
}
