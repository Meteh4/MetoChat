package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthError

public class SignOutUseCase(private val sessionRepository: SessionRepository) {
    public suspend operator fun invoke(): EmptyResult<AuthError> = sessionRepository.signOut()
}
