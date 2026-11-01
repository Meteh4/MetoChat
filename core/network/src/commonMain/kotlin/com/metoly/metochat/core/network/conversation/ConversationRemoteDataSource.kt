@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlinx.coroutines.flow.Flow

/** Conversation RPCs and change signals. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface ConversationRemoteDataSource {

    /**
     * One page of the user's conversations, pinned chats first and then most recent activity: the
     * first page, or the conversations after [before] (keyset pagination, PROJECT_RULES §8.4).
     *
     * [archived] picks the list: `false` is the Chats list, `true` is the Archive (ADR 0033).
     */
    public suspend fun fetchMyConversations(
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean = false,
    ): List<ConversationPreviewDto>

    /**
     * One page of the user's conversations matching [query] — the peer's name or handle, or the
     * newest message's text — pinned chats first and then most recent activity: the first page, or
     * the matches after [before] (R-PAGE-8; the device holds only the pages it has shown, so a
     * search is the server's question). [archived] asks inside the Archive instead of the Chats
     * list, so a search answers for the list the user is looking at.
     */
    public suspend fun searchMyConversations(
        query: String,
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean = false,
    ): List<ConversationPreviewDto>

    /** The conversation, or `null` when it does not exist or [conversationId] is not the user's. */
    public suspend fun fetchConversation(conversationId: String): ConversationPreviewDto?

    /** Returns the id of the (possibly pre-existing) direct conversation with [friendId]. */
    public suspend fun createDirectConversation(friendId: String): String

    /**
     * Deletes the conversation for the signed-in user only: its messages so far disappear for them,
     * and it leaves their list until a new message arrives.
     */
    public suspend fun deleteConversation(conversationId: String)

    /** Moves the user's legacy read cursor forward to [lastMessageId]; preserved for old clients. */
    public suspend fun markAsRead(conversationId: String, lastMessageId: String)

    /** MLS-only read: returns the server-confirmed delivery order of this exact wire. Zero means
     * no active/current-participant read was committed (e.g. revoked or before latest join).
     * Never treat the older void [markAsRead] RPC's HTTP success as a confirmation for OS alerts. */
    public suspend fun markMlsAsRead(conversationId: String, lastMessageId: String): Long

    /**
     * Pins the conversation for the signed-in user, or unpins it with `false` (ADR 0032). A pin is
     * per participant: it changes nobody else's chat list.
     */
    public suspend fun setConversationPinned(conversationId: String, pinned: Boolean)

    /**
     * Archives the conversation for the signed-in user, or unarchives it with `false` (ADR 0033).
     * Archiving is per participant: it changes nobody else's chat list, and it never touches the
     * messages, the pin or the mute.
     */
    public suspend fun setConversationArchived(conversationId: String, archived: Boolean)

    /**
     * Emits whenever the chat list of [userId] changes (joined conversation, new message, read
     * cursor) and after every (re)join of the underlying Realtime channel. With
     * [conversationId], changes of other conversations are skipped. Conflated.
     */
    public fun conversationChanges(userId: String, conversationId: String? = null): Flow<Unit>
}
