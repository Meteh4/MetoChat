@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import kotlinx.serialization.Serializable

/** The kind of conversation stored on the server. */
@Serializable
public enum class ConversationKind {
    Direct,
    Group;

    /** Stable database / RPC value. */
    public val value: String
        get() = when (this) {
            Direct -> "direct"
            Group -> "group"
        }

    public companion object {
        /** Unknown values from a newer server are treated as direct for forward compatibility. */
        public fun fromValue(value: String?): ConversationKind = when (value) {
            "group" -> Group
            else -> Direct
        }
    }
}
