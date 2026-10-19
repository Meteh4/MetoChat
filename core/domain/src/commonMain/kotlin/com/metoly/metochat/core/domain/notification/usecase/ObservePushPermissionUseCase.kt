@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.PushPermission
import kotlinx.coroutines.flow.Flow

/** Whether this installation may show notifications right now. */
public class ObservePushPermissionUseCase(private val messaging: PushMessaging) {
    public operator fun invoke(): Flow<PushPermission> = messaging.observePermission()
}
