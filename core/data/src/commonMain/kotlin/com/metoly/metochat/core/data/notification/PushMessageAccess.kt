@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId

/**
 * The three things a background push needs from the message store (ADR 0050).
 *
 * Narrow on purpose: a process FCM started has no screen and no user looking at it, so it must not
 * be able to send, edit, delete or react through the full [com.metoly.metochat.core.domain.message.repository.MessageRepository].
 * It may only read the offline cache, ask for its normal newest-page refresh, and open one sealed
 * row with the chat's own decryption use case.
 */
internal interface PushMessageAccess {

    /** The stored copy of [messageId], or `null` when this device does not hold it yet. */
    suspend fun stored(messageId: MessageId): Message?

    /**
     * Refreshes the newest page of [conversationId] through the normal keyset pager and returns the
     * stored copy of [messageId]; `null` when it did not arrive within the sync budget.
     */
    suspend fun sync(conversationId: ConversationId, messageId: MessageId): Message?

    /** The plaintext content of [messageId], or `null` when this device cannot open it. */
    suspend fun open(messageId: MessageId): MessageContent?
}
