package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlinx.coroutines.flow.Flow

/** OAuth sign-in with third-party providers. */
public interface SocialAuthRepository {

    /**
     * Starts the OAuth flow. On mobile this returns as soon as the browser is opened;
     * the session arrives later through the auth deep link and is observed via [SessionRepository].
     */
    public suspend fun signInWith(provider: SocialProvider): EmptyResult<AuthError>

    /** Errors reported asynchronously by the OAuth redirect (e.g. the user denied consent). */
    public val externalAuthErrors: Flow<AuthError>
}
