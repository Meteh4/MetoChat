@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.presence.repository

import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/** Online status of users. */
public interface PresenceRepository {

    /**
     * Ids of the users that are currently online. While collected, the signed-in user is also
     * announced as online; collection stopping (e.g. the app going to the background) ends that.
     */
    public fun observeOnlineUserIds(): Flow<Set<UserId>>
}
