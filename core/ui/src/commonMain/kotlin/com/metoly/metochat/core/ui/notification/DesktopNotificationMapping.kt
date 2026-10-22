@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import com.metoly.metochat.core.model.notification.DesktopNotification
import com.metoly.metochat.core.model.notification.InAppNotification

/**
 * The same announcement, worded for the system's notification area.
 *
 * The wording comes in as [copy] because it is produced from compose resources, which only a
 * composable can read; keeping the mapping itself a plain function means the identity and the link of
 * a notification can be tested without a composition, a window or an OS (ADR 0042).
 */
public fun InAppNotification.toDesktopNotification(
    copy: MetoNotificationCopy,
    deepLink: String,
): DesktopNotification = DesktopNotification(
    id = id,
    title = copy.title,
    body = copy.body,
    deepLink = deepLink,
    conversationId = conversationId.value,
)
