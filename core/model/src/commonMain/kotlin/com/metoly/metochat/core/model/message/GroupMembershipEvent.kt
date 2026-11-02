@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** Legacy membership event or native-authenticated MLS group-title event. */
@Serializable
public data class GroupMembershipEvent(
    val kind: Kind,
    val actorName: String,
    val memberName: String,
    /** MLS-only title change. Never copied to a relay conversation row or legacy system event. */
    val newTitle: String? = null,
) {
    @Serializable
    public enum class Kind {
        /** An administrator invited [memberName] to the group. */
        MemberAdded,

        /** An administrator removed [memberName] from the group. */
        MemberRemoved,

        /** [memberName] left the group themselves. */
        MemberLeft,

        /** Authenticated MLS application event; the new title is encrypted inside [newTitle]. */
        TitleChanged,
    }
}
