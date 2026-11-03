@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId

/** Locally authenticated text for the exact MLS push, never a relay or provider preview.
 * A null result keeps the generic OS wording. The recipient and committed delivery order must
 * agree with the owner-bound native history before any plaintext reaches a notification. */
public interface MlsPushPreview {
    public suspend fun open(
        conversationId: ConversationId, messageId: MessageId,
        recipientId: UserId, deliveryOrder: Long,
    ): String?
}
