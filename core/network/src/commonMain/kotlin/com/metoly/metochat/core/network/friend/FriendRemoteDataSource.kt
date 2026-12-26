@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend

import com.metoly.metochat.core.network.friend.dto.BlockedUserDto
import com.metoly.metochat.core.network.friend.dto.FriendCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto
import com.metoly.metochat.core.network.friend.dto.UserRelationshipDto
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** Friendship RPCs and change notifications. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface FriendRemoteDataSource {

    /** One page of pending requests addressed to the user, newest first: the first, or the one after [before]. */
    public suspend fun fetchIncomingRequests(before: FriendRequestCursorDto?, limit: Int): List<FriendRequestDto>

    /**
     * One page of the user's friends by name: the first, or the one after [after], and — with
     * [query] — only those whose username or display name contains it (case-insensitive; the server
     * matches, the device only holds the pages it has shown).
     */
    public suspend fun fetchFriends(
        after: FriendCursorDto?,
        limit: Int,
        query: String? = null,
    ): List<FriendDto>

    /**
     * One page of the accounts the signed-in user has blocked, newest first (ADR 0029 §3).
     * [beforeCreatedAt] / [beforeUserId] are the keyset cursor of the last row of the previous
     * page; `null` asks for the first page. The server clamps [limit] to 1–100.
     */
    public suspend fun fetchBlockedUsers(
        beforeCreatedAt: Instant?,
        beforeUserId: String?,
        limit: Int,
    ): List<BlockedUserDto>

    public suspend fun sendFriendRequest(addresseeId: String): FriendshipStatusDto

    public suspend fun respondToFriendRequest(requestId: String, accept: Boolean)

    /** Where the signed-in user stands with [userId] (ADR 0029). */
    public suspend fun fetchRelationship(userId: String): UserRelationshipDto

    /** Ends an accepted friendship with [userId]; nothing happens when there is none. */
    public suspend fun removeFriend(userId: String)

    public suspend fun blockUser(userId: String)

    public suspend fun unblockUser(userId: String)

    /** Files a report of [userId]; [conversationId] is the chat it was made from, if any. */
    public suspend fun reportUser(userId: String, reason: String, details: String?, conversationId: String?)

    /**
     * Emits whenever a friendship of [userId] is created or changes, and after every (re)connection
     * of the underlying Realtime channel (events may have been missed while disconnected).
     */
    public fun friendshipChanges(userId: String): Flow<Unit>

    /** Emits whenever a block made by [userId] is made or lifted (and on every (re)connection). */
    public fun blockChanges(userId: String): Flow<Unit>
}
