@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.EncryptedGroupMessage
import com.metoly.metochat.core.crypto.GroupMessageCipher
import com.metoly.metochat.core.crypto.GroupMessageSignatureContext
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial

/** Why a group message could not be sealed. Every value means "do not send anything". */
internal enum class GroupMessageRefusal {
    /** The membership changed or moved under this attempt; re-read the group before retrying. */
    STALE_EPOCH,

    /** This account is no longer a member and must not encrypt for the group. */
    NOT_A_MEMBER,

    /** A member has no published key or its key changed; the batch must not be sent. */
    MEMBER_KEY_UNAVAILABLE,

    /** Another device of this account published the epoch and its envelope did not open. */
    ALREADY_PUBLISHED,

    /** The message, client id or signing key was unusable. */
    INVALID,

    /** Transport or an unexpected failure. */
    FAILED,
}

/** The result of sealing one group message; only [Sealed] may reach the server. */
internal sealed interface GroupMessageSeal {
    data class Sealed(
        val epoch: Long,
        val senderKeyId: String,
        val message: EncryptedGroupMessage,
    ) : GroupMessageSeal

    data class Refused(val reason: GroupMessageRefusal) : GroupMessageSeal
}

/**
 * Seals and opens group messages for the current membership epoch (ADR 0057).
 *
 * Sealing first obtains this device's epoch sender key through [GroupSenderKeyDistributor], which
 * publishes a complete batch or refuses. A refusal is returned as-is: there is deliberately no
 * plaintext fallback and no "send anyway", because a downgrade would be invisible to the reader.
 *
 * Opening verifies the independent signature with the sender's key from the epoch before AEAD
 * decryption, so a group member who holds the shared sender key still cannot impersonate another
 * member. A message for an epoch this device never held simply does not open.
 *
 * The message `clientId` is part of the signed context; the same value must be used when the row
 * is stored and when it is opened.
 */
internal class GroupMessageCipherSession(
    private val distributor: GroupSenderKeyDistributor,
    private val selfUserId: () -> String?,
    private val cipher: GroupMessageCipher = GroupMessageCipher(),
    private val maxPlaintextBytes: Int = MAX_PLAINTEXT_BYTES,
) {

    suspend fun seal(groupId: String, clientId: String, plaintext: ByteArray): GroupMessageSeal {
        val selfId = selfUserId()?.takeIf { it.isNotBlank() } ?: return refuse(GroupMessageRefusal.FAILED)
        if (groupId.isBlank() || clientId.isBlank() || plaintext.isEmpty() || plaintext.size > maxPlaintextBytes) {
            return refuse(GroupMessageRefusal.INVALID)
        }
        return when (val publication = distributor.publishOwnSenderKey(groupId)) {
            is GroupSenderKeyPublication.Ready -> {
                val signingPrivateKey = publication.material.signingPrivateKey
                    ?: return refuse(GroupMessageRefusal.INVALID)
                val sealed = cipher.seal(
                    GroupMessageSignatureContext(groupId, publication.epoch, selfId, clientId),
                    plaintext,
                    publication.material.encryptionKey,
                    signingPrivateKey,
                ) ?: return refuse(GroupMessageRefusal.FAILED)
                GroupMessageSeal.Sealed(publication.epoch, publication.senderKeyId, sealed)
            }
            is GroupSenderKeyPublication.StaleEpoch -> refuse(GroupMessageRefusal.STALE_EPOCH)
            GroupSenderKeyPublication.NotAMember -> refuse(GroupMessageRefusal.NOT_A_MEMBER)
            GroupSenderKeyPublication.MemberKeyUnavailable,
            GroupSenderKeyPublication.MemberKeyChanged,
            -> refuse(GroupMessageRefusal.MEMBER_KEY_UNAVAILABLE)
            GroupSenderKeyPublication.AlreadyPublished -> refuse(GroupMessageRefusal.ALREADY_PUBLISHED)
            GroupSenderKeyPublication.Failed -> refuse(GroupMessageRefusal.FAILED)
        }
    }

    /** The current member ids of [groupId], or `null` when the server did not answer usefully. */
    suspend fun members(groupId: String): Set<String>? = distributor.memberIds(groupId)

    /** Returns the plaintext, or null for a missing epoch key, a wrong key, or any tampering. */
    suspend fun open(
        groupId: String,
        epoch: Long,
        senderId: String,
        clientId: String,
        ciphertext: String,
        nonce: String,
        signature: String,
    ): ByteArray? {
        if (groupId.isBlank() || senderId.isBlank() || clientId.isBlank() || epoch <= 0 ||
            ciphertext.isEmpty() || nonce.isEmpty() || signature.isEmpty()
        ) return null
        val material: GroupSenderKeyMaterial = distributor.senderKey(groupId, epoch, senderId) ?: return null
        return cipher.open(
            GroupMessageSignatureContext(groupId, epoch, senderId, clientId),
            EncryptedGroupMessage(ciphertext, nonce, signature),
            material.encryptionKey,
            material.signingPublicKey,
        )
    }

    private fun refuse(reason: GroupMessageRefusal): GroupMessageSeal = GroupMessageSeal.Refused(reason)

    private companion object {
        /** Matches [GroupMessageCipher]'s own cap, so a message cannot be sealed but never opened. */
        const val MAX_PLAINTEXT_BYTES = 24576
    }
}
