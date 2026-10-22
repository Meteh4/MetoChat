@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.ui.notification.desktopTrayLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform

/**
 * Describes the desktop tray's menu once, from the entry point that owns the window (ADR 0042 §6).
 *
 * The words belong to the UI layer, which owns the compose resources, and the quit action belongs to
 * the shell, which owns the process; this function is the seam between the two. Resolving the labels
 * suspends, so it happens on the application scope — the menu is built when the tray icon appears,
 * not here.
 *
 * Doing nothing is a valid outcome: on a desktop without a notification area there is no tray to
 * describe.
 */
fun configureDesktopTray(onQuit: () -> Unit) {
    val koin = KoinPlatform.getKoinOrNull() ?: return
    val notifications = koin.getOrNull<DesktopNotificationService>() ?: return
    val scope = runCatching { koin.get<CoroutineScope>(named(APPLICATION_SCOPE)) }.getOrNull() ?: return
    scope.launch { notifications.configureTray(labels = desktopTrayLabels(), onQuit = onQuit) }
}
