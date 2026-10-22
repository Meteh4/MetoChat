@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.notification.DesktopNotification
import kotlinx.coroutines.flow.StateFlow

/**
 * Shows a native desktop notification on the platform that supports it.
 *
 * Only the desktop (JVM) implementation is provided; Android and iOS show notifications through
 * their own OS push channels and never through this service.
 */
public interface DesktopNotificationService {

    /** Shows [notification] as a native OS notification. Safe to call from any dispatcher. */
    public suspend fun show(notification: DesktopNotification)

    /** The deep link left by the last shown notification, waiting to be opened when the window regains focus. */
    public val pendingDeepLink: StateFlow<String?>

    /** Returns and clears the pending deep link, if any. */
    public fun takePendingDeepLink(): String?
}
