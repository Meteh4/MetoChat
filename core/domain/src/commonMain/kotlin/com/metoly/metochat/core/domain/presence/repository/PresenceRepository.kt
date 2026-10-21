@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * Presence leases (`isOnline` + `lastSeenAt`) and audience privacy settings (ADR 0039).
 */
public interface PresenceRepository {

    /** Currently online users that the signed-in user is permitted to observe. */
    public fun observeOnlineUserIds(): Flow<Set<UserId>>

    /**
     * Live online status and `last_seen_at` timestamp for [userId], filtered server-side by
     * visibility, reciprocity, and blocks.
     */
    public fun observeUserPresence(userId: UserId): Flow<UserPresence> =
        observeOnlineUserIds().map { onlineIds ->
            UserPresence(userId = userId, isOnline = userId in onlineIds, lastSeenAt = null)
        }

    /** The signed-in user's own presence visibility preference. */
    public fun observeOwnVisibility(): StateFlow<PresenceVisibility> = DefaultOwnVisibility

    /** Refreshes the signed-in user's presence visibility from the server. */
    public suspend fun refreshOwnVisibility(): AppResult<PresenceVisibility, PresenceError> =
        AppResult.Success(observeOwnVisibility().value)

    /** Updates who may see the signed-in user's online and last-seen status. */
    public suspend fun setOwnVisibility(
        visibility: PresenceVisibility,
    ): EmptyResult<PresenceError> = AppResult.Success(Unit)

    /** Marks the signed-in user offline immediately (for example right before signing out). */
    public suspend fun disconnect(): EmptyResult<PresenceError> = AppResult.Success(Unit)

    private companion object {
        val DefaultOwnVisibility: StateFlow<PresenceVisibility> =
            MutableStateFlow(PresenceVisibility.Default)
    }
}
