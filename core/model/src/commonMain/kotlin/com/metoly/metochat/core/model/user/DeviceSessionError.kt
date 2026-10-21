@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/**
 * Errors of listing devices, registering this installation, or signing a device out (ADR 0038).
 */
@Serializable
public sealed interface DeviceSessionError {

    /**
     * The session this app holds is no longer valid: it was signed out from another device, or the
     * server restarted it (`MC028`). The app clears its local session, because a device signed out
     * elsewhere must not keep showing or writing anything.
     */
    @Serializable
    public data object SessionEnded : DeviceSessionError

    /** The device to sign out is no longer a live session of this account (`MC029`). */
    @Serializable
    public data object NotFound : DeviceSessionError

    /** The access token itself is gone or expired (`MC401`). */
    @Serializable
    public data object SessionExpired : DeviceSessionError

    @Serializable
    public data object Network : DeviceSessionError

    @Serializable
    public data object Unknown : DeviceSessionError
}
