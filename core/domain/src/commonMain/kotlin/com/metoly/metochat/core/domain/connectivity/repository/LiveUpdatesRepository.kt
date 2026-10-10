package com.metoly.metochat.core.domain.connectivity.repository

/** The realtime connection that delivers live updates: new messages, typing, chat list changes. */
public interface LiveUpdatesRepository {

    /**
     * Reports whether the app is in the foreground. Returning after a while in the background
     * renews the connection at once: the platform may have cut it without the app noticing yet.
     */
    public fun setAppInForeground(isInForeground: Boolean)
}
