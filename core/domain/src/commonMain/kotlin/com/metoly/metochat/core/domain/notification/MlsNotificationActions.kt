@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId

/** Notification-panel actions never enter a legacy send or read route. The only successful reply
 * is queued for the signed-in owner's MLS outbox; a read is reported only after this installation
 * authenticated the exact wire AND the server confirmed its delivery-order cursor. */
public interface MlsNotificationActions {
    public suspend fun queueReply(
        conversationId: ConversationId, ownerId: UserId, text: String,
    ): EmptyResult<MessageError>

    public suspend fun markRead(
        conversationId: ConversationId, messageId: MessageId,
        ownerId: UserId, deliveryOrder: Long,
    ): EmptyResult<ConversationError>
}
