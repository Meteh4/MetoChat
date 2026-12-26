@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/** Errors of notification preferences and device registration. Mapped in `core:data`. */
@Serializable
public sealed interface NotificationError {

    @Serializable
    public data object SessionExpired : NotificationError

    @Serializable
    public data object Network : NotificationError

    /** The server refused the device (e.g. a malformed push target). */
    @Serializable
    public data object InvalidDevice : NotificationError

    @Serializable
    public data object Unknown : NotificationError
}
