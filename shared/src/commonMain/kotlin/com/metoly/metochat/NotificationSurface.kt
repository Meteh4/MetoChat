@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

/**
 * Where one announcement of a new message is shown on Desktop.
 *
 * Exactly one of the two, per message: the surface that can reach the user is the one that speaks
 * (ADR 0042, R-NOTIF-1). Two surfaces answering one message is worse than either alone.
 */
internal enum class NotificationSurface {

    /** The in-app banner: the window is in front, so the user is already looking at the app. */
    Banner,

    /** The system's notification area: a banner in an unfocused window is a message nobody sees. */
    NativeNotification,
}

/**
 * The surface of an announcement, from whether the application is in front.
 *
 * It is a plain function so the rule can be tested without a window, a composition or an OS; the
 * shell only decides whether it is on a desktop at all (Android and iOS keep their OS push).
 */
internal fun notificationSurfaceOf(isAppFocused: Boolean): NotificationSurface =
    if (isAppFocused) NotificationSurface.Banner else NotificationSurface.NativeNotification
