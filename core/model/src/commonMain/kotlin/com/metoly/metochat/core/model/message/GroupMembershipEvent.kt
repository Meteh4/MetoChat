@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** Legacy membership event or native-authenticated MLS group metadata event. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class GroupMembershipEvent(
    val kind: Kind,
    val actorName: String,
    val memberName: String,
    /** MLS-only title change. Never copied to a relay conversation row or legacy system event. */
    val newTitle: String? = null,
    /** MLS-only, bounded base64 PNG. Null on removal and on every other event. NEVER add a null
     * field to existing title JSON: native SQLCipher title indexing binds its exact v2 shape. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val newPhoto: String? = null,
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

        /** Admin-only MLS event: [newPhoto] is a small PNG, or null to remove the photo. */
        PhotoChanged,
    }
}
