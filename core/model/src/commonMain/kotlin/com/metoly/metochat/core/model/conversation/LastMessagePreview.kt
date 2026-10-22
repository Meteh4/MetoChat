@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * The newest message of a conversation, as shown in the chat list.
 *
 * @property text the beginning of the text, caption or location name (the server shortens long
 * texts); empty when the message has none.
 * @property attachmentCount number of files (photos of an album).
 * @property fileName name of a document.
 * @property durationMillis length of a voice message or video.
 */
@Serializable
public data class LastMessagePreview(
    val id: MessageId,
    val senderId: UserId,
    val kind: MessageKind,
    val text: String,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val attachmentCount: Int = 0,
    val fileName: String? = null,
    val durationMillis: Long? = null,
    /**
     * `true` when this message calls the signed-in user by name (ADR 0040). The chat list does not
     * draw it; the in-app banner uses it to honour a mention the way the push does.
     */
    val mentionsMe: Boolean = false,
)
