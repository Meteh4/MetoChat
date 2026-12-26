@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.paging.PagedList
import kotlinx.coroutines.flow.Flow

public class ObserveIncomingFriendRequestsUseCase(private val repository: FriendRepository) {
    public operator fun invoke(): Flow<AppResult<PagedList<FriendRequest>, FriendError>> =
        repository.observeIncomingRequests()
}
