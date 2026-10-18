@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError

public class LoadMoreIncomingFriendRequestsUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(): EmptyResult<FriendError> = repository.loadMoreIncomingRequests()
}
