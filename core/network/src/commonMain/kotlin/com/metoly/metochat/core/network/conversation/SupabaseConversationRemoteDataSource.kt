package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.realtime.TableFilter
import com.metoly.metochat.core.network.realtime.tableChangeSignals
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseConversationRemoteDataSource(
    private val supabase: SupabaseClient,
) : ConversationRemoteDataSource {

    override suspend fun fetchMyConversations(): List<ConversationPreviewDto> =
        supabase.postgrest.rpc("get_my_conversations").decodeList<ConversationPreviewDto>()

    override suspend fun createDirectConversation(friendId: String): String =
        supabase.postgrest
            .rpc("create_direct_conversation", buildJsonObject { put("p_friend_id", friendId) })
            .decodeAs<String>()

    override fun membershipChanges(userId: String): Flow<Unit> = supabase.tableChangeSignals(
        channelPrefix = "memberships",
        table = "conversation_participants",
        filters = listOf(TableFilter("user_id", userId)),
    )
}
