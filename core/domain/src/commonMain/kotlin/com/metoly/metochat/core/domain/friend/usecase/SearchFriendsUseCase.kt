package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendSearchPage

/** One page of friends matching a search term; the server answers it (R-PAGE-2). */
public class SearchFriendsUseCase(private val repository: FriendRepository) {

    public suspend operator fun invoke(
        query: String,
        after: FriendCursor? = null,
    ): AppResult<FriendSearchPage, FriendError> = repository.searchFriends(query, after)
}
