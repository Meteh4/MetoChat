@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

/** Public user profiles. */
public interface UserRepository {

    /**
     * Profile of the signed-in user, stored on the device (shown offline too) and refreshed while
     * online. Emits `null` while signed out and until the profile is stored for the first time;
     * re-emits whenever the session or the stored profile changes.
     */
    public fun observeCurrentUserProfile(): Flow<UserProfile?>

    /** Exact, case-insensitive lookup by a normalized username; `null` when nobody has it. */
    public suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError>

    /** The public profile of [userId]; `null` when there is no such user. */
    public suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError>
}
