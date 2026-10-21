@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.user.AccountDeletionError

/**
 * Sends a one-time reauthentication code to the signed-in user's email address to confirm
 * permanent account deletion (ADR 0036).
 */
public class SendAccountDeletionCodeUseCase(
    private val sessionRepository: SessionRepository,
) {
    public suspend operator fun invoke(): EmptyResult<AccountDeletionError> =
        when (val result = sessionRepository.sendReauthenticationCode()) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> AppResult.Failure(result.error.toAccountDeletionError())
        }
}

private fun AuthError.toAccountDeletionError(): AccountDeletionError = when (this) {
    AuthError.RateLimited -> AccountDeletionError.RateLimited
    AuthError.EmailSendLimitReached -> AccountDeletionError.EmailSendLimitReached
    AuthError.EmailDeliveryFailed -> AccountDeletionError.EmailDeliveryFailed
    AuthError.SessionExpired -> AccountDeletionError.SessionExpired
    AuthError.Network -> AccountDeletionError.Network
    else -> AccountDeletionError.Unknown
}
