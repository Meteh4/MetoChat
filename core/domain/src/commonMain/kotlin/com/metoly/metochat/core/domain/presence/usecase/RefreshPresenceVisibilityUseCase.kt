@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility

/** Refreshes the signed-in user's presence visibility from the server (ADR 0039). */
public class RefreshPresenceVisibilityUseCase(private val repository: PresenceRepository) {
    public suspend operator fun invoke(): AppResult<PresenceVisibility, PresenceError> =
        repository.refreshOwnVisibility()
}
