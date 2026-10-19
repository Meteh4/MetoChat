@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.model.notification.NotificationError

/** Stops delivering pushes to this installation (sign-out, permission revoked). */
public class RemovePushRegistrationUseCase(private val repository: PushRegistrationRepository) {
    public suspend operator fun invoke(): EmptyResult<NotificationError> = repository.removeCurrentTarget()
}
