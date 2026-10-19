@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestId

public class RespondToFriendRequestUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError> =
        repository.respondToFriendRequest(requestId, accept)
}
