@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import kotlinx.coroutines.flow.Flow

/** Notification preferences of the signed-in user, live-updated while collected. */
public class ObserveNotificationPreferencesUseCase(private val repository: NotificationRepository) {
    public operator fun invoke(): Flow<AppResult<NotificationPreferences, NotificationError>> =
        repository.observePreferences()
}
