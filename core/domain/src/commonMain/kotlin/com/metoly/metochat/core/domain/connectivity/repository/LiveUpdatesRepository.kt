@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.connectivity.repository

import kotlinx.coroutines.flow.StateFlow

/** The realtime connection that delivers live updates: new messages, typing, chat list changes. */
public interface LiveUpdatesRepository {

    /**
     * `true` while the app is on screen. Notifications use it: pushes are shown while the app is in
     * the background, the in-app banner while it is in the foreground (ADR 0013).
     *
     * It starts as `false` — a process that has not shown a screen yet counts as background, so a
     * push that starts the app while it is closed still becomes a notification.
     */
    public val isAppInForeground: StateFlow<Boolean>

    /**
     * Reports whether the app is in the foreground. Returning after a while in the background
     * renews the connection at once: the platform may have cut it without the app noticing yet.
     */
    public fun setAppInForeground(isInForeground: Boolean)
}
