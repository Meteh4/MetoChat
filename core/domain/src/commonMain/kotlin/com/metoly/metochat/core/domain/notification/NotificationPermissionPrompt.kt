package com.metoly.metochat.core.domain.notification

/** One install-wide request, not one request per login/account. Manual settings remain available. */
public interface NotificationPermissionPrompt {
    /** Atomically claim the first automatic prompt; record it before opening the OS dialog. */
    public fun claimAutomaticRequest(): Boolean

    /** A manual request from Settings also counts, so the app does not immediately prompt again. */
    public fun markRequested()
}
