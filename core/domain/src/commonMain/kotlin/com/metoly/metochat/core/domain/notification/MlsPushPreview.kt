@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId

/** Locally authenticated preview for the exact MLS push, never a relay or provider hint.
 * A null result keeps the generic OS wording. The recipient and committed delivery order must
 * agree with owner-bound native history before text OR an attachment kind reaches a notification.
 * The Android poster maps kinds to its own string resources, not to server-supplied labels. */
public interface MlsPushPreview {
    public enum class MediaKind { Photo, Photos, Video, Voice, Audio, Document, Sticker }

    public sealed interface Preview {
        public data class Text(val value: String) : Preview
        public data class Media(val kind: MediaKind) : Preview
    }

    public suspend fun open(
        conversationId: ConversationId, messageId: MessageId,
        recipientId: UserId, deliveryOrder: Long,
    ): Preview?
}
