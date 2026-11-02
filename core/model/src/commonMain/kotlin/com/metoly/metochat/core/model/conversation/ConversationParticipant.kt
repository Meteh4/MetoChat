@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A group-chat participant and the role they hold in that group.
 *
 * @property lastReadAt the participant's own read cursor: every message sent at or before it has
 *   been read by them. `null` when they have not opened the chat yet (ADR 0046).
 * @property joinedAt when the participant was added. A message sent before it was not theirs to
 *   read, so it is not counted as unseen by them (ADR 0046); `null` when the server did not say.
 * @property mlsReadDeliveryOrder confirmed relay read cursor, or `null` if the MLS cursor RPC
 *   was unavailable. Zero means this member has not read a native message yet.
 * @property mlsJoinDeliveryOrder last delivery before this member joined. Native messages at or
 *   before this order were not theirs to read; `null` means the server did not provide it.
 */
@Serializable
public data class ConversationParticipant(
    val profile: UserProfile,
    val role: ConversationRole,
    @Serializable(with = InstantIso8601Serializer::class)
    val lastReadAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val joinedAt: Instant? = null,
    val mlsReadDeliveryOrder: Long? = null,
    val mlsJoinDeliveryOrder: Long? = null,
)

/** Group roles. Administrators can manage the group and its members. */
@Serializable
public enum class ConversationRole {
    Admin,
    Member;

    /** Stable database / RPC value. */
    public val value: String
        get() = when (this) {
            Admin -> "admin"
            Member -> "member"
        }

    public companion object {
        /** Unknown values from a newer server are treated as a regular member. */
        public fun fromValue(value: String?): ConversationRole = when (value) {
            "admin" -> Admin
            else -> Member
        }
    }
}
