@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlinx.coroutines.flow.Flow

/** Sign-in with third-party identity providers (Google, Apple). */
public interface SocialAuthRepository {

    /**
     * Signs in with [provider], preferring the platform's native UI:
     * - **Native** (Google on Android/iOS, Apple on iOS): suspends until the user finishes; on success
     *   the session is already active. Dismissing the native UI returns success without a session.
     * - **Browser fallback** (Apple on Android, desktop, unconfigured providers): returns as soon as the
     *   browser is opened; the session arrives later through the auth redirect and is observed via
     *   [SessionRepository], errors via [externalAuthErrors].
     */
    public suspend fun signInWith(provider: SocialProvider): EmptyResult<AuthError>

    /** Errors reported asynchronously by the browser OAuth redirect (e.g. the user denied consent). */
    public val externalAuthErrors: Flow<AuthError>
}
