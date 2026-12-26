@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences

/** Stores the notification preferences of the signed-in user (online only). */
public class UpdateNotificationPreferencesUseCase(private val repository: NotificationRepository) {
    public suspend operator fun invoke(preferences: NotificationPreferences): EmptyResult<NotificationError> =
        repository.updatePreferences(preferences)
}
