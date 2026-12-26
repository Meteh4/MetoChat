@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.model.auth.AuthError

/**
 * Verifies the recovery code and sets the new password in one user action.
 * If the password update fails after a successful verification, the user stays in
 * [com.metoly.metochat.core.model.auth.AuthState.PasswordRecovery] and can retry [updatePassword].
 */
public class ResetPasswordUseCase(private val repository: PasswordRecoveryRepository) {

    public suspend operator fun invoke(email: String, code: String, newPassword: String): EmptyResult<AuthError> {
        val verification = repository.verifyRecoveryCode(
            email = EmailValidator.normalize(email),
            code = OtpCodeValidator.normalize(code),
        )
        if (verification is AppResult.Failure) return verification
        return repository.updatePassword(newPassword)
    }

    public suspend fun updatePassword(newPassword: String): EmptyResult<AuthError> =
        repository.updatePassword(newPassword)
}
