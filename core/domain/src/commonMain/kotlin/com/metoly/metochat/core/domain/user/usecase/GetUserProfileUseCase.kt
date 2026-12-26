@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile

/** The public profile of a user; `null` when there is no such user. */
public class GetUserProfileUseCase(private val repository: UserRepository) {
    public suspend operator fun invoke(userId: UserId): AppResult<UserProfile?, FriendError> = repository.getProfile(userId)
}
