@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend

import com.metoly.metochat.core.network.friend.dto.BlockedUserDto
import com.metoly.metochat.core.network.friend.dto.FriendCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto
import com.metoly.metochat.core.network.friend.dto.UserRelationshipDto
import com.metoly.metochat.core.network.realtime.RealtimeChannelSupervisor
import com.metoly.metochat.core.network.realtime.TableFilter
import com.metoly.metochat.core.network.realtime.tableChangeSignals
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseFriendRemoteDataSource(
    private val supabase: SupabaseClient,
    private val realtime: RealtimeChannelSupervisor,
) : FriendRemoteDataSource {

    override suspend fun fetchIncomingRequests(before: FriendRequestCursorDto?, limit: Int): List<FriendRequestDto> =
        supabase.postgrest
            .rpc(
                "get_incoming_friend_requests",
                buildJsonObject {
                    put("p_before_sent_at", before?.sentAt?.toString())
                    put("p_before_id", before?.requestId)
                    put("p_limit", limit)
                },
            )
            .decodeList<FriendRequestDto>()

    override suspend fun fetchFriends(
        after: FriendCursorDto?,
        limit: Int,
        query: String?,
    ): List<FriendDto> =
        supabase.postgrest
            .rpc(
                "get_friends",
                buildJsonObject {
                    put("p_query", query)
                    put("p_after_sort_key", after?.sortKey)
                    put("p_after_id", after?.userId)
                    put("p_limit", limit)
                },
            )
            .decodeList<FriendDto>()

    override suspend fun fetchBlockedUsers(
        beforeCreatedAt: Instant?,
        beforeUserId: String?,
        limit: Int,
    ): List<BlockedUserDto> =
        supabase.postgrest
            .rpc(
                "get_blocked_users",
                buildJsonObject {
                    put("p_before_created_at", beforeCreatedAt?.toString())
                    put("p_before_id", beforeUserId)
                    put("p_limit", limit)
                },
            )
            .decodeList<BlockedUserDto>()

    override suspend fun sendFriendRequest(addresseeId: String): FriendshipStatusDto =
        supabase.postgrest
            .rpc("send_friend_request", buildJsonObject { put("p_addressee_id", addresseeId) })
            .decodeAs<FriendshipStatusDto>()

    override suspend fun respondToFriendRequest(requestId: String, accept: Boolean) {
        supabase.postgrest.rpc(
            "respond_to_friend_request",
            buildJsonObject {
                put("p_request_id", requestId)
                put("p_accept", accept)
            },
        )
    }

    override suspend fun fetchRelationship(userId: String): UserRelationshipDto =
        supabase.postgrest
            .rpc("get_user_relationship", buildJsonObject { put("p_user_id", userId) })
            .decodeSingleOrNull<UserRelationshipDto>()
            ?: UserRelationshipDto()

    override suspend fun removeFriend(userId: String) {
        supabase.postgrest.rpc("remove_friend", buildJsonObject { put("p_user_id", userId) })
    }

    override suspend fun blockUser(userId: String) {
        supabase.postgrest.rpc("block_user", buildJsonObject { put("p_user_id", userId) })
    }

    override suspend fun unblockUser(userId: String) {
        supabase.postgrest.rpc("unblock_user", buildJsonObject { put("p_user_id", userId) })
    }

    override suspend fun reportUser(userId: String, reason: String, details: String?, conversationId: String?) {
        supabase.postgrest.rpc(
            "report_user",
            buildJsonObject {
                put("p_user_id", userId)
                put("p_reason", reason)
                put("p_details", details)
                put("p_conversation_id", conversationId)
            },
        )
    }

    // Both directions: requests we receive and answers to requests we sent.
    override fun friendshipChanges(userId: String): Flow<Unit> = realtime.tableChangeSignals(
        channelPrefix = "friendships",
        table = "friendships",
        filters = listOf(TableFilter("addressee_id", userId), TableFilter("requester_id", userId)),
    )

    // Only the blocker's own rows are visible (RLS), so the filter is on the blocker.
    override fun blockChanges(userId: String): Flow<Unit> = realtime.tableChangeSignals(
        channelPrefix = "user_blocks",
        table = "user_blocks",
        filters = listOf(TableFilter("blocker_id", userId)),
    )
}
