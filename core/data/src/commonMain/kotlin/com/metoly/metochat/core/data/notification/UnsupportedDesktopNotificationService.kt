@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.notification.DesktopNotification
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The desktop notification service of the platforms that already have an OS notification channel of
 * their own (Android, iOS): they announce a message through push, so this is never asked to show
 * anything and has nothing to leave behind (ADR 0042).
 */
internal object UnsupportedDesktopNotificationService : DesktopNotificationService {

    override val pendingDeepLink: MutableStateFlow<String?> = MutableStateFlow(null)

    override suspend fun show(notification: DesktopNotification) {
        Logger.withTag("DesktopNotification")
            .w { "Asked to show a desktop notification on a platform without a desktop notification area; ignoring." }
    }

    override fun takePendingDeepLink(): String? = null
}
