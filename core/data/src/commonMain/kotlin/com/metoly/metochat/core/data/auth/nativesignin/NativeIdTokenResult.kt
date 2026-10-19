@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth.nativesignin

import kotlinx.serialization.Serializable

/** Outcome of [NativeIdTokenSource.requestIdToken]. */
@Serializable
public sealed interface NativeIdTokenResult {

    /**
     * @property idToken OIDC ID token issued by the provider.
     * @property rawNonce Unhashed nonce; its SHA-256 hash is embedded in [idToken].
     * @property accessToken Provider access token, required by Supabase when the ID token has an `at_hash` claim.
     * @property displayName User's name, if the provider shared it. Apple sends it only on the very first
     * authorization and never puts it in the ID token, so it must be persisted right away.
     */
    @Serializable
    public data class Success(
        val idToken: String,
        val rawNonce: String,
        val accessToken: String? = null,
        val displayName: String? = null,
    ) : NativeIdTokenResult {
        // Never leak tokens into logs.
        override fun toString(): String = "Success(idToken=***, rawNonce=***, hasAccessToken=${accessToken != null})"
    }

    /** The user dismissed the native UI. Not an error: nothing is shown. */
    @Serializable
    public data object Cancelled : NativeIdTokenResult

    /** No native option at runtime (e.g. no Google Play services); the browser OAuth flow is used instead. */
    @Serializable
    public data object Unavailable : NativeIdTokenResult

    /** The native flow failed; [message] is for logs only. */
    @Serializable
    public data class Failure(val message: String) : NativeIdTokenResult
}
