package com.metoly.metochat.core.domain.user.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

/** Public user profiles. */
public interface UserRepository {

    /**
     * Profile of the signed-in user. Emits `null` while signed out or when the profile cannot be
     * loaded, and re-emits whenever the session changes.
     */
    public fun observeCurrentUserProfile(): Flow<UserProfile?>

    /** Exact, case-insensitive lookup by a normalized username; `null` when nobody has it. */
    public suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError>
}
