@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

/**
 * The member identity keys this device has accepted for a group (ADR 0057).
 *
 * The first key seen for a member is recorded as-is (trust on first use), which detects later
 * substitution but cannot protect the very first exchange from an actively lying server. Replacing
 * a pin is therefore a separate, explicit operation a user confirmation calls; key distribution
 * must fail closed on a mismatch instead of overwriting it.
 */
public interface GroupMemberKeyPins {

    /** The accepted key for [memberId] in [groupId], or `null` when nothing has been accepted yet. */
    public suspend fun pinnedKey(groupId: String, memberId: String): String?

    /** Records the first key seen. Returns false when a different key is already pinned. */
    public suspend fun pinFirstSeen(groupId: String, memberId: String, key: String): Boolean

    /** Replaces a pin after the user explicitly confirmed the change. Invalid input is ignored. */
    public suspend fun replace(groupId: String, memberId: String, key: String)
}
