package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlinx.coroutines.flow.Flow

/** Conversation RPCs and change notifications. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface ConversationRemoteDataSource {

    public suspend fun fetchMyConversations(): List<ConversationPreviewDto>

    /** Returns the id of the (possibly pre-existing) direct conversation with [friendId]. */
    public suspend fun createDirectConversation(friendId: String): String

    /**
     * Emits whenever [userId] joins or leaves a conversation, and after every (re)connection of the
     * underlying Realtime channel.
     */
    public fun membershipChanges(userId: String): Flow<Unit>
}
