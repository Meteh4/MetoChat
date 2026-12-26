@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

public class ObserveFriendsUseCase(private val repository: FriendRepository) {
    public operator fun invoke(): Flow<AppResult<PagedList<UserProfile>, FriendError>> = repository.observeFriends()
}
