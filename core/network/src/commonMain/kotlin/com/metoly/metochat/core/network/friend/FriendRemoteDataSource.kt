package com.metoly.metochat.core.network.friend

import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto
import kotlinx.coroutines.flow.Flow

/** Friendship RPCs and change notifications. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface FriendRemoteDataSource {

    public suspend fun fetchIncomingRequests(): List<FriendRequestDto>

    public suspend fun fetchFriends(): List<FriendDto>

    public suspend fun sendFriendRequest(addresseeId: String): FriendshipStatusDto

    public suspend fun respondToFriendRequest(requestId: String, accept: Boolean)

    /**
     * Emits whenever a friendship of [userId] is created or changes, and after every (re)connection
     * of the underlying Realtime channel (events may have been missed while disconnected).
     */
    public fun friendshipChanges(userId: String): Flow<Unit>
}
