@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/**
 * Conversations the signed-in user participates in.
 *
 * Offline first (PROJECT_RULES §8.8): what was loaded before is stored on the device and shown at
 * once, also without a connection; while online it is kept fresh in the background.
 */
public interface ConversationRepository {

    /**
     * Direct conversations, most recent first, page by page: starts with the first page and grows
     * with [loadMoreConversations]. Live-updated while collected.
     *
     * [list] picks which one: the chats the user has not archived, or their Archive (ADR 0033). The
     * two lists are disjoint, and each keeps the same order — pinned chats first, then newest
     * activity.
     *
     * A failed refresh while online emits [AppResult.Failure] once (the stored list stays and is
     * emitted again on the next change); nothing is reported while offline.
     */
    public fun observeConversations(
        list: ConversationList = ConversationList.Chats,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>>

    /**
     * Adds the next page to [observeConversations]. Does nothing when there is nothing more.
     * [list] addresses the same list the pages belong to.
     */
    public suspend fun loadMoreConversations(
        list: ConversationList = ConversationList.Chats,
    ): EmptyResult<ConversationError>

    /**
     * Unread messages waiting in the Archive, live from the device copy (ADR 0033): the count the
     * Archive filter pill wears, so a chat that is put away is never a chat that is lost.
     */
    public fun observeArchivedUnreadCount(): Flow<Int>

    /**
     * One page of the chats matching [query], in the list's own order: the peer's name or handle,
     * or the newest opened message's text. The server pages through membership without seeing the
     * term; the device opens and filters each page, including groups of chats not stored locally.
     * Nothing is stored; a search is a question, not a list of its own.
     *
     * A blank term is not a search: it answers an empty page. While the device is offline the
     * answer fails with [ConversationError.Network] without a request — the screens then fall back
     * to matching the stored pages, which is the list they already show (§8.8).
     *
     * [list] asks inside that list, so a term is always answered for the list the user is looking
     * at (R-PAGE-8).
     */
    public suspend fun searchConversations(
        query: String,
        after: ConversationCursor? = null,
        list: ConversationList = ConversationList.Chats,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError>

    /**
     * One conversation, live-updated while collected (new messages, unread count, the peer's read
     * receipts). `null` when the server says it does not exist or the user is not a participant;
     * nothing is emitted while that is unknown (not stored and offline).
     */
    public fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>>

    /** Returns the direct conversation with [friendId], creating it when it does not exist yet. */
    public suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError>

    /**
     * Pins the conversation for the signed-in user, or unpins it with `false` (ADR 0032). The stored
     * chat list shows the change at once and moves the chat to the pinned group at its top; the
     * server is told in the same call, and the previous state comes back when it refuses.
     *
     * A pin is a server fact like a mute, so it is online-only: offline it fails with
     * [ConversationError.Network] instead of being queued (R-OFF-10).
     */
    public suspend fun setConversationPinned(conversationId: ConversationId, pinned: Boolean): EmptyResult<ConversationError>

    /**
     * Archives the conversation for the signed-in user, or unarchives it with `false` (ADR 0033).
     * The stored row leaves the chat list and appears in the Archive at once (or the other way
     * round); the server is told in the same call, and the previous state comes back when it
     * refuses.
     *
     * Archiving is not muting and not deleting: the chat keeps its messages, its pin and its
     * notifications, and a new message does not bring it back to the chat list — only an explicit
     * unarchive does (ADR 0033 §3).
     *
     * Like a pin, an archive is a server fact, so it is online-only: offline it fails with
     * [ConversationError.Network] instead of being queued (R-OFF-10).
     */
    public suspend fun setConversationArchived(conversationId: ConversationId, archived: Boolean): EmptyResult<ConversationError>

    /**
     * Marks every message up to and including [lastMessageId] as read by the signed-in user. The
     * unread badge clears at once; offline, the receipt is stored and sent when the connection
     * returns.
     */
    public suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError>

    /**
     * Deletes the conversation for the signed-in user only (online only): its messages so far are
     * gone for them and it leaves the list until a new message arrives. The peer keeps everything.
     */
    public suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError>
}
