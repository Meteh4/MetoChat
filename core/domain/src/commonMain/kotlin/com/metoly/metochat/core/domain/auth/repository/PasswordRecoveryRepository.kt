@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.auth.AuthError

/** OTP based password recovery: send code -> verify code -> set new password. */
public interface PasswordRecoveryRepository {

    public suspend fun sendRecoveryCode(email: String): EmptyResult<AuthError>

    /** Verifies the code; on success the state becomes [com.metoly.metochat.core.model.auth.AuthState.PasswordRecovery]. */
    public suspend fun verifyRecoveryCode(email: String, code: String): EmptyResult<AuthError>

    /** Sets the new password and completes recovery (state becomes SignedIn). */
    public suspend fun updatePassword(newPassword: String): EmptyResult<AuthError>

    /** Abandons recovery and discards the temporary session. */
    public suspend fun cancelRecovery(): EmptyResult<AuthError>
}
