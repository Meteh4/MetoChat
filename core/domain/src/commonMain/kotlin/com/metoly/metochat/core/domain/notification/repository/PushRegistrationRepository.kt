@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.repository

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.notification.NotificationError

/**
 * Keeps this installation's row in `device_tokens` in line with reality: the target is registered
 * while somebody is signed in and notifications are possible, and removed when the permission is
 * gone. Whether a notification is then actually sent is the server's decision — it knows the
 * preferences, the mutes and the devices.
 */
public interface PushRegistrationRepository {

    /**
     * Registers the current push target for the signed-in user or removes it when this installation
     * may not receive anything, and re-reads the platform's permission. Called at startup, when the
     * connection returns, when the platform delivers a new target and when the app comes forward.
     */
    public suspend fun sync(): EmptyResult<NotificationError>

    /** Forgets this installation's push target (sign-out, permission revoked). */
    public suspend fun removeCurrentTarget(): EmptyResult<NotificationError>
}
