package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlinx.coroutines.flow.Flow

/** Conversation RPCs and change signals. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface ConversationRemoteDataSource {

    public suspend fun fetchMyConversations(): List<ConversationPreviewDto>

    /** The conversation, or `null` when it does not exist or [conversationId] is not the user's. */
    public suspend fun fetchConversation(conversationId: String): ConversationPreviewDto?

    /** Returns the id of the (possibly pre-existing) direct conversation with [friendId]. */
    public suspend fun createDirectConversation(friendId: String): String

    /** Moves the user's read cursor forward to [lastMessageId]. */
    public suspend fun markAsRead(conversationId: String, lastMessageId: String)

    /**
     * Emits whenever the chat list of [userId] changes (joined conversation, new message, read
     * cursor) and after every (re)join of the underlying Realtime channel. With
     * [conversationId], changes of other conversations are skipped. Conflated.
     */
    public fun conversationChanges(userId: String, conversationId: String? = null): Flow<Unit>
}
