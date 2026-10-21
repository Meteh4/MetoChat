@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.presence

import kotlinx.serialization.Serializable

/**
 * Audience allowed to see the signed-in user's live online indicator and `last_seen_at` timestamp
 * (ADR 0039).
 *
 * Choosing [NOBODY] is reciprocal on the server: while a user hides their own presence from
 * everyone, other people's online and last-seen statuses are hidden from them as well.
 */
@Serializable
public enum class PresenceVisibility(public val wireValue: String) {
    EVERYONE("everyone"),
    FRIENDS("friends"),
    NOBODY("nobody"),
    ;

    public companion object {
        public val Default: PresenceVisibility = EVERYONE

        public fun fromWireValue(value: String?): PresenceVisibility =
            entries.firstOrNull {
                it.wireValue.equals(value?.trim(), ignoreCase = true)
            } ?: Default
    }
}
