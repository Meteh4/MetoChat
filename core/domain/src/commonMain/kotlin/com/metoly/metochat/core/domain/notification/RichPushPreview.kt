@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId

/**
 * The text of a pushed message that this device opened itself (ADR 0050).
 *
 * `send-push` cannot read an E2EE message: the row has no body on the server, only ciphertext, so
 * the OS notification it builds is intentionally generic ("New message", "Photo"). A platform that
 * receives that push as data — Android — can do better without giving the server anything:
 * read the ciphertext from the offline cache, open it with the identity stored on the device, and
 * replace the line and (for authenticated sealed images) attach the actual photo. The iOS service
 * extension has its own small ciphertext envelope and Keychain-bound trust path (ADR 0050 §13).
 *
 * Implementations must keep the server's wording whenever they cannot guarantee that: no signed-in
 * account, previews switched off (or not known yet), a plaintext message, a missing row, or a
 * payload this device cannot open. They never write plaintext back to the database, never log it,
 * and never return more than a notification can show (the implementation caps the length).
 */
public interface RichPushPreview {

    /**
     * The text to show for [messageId] in [conversationId], or `null` when the caller must keep the
     * generic wording `send-push` sent. [conversationId] is taken from the push, not from the row:
     * a stored message of another chat must never become the text of this notification.
     */
    public suspend fun open(conversationId: ConversationId, messageId: MessageId): String?

    /**
     * Optional authenticated photo source as well as text. The file key only exists in the sealed
     * message content; never accept a storage path from push metadata as proof of a readable photo.
     * A null result keeps the server's generic notification unchanged.
     */
    public suspend fun openRich(conversationId: ConversationId, messageId: MessageId): RichPushContent? =
        open(conversationId, messageId)?.let { RichPushContent(text = it) }
}
