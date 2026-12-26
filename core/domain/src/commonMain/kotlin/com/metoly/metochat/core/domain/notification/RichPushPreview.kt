@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId

/**
 * The preview text this device can show for a pushed message (ADR 0050).
 *
 * The server builds the generic OS notification. A platform that receives the push as data can
 * enrich it from the messages already stored on this device, and can attach the stored photo when
 * one is available locally. Implementations keep the server's wording whenever they cannot
 * guarantee that: no signed-in account, previews switched off (or not known yet), textless
 * content, or a missing row. They never log the preview and never return more than a notification
 * can show (the implementation caps the length).
 */
public interface RichPushPreview {

    /**
     * The text to show for [messageId] in [conversationId], or `null` when the caller must keep the
     * generic wording `send-push` sent. [conversationId] is taken from the push, not from the row:
     * a stored message of another chat must never become the text of this notification.
     */
    public suspend fun open(conversationId: ConversationId, messageId: MessageId): String?

    /**
     * Optional photo source as well as text. The photo must come from the stored message itself;
     * a storage path supplied only by push metadata is not proof that the photo belongs to it.
     * A null result keeps the server's generic notification unchanged.
     */
    public suspend fun openRich(conversationId: ConversationId, messageId: MessageId): RichPushContent? =
        open(conversationId, messageId)?.let { RichPushContent(text = it) }
}
