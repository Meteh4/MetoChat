package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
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
     * Shows [content] at once as an outgoing message and delivers it in the background. Delivery
     * continues when the chat is left; a failure marks the message as failed.
     * [content] must be valid (see `MessageValidator`).
     */
    public fun sendMessage(conversationId: ConversationId, content: MessageContent)

    /** Sends a failed message again (the server stores it at most once). */
    public fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId)

    /** Removes a failed message. */
    public fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId)
}
