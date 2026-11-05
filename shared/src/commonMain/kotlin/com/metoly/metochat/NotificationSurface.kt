@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import com.metoly.metochat.core.model.notification.PushPlatform

/**
 * Where an announcement of a new message is shown while the app is running.
 *
 * Phones collect announcements only when the app is in the foreground; FCM/APNs owns the background
 * and suppresses foreground OS alerts. Desktop also collects while behind other windows, so only
 * there does a native notification replace the in-app banner (ADR 0013/0042, R-NOTIF-1).
 */
internal enum class NotificationSurface {

    /** The in-app banner: the user is already looking at the app. */
    Banner,

    /** The desktop notification area: a banner in an unfocused window would go unseen. */
    NativeNotification,
}

/** The one surface for an announcement; mobile calls this only while on screen. */
internal fun notificationSurfaceOf(platform: PushPlatform, isAppFocused: Boolean): NotificationSurface =
    if (platform != PushPlatform.Desktop || isAppFocused) {
        NotificationSurface.Banner
    } else {
        NotificationSurface.NativeNotification
    }
