@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlinx.coroutines.flow.Flow

/** Conversation RPCs and change signals. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface ConversationRemoteDataSource {

    /**
     * One page of the user's conversations, most recent activity first: the first page, or the
     * conversations after [before] (keyset pagination, PROJECT_RULES §8.4).
     */
    public suspend fun fetchMyConversations(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto>

    /** The conversation, or `null` when it does not exist or [conversationId] is not the user's. */
    public suspend fun fetchConversation(conversationId: String): ConversationPreviewDto?

    /** Returns the id of the (possibly pre-existing) direct conversation with [friendId]. */
    public suspend fun createDirectConversation(friendId: String): String

    /**
     * Deletes the conversation for the signed-in user only: its messages so far disappear for them,
     * and it leaves their list until a new message arrives.
     */
    public suspend fun deleteConversation(conversationId: String)

    /** Moves the user's read cursor forward to [lastMessageId]. */
    public suspend fun markAsRead(conversationId: String, lastMessageId: String)

    /**
     * Emits whenever the chat list of [userId] changes (joined conversation, new message, read
     * cursor) and after every (re)join of the underlying Realtime channel. With
     * [conversationId], changes of other conversations are skipped. Conflated.
     */
    public fun conversationChanges(userId: String, conversationId: String? = null): Flow<Unit>
}
