package com.metoly.metochat.nativesignin

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenResult

/** Result sink handed to Swift. Only the first invocation is delivered; later ones are ignored. */
public class IosNativeSignInCallback internal constructor(
    private val deliver: (NativeIdTokenResult) -> Unit,
) {

    /**
     * @param idToken OIDC ID token from the provider.
     * @param rawNonce The unhashed nonce whose SHA-256 was sent to the provider.
     * @param accessToken Provider access token (Google), `nil` for Apple.
     * @param displayName The user's name when shared (Apple: first authorization only).
     */
    public fun onSuccess(idToken: String, rawNonce: String, accessToken: String?, displayName: String?) {
        deliver(
            NativeIdTokenResult.Success(
                idToken = idToken,
                rawNonce = rawNonce,
                accessToken = accessToken,
                displayName = displayName?.takeIf { it.isNotBlank() },
            ),
        )
    }

    /** The user closed the native sheet. */
    public fun onCancel() {
        deliver(NativeIdTokenResult.Cancelled)
    }

    /** The native flow cannot run right now; the app falls back to the browser OAuth flow. */
    public fun onUnavailable(reason: String) {
        Logger.withTag("IosNativeSignIn").i { "Native sign-in unavailable, using the browser: $reason" }
        deliver(NativeIdTokenResult.Unavailable)
    }

    /** The native flow failed. [message] is logged only, never shown to the user. */
    public fun onError(message: String) {
        deliver(NativeIdTokenResult.Failure(message))
    }
}
