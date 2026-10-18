@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.serialization.Serializable

/** A group-chat participant and the role they hold in that group. */
@Serializable
public data class ConversationParticipant(
    val profile: UserProfile,
    val role: ConversationRole,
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
