@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.GroupMessageCipher
import com.metoly.metochat.core.crypto.GroupMessageSignature
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.domain.group.GroupKeySessionStore
import com.metoly.metochat.core.domain.group.GroupMemberIdentity
import com.metoly.metochat.core.domain.group.GroupMemberKeyPins
import com.metoly.metochat.core.domain.group.GroupSenderKeyContext
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopes
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial
import com.metoly.metochat.core.domain.group.groupKeyRecipients
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource

/** What happened when this device tried to publish its sender key for the current epoch. */
internal sealed interface GroupSenderKeyPublication {

    /** The epoch key exists locally, with the signing private key needed to send. */
    data class Ready(
        val epoch: Long,
        val senderKeyId: String,
        val material: GroupSenderKeyMaterial,
    ) : GroupSenderKeyPublication

    /** Membership changed under us; the caller must take a fresh snapshot and start again. */
    data class StaleEpoch(val observedEpoch: Long) : GroupSenderKeyPublication

    /** This account is no longer listed in the group: it must not encrypt or send. */
    data object NotAMember : GroupSenderKeyPublication

    /** At least one member has no published key, so a complete recipient set cannot be built. */
    data object MemberKeyUnavailable : GroupSenderKeyPublication

    /** A member's directory key no longer matches its pin (or the server replaced our own key). */
    data object MemberKeyChanged : GroupSenderKeyPublication

    /** Another device of this account published this epoch and its self envelope did not open. */
    data object AlreadyPublished : GroupSenderKeyPublication

    /** Transport or unexpected failure; nothing may be sent in the clear as a fallback. */
    data object Failed : GroupSenderKeyPublication
}

/**
 * Publishes and reads epoch sender keys for one group (ADR 0057).
 *
 * Distribution is all-or-nothing: every member, the sender included, gets exactly one envelope or
 * nothing is published. A missing key, a changed pinned key, a snapshot naming a different key for
 * this account, or a stale epoch all fail closed. Nothing here falls back to plaintext, and a key
 * is only stored after the server accepted the whole batch or a self envelope proved it exists.
 *
 * This class does not authenticate the member list itself: [GroupKeyRemoteDataSource] is an
 * untrusted source, so pins catch substitution but not a server that omits a member on first
 * contact or rolls back a whole epoch.
 */
internal class GroupSenderKeyDistributor(
    private val crypto: CryptoPlatform,
    private val remote: GroupKeyRemoteDataSource,
    private val store: GroupKeySessionStore,
    private val pins: GroupMemberKeyPins,
    private val envelopes: GroupSenderKeyEnvelopes,
    private val selfUserId: () -> String?,
    private val signatures: GroupMessageSignature = GroupMessageSignature(),
    private val cipher: GroupMessageCipher = GroupMessageCipher(),
    private val remoteCodeOf: (Throwable) -> String? = { (it.toRemoteFailure() as? RemoteFailure.Domain)?.code },
) {

    /** Ensures this device has an epoch key with its signing private key, publishing one if needed. */
    suspend fun publishOwnSenderKey(groupId: String): GroupSenderKeyPublication {
        val selfId = selfUserId() ?: return GroupSenderKeyPublication.Failed
        val identity = crypto.identityOrNull() ?: return GroupSenderKeyPublication.Failed
        val snapshot = runCatching { remote.fetchSnapshot(groupId) }.getOrNull()
            ?: return GroupSenderKeyPublication.Failed
        if (snapshot.isEmpty()) return GroupSenderKeyPublication.Failed
        val epoch = snapshot.first().epoch.toLong()
        if (epoch <= 0 || epoch > Int.MAX_VALUE || snapshot.any { it.epoch.toLong() != epoch }) {
            return GroupSenderKeyPublication.Failed
        }
        if (snapshot.map { it.memberId }.toSet().size != snapshot.size) return GroupSenderKeyPublication.Failed
        val own = snapshot.singleOrNull { it.memberId == selfId } ?: return GroupSenderKeyPublication.NotAMember
        // The server must not be able to name somebody else's key for this account.
        if (own.publicKey != identity.publicKey) return GroupSenderKeyPublication.MemberKeyChanged

        val identities = ArrayList<GroupMemberIdentity>(snapshot.size)
        for (member in snapshot) {
            if (member.memberId == selfId) {
                identities += GroupMemberIdentity(selfId, identity.publicKey, identity.publicKey)
                continue
            }
            val key = member.publicKey ?: return GroupSenderKeyPublication.MemberKeyUnavailable
            val pinned = pins.pinnedKey(groupId, member.memberId)
            when {
                pinned == null -> if (!pins.pinFirstSeen(groupId, member.memberId, key)) {
                    return GroupSenderKeyPublication.MemberKeyChanged
                }
                pinned != key -> return GroupSenderKeyPublication.MemberKeyChanged
            }
            identities += GroupMemberIdentity(member.memberId, key, key)
        }
        val recipients = groupKeyRecipients(groupId, epoch, selfId, snapshot.map { it.memberId }, identities)
            ?: return GroupSenderKeyPublication.Failed

        store.read(groupId, epoch, selfId, identity.keyId)
            ?.takeIf { it.signingPrivateKey != null }
            ?.let { return GroupSenderKeyPublication.Ready(epoch, identity.keyId, it) }

        val signing = runCatching { signatures.generateKeyPair() }.getOrNull()
            ?: return GroupSenderKeyPublication.Failed
        val material = GroupSenderKeyMaterial(cipher.newSenderKey(), signing.publicKey, signing.privateKey)
        val deliveries = ArrayList<GroupKeyDeliveryWriteDto>(recipients.recipients.size)
        for (member in recipients.recipients) {
            // Only the self-addressed envelope carries the signing private key. The envelope codec
            // rejects a peer delivery with that key, so strip it before sealing for any other member.
            val delivered = if (member.userId == selfId) {
                material
            } else {
                GroupSenderKeyMaterial(material.encryptionKey, material.signingPublicKey)
            }
            val sealed = envelopes.seal(
                GroupSenderKeyContext(groupId, epoch, selfId, member.userId),
                delivered,
                member.directoryKey ?: return GroupSenderKeyPublication.Failed,
            ) ?: return GroupSenderKeyPublication.Failed
            deliveries += GroupKeyDeliveryWriteDto(member.userId, sealed.ciphertext, sealed.nonce, sealed.senderKeyId)
        }
        val failure = runCatching { remote.publishDeliveries(groupId, epoch.toInt(), deliveries) }.exceptionOrNull()
        if (failure != null) {
            return when (remoteCodeOf(failure)) {
                RemoteErrorCodes.GROUP_E2EE_STALE_EPOCH -> GroupSenderKeyPublication.StaleEpoch(epoch)
                RemoteErrorCodes.GROUP_E2EE_ALREADY_PUBLISHED ->
                    recoverSelf(groupId, epoch, selfId, identity.publicKey, identity.keyId)
                        ?.let { GroupSenderKeyPublication.Ready(epoch, identity.keyId, it) }
                        ?: GroupSenderKeyPublication.AlreadyPublished
                else -> GroupSenderKeyPublication.Failed
            }
        }
        store.write(groupId, epoch, selfId, identity.keyId, material)
        return GroupSenderKeyPublication.Ready(epoch, identity.keyId, material)
    }

    /**
     * The current member ids of [groupId] as the server reports them, or `null` when the answer
     * cannot be trusted (a failed read, an empty list, or a snapshot naming somebody twice).
     *
     * Membership is what a group tally needs: a ballot from somebody who is not in the group is not
     * counted, and the viewer has to be a member for the count to mean anything to them.
     */
    suspend fun memberIds(groupId: String): Set<String>? {
        if (groupId.isBlank()) return null
        val snapshot = runCatching { remote.fetchSnapshot(groupId) }.getOrNull() ?: return null
        if (snapshot.isEmpty()) return null
        val ids = snapshot.map { it.memberId }.toSet()
        return ids.takeIf { it.size == snapshot.size }
    }

    /**
     * The epoch key of [senderId], from local storage or by opening the delivery addressed to this
     * account. A sender without an accepted pin is refused rather than trusted.
     */
    suspend fun senderKey(groupId: String, epoch: Long, senderId: String): GroupSenderKeyMaterial? {
        if (epoch <= 0) return null
        val selfId = selfUserId() ?: return null
        val identity = crypto.identityOrNull() ?: return null
        val expectedSenderKey = if (senderId == selfId) {
            identity.publicKey
        } else {
            pins.pinnedKey(groupId, senderId) ?: return null
        }
        // A previously opened peer key must not outlive the sender pin that authenticated it.
        // Scope its local cache entry by both this device's identity and that sender's fingerprint;
        // after a pin change, the old entry cannot be returned without opening a new envelope.
        val cacheScope = if (senderId == selfId) identity.keyId else
            "${identity.keyId}_${crypto.fingerprintOf(expectedSenderKey)}"
        store.read(groupId, epoch, senderId, cacheScope)?.let { return it }

        val deliveries = runCatching { fetchDeliveries(groupId, epoch) }.getOrNull() ?: return null
        val delivery = deliveries.filter { it.senderId == senderId }.singleOrNull() ?: return null
        val opened = envelopes.open(
            EncryptedMessage(delivery.ciphertext, delivery.nonce, delivery.senderKeyId),
            GroupSenderKeyContext(groupId, epoch, senderId, selfId),
            expectedSenderKey,
        ) ?: return null
        store.write(groupId, epoch, senderId, cacheScope, opened)
        return opened
    }

    private suspend fun fetchDeliveries(groupId: String, epoch: Long) =
        remote.fetchDeliveries(groupId, epoch.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

    /** A linked device opens the account-addressed envelope of a batch another device published. */
    private suspend fun recoverSelf(
        groupId: String,
        epoch: Long,
        selfId: String,
        publicKey: String,
        keyId: String,
    ): GroupSenderKeyMaterial? {
        val deliveries = runCatching { fetchDeliveries(groupId, epoch) }.getOrNull() ?: return null
        val opened = deliveries
            .filter { it.senderId == selfId }
            .mapNotNull { delivery ->
                envelopes.open(
                    EncryptedMessage(delivery.ciphertext, delivery.nonce, delivery.senderKeyId),
                    GroupSenderKeyContext(groupId, epoch, selfId, selfId),
                    publicKey,
                )
            }
            .firstOrNull { it.signingPrivateKey != null }
            ?: return null
        store.write(groupId, epoch, selfId, keyId, opened)
        return opened
    }
}
