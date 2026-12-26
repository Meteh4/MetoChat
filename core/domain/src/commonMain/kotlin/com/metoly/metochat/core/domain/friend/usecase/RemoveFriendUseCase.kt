@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId

/** Ends a friendship; either user may ask again later. */
public class RemoveFriendUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(userId: UserId): EmptyResult<FriendError> = repository.removeFriend(userId)
}
