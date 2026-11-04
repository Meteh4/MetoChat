@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * A message stored on the server.
 *
 * @property sentAt server time; messages are ordered by ([sentAt], [id]).
 * @property replyTo the message this one quotes, `null` when it is not a reply.
 * @property editedAt when the sender last changed the text or caption, `null` if never.
 * @property reactions one per user, oldest first.
 * @property isStarred whether the signed-in user starred the message (personal, never sent to others).
 * @property mentions the members of a group this message calls by name (ADR 0040), as a set: the
 *   text holds the order they were written in; empty for every other message.
 * @property isNativeMls marks a native-history message so a missing delivery order cannot fall
 *   back to legacy timestamp receipts. UI-only; not serialized into Room or SavedState.
 * @property mlsDeliveryOrder exact relay position of a committed native message, if known.
 * @property isRecoveredArchive opened from a separately authenticated history backup, NOT from
 *   this installation's MLS ratchet; read-only and never eligible for native message actions.
 */
@Serializable
public data class Message(
    val id: MessageId,
    val clientId: ClientMessageId,
    val conversationId: ConversationId,
    val senderId: UserId,
    val content: MessageContent,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val replyTo: ReplyPreview? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val editedAt: Instant? = null,
    val reactions: List<MessageReaction> = emptyList(),
    val isStarred: Boolean = false,
    val mentions: List<UserId> = emptyList(),
    val linkPreview: LinkPreview? = null,
    @Transient val isNativeMls: Boolean = false,
    @Transient val mlsDeliveryOrder: Long? = null,
    @Transient val isRecoveredArchive: Boolean = false,
)

/** `true` when the message was deleted for everyone and only a placeholder remains. */
public val Message.isDeleted: Boolean
    get() = content == MessageContent.Deleted
