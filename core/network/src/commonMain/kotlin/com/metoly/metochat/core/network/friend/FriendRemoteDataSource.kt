package com.metoly.metochat.core.network.friend

import com.metoly.metochat.core.network.friend.dto.FriendCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto
import kotlinx.coroutines.flow.Flow

/** Friendship RPCs and change notifications. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface FriendRemoteDataSource {

    /** One page of pending requests addressed to the user, newest first: the first, or the one after [before]. */
    public suspend fun fetchIncomingRequests(before: FriendRequestCursorDto?, limit: Int): List<FriendRequestDto>

    /** One page of the user's friends by name: the first, or the one after [after]. */
    public suspend fun fetchFriends(after: FriendCursorDto?, limit: Int): List<FriendDto>

    public suspend fun sendFriendRequest(addresseeId: String): FriendshipStatusDto

    public suspend fun respondToFriendRequest(requestId: String, accept: Boolean)

    /**
     * Emits whenever a friendship of [userId] is created or changes, and after every (re)connection
     * of the underlying Realtime channel (events may have been missed while disconnected).
     */
    public fun friendshipChanges(userId: String): Flow<Unit>
}
