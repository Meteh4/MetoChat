@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId

public class SendFriendRequestUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(userId: UserId): AppResult<FriendRequestOutcome, FriendError> =
        repository.sendFriendRequest(userId)
}
