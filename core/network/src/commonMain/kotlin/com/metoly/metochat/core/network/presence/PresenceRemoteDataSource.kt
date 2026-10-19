@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.presence

import kotlinx.coroutines.flow.Flow

/** Realtime Presence for online status. */
public interface PresenceRemoteDataSource {

    /**
     * Joins the online-users channel as [userId] and emits the ids of all users currently present
     * (including [userId]). Leaving happens when collection stops.
     */
    public fun onlineUserIds(userId: String): Flow<Set<String>>
}
