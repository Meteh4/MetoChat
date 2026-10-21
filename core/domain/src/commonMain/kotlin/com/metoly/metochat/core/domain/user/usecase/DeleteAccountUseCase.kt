@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.model.user.AccountDeletionError

/**
 * Validates the user's email confirmation and one-time reauthentication code, executes the
 * `delete_account` RPC orchestrator, and ends the local session so `SessionLocalDataOwner`
 * erases all cached tables and files on the device (ADR 0036).
 */
public class DeleteAccountUseCase(
    private val profileRepository: ProfileRepository,
    private val sessionRepository: SessionRepository,
) {
    public suspend operator fun invoke(
        email: String,
        currentAccountEmail: String?,
        code: String,
    ): EmptyResult<AccountDeletionError> {
        val normalizedEmail = EmailValidator.normalize(email)
        EmailValidator.validate(normalizedEmail)?.let { error ->
            return AppResult.Failure(AccountDeletionError.InvalidEmail(error))
        }
        val expectedEmail = currentAccountEmail?.let(EmailValidator::normalize).orEmpty()
        if (expectedEmail.isEmpty() || !normalizedEmail.equals(expectedEmail, ignoreCase = true)) {
            return AppResult.Failure(AccountDeletionError.EmailMismatch)
        }
        val normalizedCode = OtpCodeValidator.normalize(code)
        OtpCodeValidator.validate(normalizedCode)?.let { error ->
            return AppResult.Failure(AccountDeletionError.InvalidCode(error))
        }

        val result = profileRepository.deleteAccount(email = normalizedEmail, code = normalizedCode)
        if (result is AppResult.Success) {
            sessionRepository.signOut()
        }
        return result
    }
}
