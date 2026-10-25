@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * An account the signed-in user has blocked (ADR 0029 §3).
 *
 * Only **outgoing, active** blocks exist here: the blocked user is never told, and a block made by
 * somebody else is invisible to this device. [blockedAt] is the total-order key of the list —
 * re-blocking an account is a new block and moves it back to the top.
 *
 * The profile fields are the minimum the sheet needs; a deleted profile leaves no row to join, so
 * [username] is never blank in practice, but [name] still has a safe fallback.
 */
@Serializable
public data class BlockedUser(
    val userId: UserId,
    val username: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val blockedAt: Instant,
) {

    /** How the app names people everywhere: the display name, else the handle. */
    public val name: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: handle

    /** The handle with its `@`, the quieter second line of a row. */
    public val handle: String
        get() = "@$username"
}
