package com.metoly.metochat.core.model.friend

import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.serialization.Serializable

/**
 * Keyset position in a friend search: the matches strictly after ([sortKey], [userId]).
 *
 * The sort key is the server's (`profile_sort_key`), so a page always continues exactly where the
 * previous one ended, whatever the device has stored (R-PAGE-1, R-PAGE-3).
 */
@Serializable
public data class FriendCursor(
    val sortKey: String,
    val userId: UserId,
)

/**
 * One page of a friend search: the matches of the query, in name order.
 *
 * @property nextCursor where the next page starts; `null` when there is nothing more to ask for.
 * @property hasMore more matches are waiting on the server ([nextCursor] is not `null` and the
 *   server returned a full page).
 */
@Serializable
public data class FriendSearchPage(
    val friends: List<UserProfile>,
    val nextCursor: FriendCursor? = null,
    val hasMore: Boolean = false,
)
