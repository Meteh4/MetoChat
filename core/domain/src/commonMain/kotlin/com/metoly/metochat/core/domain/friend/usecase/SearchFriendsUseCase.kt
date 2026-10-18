@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserProfile

/** One page of friends matching a search term; the server answers it (R-PAGE-2, R-PAGE-8). */
public class SearchFriendsUseCase(private val repository: FriendRepository) {

    public suspend operator fun invoke(
        query: String,
        after: FriendCursor? = null,
    ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> = repository.searchFriends(query, after)
}
