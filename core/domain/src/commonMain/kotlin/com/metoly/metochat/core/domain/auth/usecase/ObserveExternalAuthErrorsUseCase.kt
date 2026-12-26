@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.model.auth.AuthError
import kotlinx.coroutines.flow.Flow

public class ObserveExternalAuthErrorsUseCase(private val repository: SocialAuthRepository) {
    public operator fun invoke(): Flow<AuthError> = repository.externalAuthErrors
}
