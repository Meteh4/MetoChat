@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

/**
 * Local storage for the group sender keys this device may use and read (ADR 0057).
 *
 * Entries are scoped by [identityKeyId] so a key restored or linked to the same account identity
 * keeps working, while a different identity cannot read another identity's sender keys. For a peer
 * sender, callers also include the pinned sender fingerprint in that local cache scope: a new pin
 * must never retrieve a key opened under the old one. Storage is local-only; a value is never sent
 * to the server. Implementations must bound how many epochs they
 * keep, must replace (never merge) a rewritten epoch, and must not be treated as proof that a
 * sender's envelope was authentic — envelope opening and pin checks happen before a write.
 */
public interface GroupKeySessionStore {

    /** The stored material for one sender in one group epoch, or `null` when it is absent. */
    public suspend fun read(
        groupId: String,
        epoch: Long,
        senderId: String,
        identityKeyId: String,
    ): GroupSenderKeyMaterial?

    /** Stores [material], replacing the same sender/epoch entry. Invalid input is ignored. */
    public suspend fun write(
        groupId: String,
        epoch: Long,
        senderId: String,
        identityKeyId: String,
        material: GroupSenderKeyMaterial,
    )
}
