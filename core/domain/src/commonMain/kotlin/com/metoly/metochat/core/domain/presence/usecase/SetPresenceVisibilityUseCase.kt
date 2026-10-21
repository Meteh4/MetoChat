@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility

/** Updates who may see the signed-in user's online and last-seen status (ADR 0039). */
public class SetPresenceVisibilityUseCase(private val repository: PresenceRepository) {
    public suspend operator fun invoke(
        visibility: PresenceVisibility,
    ): EmptyResult<PresenceError> = repository.setOwnVisibility(visibility)
}
