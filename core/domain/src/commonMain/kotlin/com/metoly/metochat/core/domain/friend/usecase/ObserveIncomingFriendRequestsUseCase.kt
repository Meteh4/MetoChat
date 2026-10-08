package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import kotlinx.coroutines.flow.Flow

public class ObserveIncomingFriendRequestsUseCase(private val repository: FriendRepository) {
    public operator fun invoke(): Flow<AppResult<List<FriendRequest>, FriendError>> =
        repository.observeIncomingRequests()
}
