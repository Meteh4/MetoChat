@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.usecase

import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.presence.PresenceVisibility
import kotlinx.coroutines.flow.StateFlow

/** Observes the signed-in user's own presence visibility setting (ADR 0039). */
public class ObservePresenceVisibilityUseCase(private val repository: PresenceRepository) {
    public operator fun invoke(): StateFlow<PresenceVisibility> = repository.observeOwnVisibility()
}
