@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/** Locally authenticated preview for the exact MLS push, never a relay or provider hint.
 * A null result keeps the generic OS wording. The recipient and committed delivery order must
 * agree with owner-bound native history before text OR an attachment kind reaches a notification.
 * The Android poster maps kinds to its own string resources, not to server-supplied labels. */
public interface MlsPushPreview {
    @Serializable public enum class MediaKind { Photo, Photos, Video, Voice, Audio, Document, Sticker }

    @Serializable
    public sealed interface Preview {
        @Serializable public data class Text(val value: String) : Preview

        /** Only an exact native-opened message can supply [picture]. Its key stays in memory;
         * the caption may be rendered only under the owner's current preview preference. Never
         * put this object/key in a push, PendingIntent, OS extra, Room row or cache filename.
         * Android may open and scale the picture locally on this installation. */
        @Serializable
        public data class Media(
            val kind: MediaKind,
            val caption: String? = null,
            val picture: MediaSource.Remote? = null,
            val bundledStickerId: String? = null,
        ) : Preview {
            override fun toString(): String = "Media(kind=$kind, hasPicture=${picture != null}, " +
                "hasSticker=${bundledStickerId != null})"
        }
    }

    public suspend fun open(
        conversationId: ConversationId, messageId: MessageId,
        recipientId: UserId, deliveryOrder: Long,
    ): Preview?
}
