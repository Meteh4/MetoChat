@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * A cached chat-list row and the header data for one conversation.
 *
 * Direct conversations have [peer] and no group metadata. Group conversations have [title],
 * [participants] and [currentUserRole]; [peer] is `null` for them. A group's [peerLastReadAt] is the
 * earliest read cursor of its other members, and is `null` until every other member has a cursor.
 *
 * @property lastActivityAt time of the last message, or the creation time for a new conversation.
 * @property lastMessage the newest message, `null` while the conversation is empty.
 * @property unreadCount messages the signed-in user has not seen (capped at 100).
 * @property peerLastReadAt read cursor used to show Seen status; for groups, all other members must have read.
 * @property peerMlsReadDeliveryOrder current direct peer's relay-order read cursor, or null if unavailable.
 * @property peerMlsJoinDeliveryOrder last delivery before that direct peer joined, or null if unavailable.
 * @property mutedUntil while in the future, notifications of this conversation are suppressed for
 *   the signed-in user; `null` when the conversation is not silenced ([MuteDuration]).
 * @property pinnedAt when the signed-in user pinned the chat; `null` when it is not pinned. A pin
 *   is per participant, and the pinned chats lead the chat list (ADR 0032).
 * @property archivedAt when the signed-in user archived the chat; `null` when it is not archived.
 *   Archiving is per participant and puts the chat in that user's Archive instead of their chat
 *   list; it is independent of the pin (ADR 0033).
 */
@Serializable
public data class ConversationPreview(
    val id: ConversationId,
    val peer: UserProfile?,
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
    val lastMessage: LastMessagePreview? = null,
    val unreadCount: Int = 0,
    @Serializable(with = InstantIso8601Serializer::class)
    val peerLastReadAt: Instant? = null,
    val peerMlsReadDeliveryOrder: Long? = null,
    val peerMlsJoinDeliveryOrder: Long? = null,
    val kind: ConversationKind = ConversationKind.Direct,
    val title: String? = null,
    val participants: List<ConversationParticipant> = emptyList(),
    val currentUserRole: ConversationRole? = null,
    /** Private Storage path for explicitly legacy group history; never set for a native MLS group. */
    val groupPhotoPath: String? = null,
    /** Authenticated MLS inline PNG data URI, held only in this device's live UI. Never encode it
     * into Room, SavedState, a widget, a push payload or the relay metadata response. */
    @Transient val groupPhotoInline: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val mutedUntil: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val pinnedAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val archivedAt: Instant? = null,
) {
    /** The signed-in user pinned this chat (ADR 0032). */
    val isPinned: Boolean get() = pinnedAt != null

    /** The signed-in user archived this chat, so it lives in the Archive (ADR 0033). */
    val isArchived: Boolean get() = archivedAt != null
}
