@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.model.notification.NotificationError

/**
 * Brings this installation's device row in line with the current session, permission and preference
 * state: registers the push target or removes it.
 */
public class SyncPushRegistrationUseCase(private val repository: PushRegistrationRepository) {
    public suspend operator fun invoke(): EmptyResult<NotificationError> = repository.sync()
}
