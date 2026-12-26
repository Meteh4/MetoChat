@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.usecase

import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

public class ObserveOnlineUsersUseCase(private val repository: PresenceRepository) {
    public operator fun invoke(): Flow<Set<UserId>> = repository.observeOnlineUserIds()
}
