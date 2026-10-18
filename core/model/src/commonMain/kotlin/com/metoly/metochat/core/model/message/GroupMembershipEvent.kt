@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** A server-recorded change to a group's membership. */
@Serializable
public data class GroupMembershipEvent(
    val kind: Kind,
    val actorName: String,
    val memberName: String,
) {
    @Serializable
    public enum class Kind {
        /** An administrator invited [memberName] to the group. */
        MemberAdded,

        /** An administrator removed [memberName] from the group. */
        MemberRemoved,

        /** [memberName] left the group themselves. */
        MemberLeft,
    }
}
