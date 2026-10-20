@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** Messages of the signed-in user's conversations. */
public interface MessageRepository {

    /**
     * The newest messages of [conversationId], every older page loaded with [loadOlderMessages] and
     * the user's unconfirmed messages. Live-updated while collected.
     *
     * Messages are cached in memory for the session, so re-opening a chat shows them immediately.
     * A failed refresh emits [AppResult.Failure] once and keeps the cache; the next change or
     * reconnection refreshes again.
     */
    public fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>>

    /** Loads the page before the oldest cached message. Does nothing when there is nothing older. */
    public suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError>

    /**
     * Shows [draft] at once as an outgoing message and delivers it in the background: files are
     * prepared (photos compressed, video details read) and uploaded with progress, then the message
     * is stored. Delivery continues when the chat is left; a failure marks the message as failed.
     * [draft] must be valid (see `MessageDraftValidator`). With [replyTo], the message quotes it.
     */
    public fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview? = null)

    /** Sends a failed message again (files already uploaded are not uploaded twice). */
    public fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId)

    /**
     * Removes a failed message, or cancels one whose files are still being prepared or uploaded.
     * A message already handed to the server cannot be canceled any more.
     */
    public fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId)

    // Actions on stored messages need the server's answer (time limits, permissions), so they
    // only work online; offline they fail with MessageError.Network (ADR 0005).

    /** Replaces the text, or the caption (`null` removes it), of one of the user's own messages. */
    public suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError>

    /** Deletes one of the user's own messages for everyone; a placeholder remains. */
    public suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError>

    /** Removes messages from the signed-in user's view only; the other participant keeps them. */
    public suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError>

    /** Sets the user's reaction to a message, replacing an earlier one; `null` removes it. */
    public suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError>

    /** Stars or unstars a message for the signed-in user only. */
    public suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError>

    /** Replaces the signed-in user's votes on a poll; an empty [optionIds] withdraws the vote. */
    public suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError>

    /**
     * Forwards a stored message into another conversation (ADR 0005 §8).
     *
     * The source message's content is copied into [targetConversationId] with a fresh `client_id`;
     * media reuses the same Storage path (one copy, two references). The call is online-only
     * (like edit/delete/react) and fails with [MessageError.Network] when offline; the server
     * validates membership and `canForward` semantics and may return [MessageError.ActionNotAllowed]
     * or [MessageError.MessageNotFound].
     *
     * On success the repository writes the server's answer to the stored copy of the target
     * conversation's newest page, so the forwarded message appears without waiting for the next
     * sync.
     */
    public suspend fun forwardMessage(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError>

    /**
     * One page of the signed-in user's starred messages, newest first. [before] is the send time of the
     * last message of the previous page, or `null` for the first page.
     */
    public suspend fun loadStarredMessages(before: Instant?): AppResult<List<Message>, MessageError>

    /**
     * One page of the messages of [conversationId] whose text contains [query], newest first: the
     * newest matches, or — with [after] — the page right before them.
     *
     * This asks the server, because the device only stores the pages it has shown: filtering what is
     * stored would silently miss everything older (R-PAGE-8). A blank [query] returns nothing — the
     * conversation itself is what to show then.
     */
    public suspend fun searchMessages(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError>
}
