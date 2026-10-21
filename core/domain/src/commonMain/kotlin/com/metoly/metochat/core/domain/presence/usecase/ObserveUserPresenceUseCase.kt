@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.usecase

import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/** Observes privacy-filtered online status and `last_seen_at` for [userId] (ADR 0039). */
public class ObserveUserPresenceUseCase(private val repository: PresenceRepository) {
    public operator fun invoke(userId: UserId): Flow<UserPresence> =
        repository.observeUserPresence(userId)
}
