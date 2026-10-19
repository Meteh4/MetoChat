@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth.nativesignin

import com.metoly.metochat.core.model.auth.SocialProvider

/**
 * Obtains an OpenID Connect ID token from the platform's **native** sign-in UI
 * (Android Credential Manager, iOS AuthenticationServices / Google Sign-In SDK).
 *
 * The token is exchanged for a Supabase session with the `id_token` grant, so no browser
 * round-trip or deep link is involved. Providers without a native option on the current
 * platform report [isAvailable] = `false`, and the caller falls back to the browser OAuth flow.
 *
 * Implementations generate a fresh random nonce per request, pass its SHA-256 hash to the
 * provider and return the raw value in [NativeIdTokenResult.Success.rawNonce]; Supabase hashes the
 * raw nonce and compares it with the token's `nonce` claim (replay protection).
 */
public interface NativeIdTokenSource {

    /** `true` when [provider] can be handled natively right now (SDK configured, UI host available). */
    public fun isAvailable(provider: SocialProvider): Boolean

    /** Shows the native sign-in UI and suspends until the user finishes or dismisses it. */
    @Suppress("unused") // Used by platform implementations in androidMain and iosMain.
    public suspend fun requestIdToken(provider: SocialProvider): NativeIdTokenResult

    /** Clears cached provider state so the next sign-in shows the account picker again. Never throws. */
    public suspend fun signOut()
}
