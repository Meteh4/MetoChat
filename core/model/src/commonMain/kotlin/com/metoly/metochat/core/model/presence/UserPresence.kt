@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.presence

import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Privacy-filtered presence snapshot of [userId] (ADR 0039).
 *
 * When the viewer is not permitted to see [userId]'s presence (because of [PresenceVisibility],
 * reciprocity, or a block), the server returns [isOnline] = `false` and [lastSeenAt] = `null`,
 * identical to an account that has never connected.
 */
@Serializable
public data class UserPresence(
    val userId: UserId,
    val isOnline: Boolean = false,
    val lastSeenAt: Instant? = null,
) {
    public companion object {
        public fun hidden(userId: UserId): UserPresence = UserPresence(
            userId = userId,
            isOnline = false,
            lastSeenAt = null,
        )
    }
}
