@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.model.auth.AuthError

public class CancelPasswordRecoveryUseCase(private val repository: PasswordRecoveryRepository) {
    public suspend operator fun invoke(): EmptyResult<AuthError> = repository.cancelRecovery()
}
