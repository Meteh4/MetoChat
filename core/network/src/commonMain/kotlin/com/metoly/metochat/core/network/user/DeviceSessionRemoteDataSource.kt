@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.user.dto.DeviceSessionDto
import kotlinx.coroutines.flow.Flow

/**
 * The account's signed-in devices, and ending their sessions (ADR 0038).
 *
 * Everything is a database RPC: the browser of GoTrue sessions never leaves the database, and each
 * call re-checks the caller's own GoTrue session (a device signed out elsewhere gets `MC028`).
 * Failures are thrown as Supabase/Ktor exceptions; `core:data` maps them to domain errors.
 */
public interface DeviceSessionRemoteDataSource {

    /** The account's live sessions, the current one first (ADR 0038). */
    public suspend fun listDeviceSessions(): List<DeviceSessionDto>

    /** Registers (or renames) this installation's row for its own session. */
    public suspend fun registerDeviceSession(
        deviceId: String,
        deviceName: String,
        platform: String,
        osVersion: String?,
        appVersion: String?,
    )

    /** Records that this session is still in use; the database throttles the write itself. */
    public suspend fun touchDeviceSession()

    /** Ends one session: its refresh-token family is revoked and the GoTrue session deleted. */
    public suspend fun revokeDeviceSession(deviceSessionId: String)

    /** Ends every other session of this account and returns how many were ended. */
    public suspend fun revokeOtherDeviceSessions(): Int

    /**
     * Signals that the list changed for [userId]: a device signed in or out, here or elsewhere.
     * Re-emits on every (re)subscribe, so changes missed while offline are reconciled too.
     */
    public fun observeDeviceSessionSignals(userId: String): Flow<Unit>
}
