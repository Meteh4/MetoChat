package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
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
     * [draft] must be valid (see `MessageDraftValidator`).
     */
    public fun sendMessage(conversationId: ConversationId, draft: MessageDraft)

    /** Sends a failed message again (files already uploaded are not uploaded twice). */
    public fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId)

    /**
     * Removes a failed message, or cancels one whose files are still being prepared or uploaded.
     * A message already handed to the server cannot be cancelled any more.
     */
    public fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId)
}
