@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SignUpResult

/** Email + password authentication with email OTP confirmation. */
public interface EmailAuthRepository {

    public suspend fun signIn(email: String, password: String): EmptyResult<AuthError>

    public suspend fun signUp(
        email: String,
        password: String,
        displayName: String,
    ): AppResult<SignUpResult, AuthError>

    public suspend fun verifySignUpCode(email: String, code: String): EmptyResult<AuthError>

    public suspend fun resendSignUpCode(email: String): EmptyResult<AuthError>
}
