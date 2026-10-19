@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.flow.StateFlow

public class ObserveAuthStateUseCase(private val sessionRepository: SessionRepository) {
    public operator fun invoke(): StateFlow<AuthState> = sessionRepository.authState
}
