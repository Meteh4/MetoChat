@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.model.user.DeviceSessionError
import kotlinx.coroutines.flow.StateFlow

/**
 * The account's signed-in devices and their sessions (ADR 0038).
 *
 * The list is online-only: a security screen shows what the server says, never a cached copy
 * (R-OFF-10). The implementation also registers this installation and keeps its heartbeat, so a
 * caller only reads [sessions] and asks for [refresh] when a screen opens.
 */
public interface DeviceSessionRepository {

    /** The last list the server sent, current device first; `null` until the first answer. */
    public val sessions: StateFlow<List<DeviceSession>?>

    /** Fetches the list again. */
    public suspend fun refresh(): EmptyResult<DeviceSessionError>

    /**
     * Ends one session; a session that is already gone counts as ended. When the ended session is
     * this device's own, the implementation notices on the list that follows (`MC028`) and ends
     * the local session too, so the caller does not have to know which row it is.
     */
    public suspend fun revoke(deviceSessionId: String): EmptyResult<DeviceSessionError>

    /**
     * Ends every other session and returns how many were ended. That number is the server's
     * answer, not the length of [sessions]: a device that signed in after the list was fetched is
     * ended too, and one that signed out on its own is not. Screens phrase the result as what
     * happened, never as a count of the rows they had shown.
     */
    public suspend fun revokeOthers(): AppResult<Int, DeviceSessionError>
}
