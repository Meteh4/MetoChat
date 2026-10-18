@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlinx.coroutines.flow.Flow

/** Messages of other people, announced while the app is on screen, and they are not being read. */
public class ObserveInAppNotificationsUseCase(private val center: InAppNotificationCenter) {
    public operator fun invoke(): Flow<InAppNotification> = center.observeNotifications()
}
