@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.notification.DesktopNotification
import com.metoly.metochat.core.model.notification.DesktopTrayLabels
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

    /**
     * Describes the tray menu: its words (resolved from the app's resources by the UI layer, because
     * the operating system draws the menu) and the action behind **Quit**, which only the shell that
     * owns the window can perform (ADR 0042 §6). Platforms without a tray ignore it.
     */
    public fun configureTray(labels: DesktopTrayLabels, onQuit: () -> Unit) {
        // Nothing to do where there is no tray.
    }
}
