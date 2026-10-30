@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

/** A member's directory key and independently accepted identity pin, never a private key. */
public data class GroupMemberIdentity(
    val userId: String,
    val directoryKey: String?,
    val pinnedKey: String?,
)

/** The complete set of authenticated recipients for a single membership epoch. */
public data class GroupKeyRecipients(
    val groupId: String,
    val epoch: Long,
    val senderId: String,
    val recipients: List<GroupMemberIdentity>,
)

/**
 * Validates one membership snapshot before distributing a fresh sender key. Returns null rather
 * than returning a partial recipient list if a key is missing, changed, duplicated or unpinned.
 * [identities] must include the sender, whose key/pin come from the local identity. The caller
 * must independently authenticate the source of [memberIds] and atomically check [epoch] when
 * publishing; this validation alone cannot detect a server omitting a member or rolling back an
 * entire membership snapshot. A TOFU pin, if allowed, must be persisted before calling this.
 */
public fun groupKeyRecipients(
    groupId: String,
    epoch: Long,
    senderId: String,
    memberIds: List<String>,
    identities: List<GroupMemberIdentity>,
): GroupKeyRecipients? {
    fun validId(id: String): Boolean = id.isNotBlank() && id.length <= MAX_ID_LENGTH
    if (!validId(groupId) || !validId(senderId) || epoch <= 0 || memberIds.isEmpty() ||
        memberIds.size > MAX_MEMBERS || memberIds.any { !validId(it) } ||
        memberIds.toSet().size != memberIds.size || senderId !in memberIds ||
        identities.size != memberIds.size || identities.map { it.userId }.toSet().size != identities.size
    ) return null
    val members = memberIds.toSet()
    if (identities.any { identity ->
            identity.userId !in members || identity.directoryKey.isNullOrBlank() ||
                identity.directoryKey.length > MAX_KEY_LENGTH || identity.pinnedKey != identity.directoryKey
        }
    ) return null
    // One key representing different accounts would collapse identity-bound authentication.
    if (identities.map { it.directoryKey }.toSet().size != identities.size) return null
    return GroupKeyRecipients(groupId, epoch, senderId, identities.sortedBy { it.userId })
}

private const val MAX_MEMBERS: Int = 100
private const val MAX_ID_LENGTH: Int = 128
private const val MAX_KEY_LENGTH: Int = 1024
