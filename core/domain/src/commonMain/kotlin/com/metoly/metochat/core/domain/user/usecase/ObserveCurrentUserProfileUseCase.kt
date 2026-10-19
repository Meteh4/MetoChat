@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

public class ObserveCurrentUserProfileUseCase(private val repository: UserRepository) {
    public operator fun invoke(): Flow<UserProfile?> = repository.observeCurrentUserProfile()
}
