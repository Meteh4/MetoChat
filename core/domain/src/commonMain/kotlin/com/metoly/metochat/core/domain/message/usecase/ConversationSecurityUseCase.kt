@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId

/**
 * What a chat shows about its encryption (ADR 0048 §2.2): the safety number of the two devices that
 * talk in it, and whether the user has compared that number yet.
 *
 * The number covers *both* keys — this device's identity and the peer key the conversation is
 * pinned to — so both people see the same string on their screens. That is the whole point: a
 * server that slipped a key of its own in the middle would leave the two screens showing numbers
 * that do not match.
 *
 * `null` everywhere a chat is not end-to-end encrypted (a legacy plaintext chat, a group, or a new
 * chat whose peer key is not pinned yet): there is nothing to compare then, and the screen stays
 * quiet rather than claiming a protection the chat does not have.
 */
public class ConversationSecurityUseCase(
    private val keys: E2eeDeviceKeys,
    private val deviceTrust: DeviceTrustUseCase,
) {

    /**
     * The safety number of [conversationId], or `null` when the chat is not encrypted (nothing
     * pinned) or this device has no identity yet.
     *
     * [peerId] is only carried along because the trust store records who the number belongs to.
     */
    public suspend fun fingerprintOf(
        conversationId: ConversationId,
        peerId: UserId?,
    ): DeviceFingerprint? {
        val peerKey = keys.pinnedPeerKey(conversationId) ?: return null
        val safetyNumber = deviceTrust.safetyNumberOf(peerKey) ?: return null
        return DeviceFingerprint(
            userId = peerId ?: UserId(""),
            deviceId = "",
            fingerprint = safetyNumber,
        )
    }

    /**
     * Whether [conversationId] is end-to-end encrypted — including a new chat whose peer key is
     * still on its way, which the screen must already treat as encrypted.
     */
    public suspend fun isEndToEnd(conversationId: ConversationId): Boolean =
        keys.isEndToEnd(conversationId)

    /** Whether the user compared [fingerprint] out of band (trust on first use, upgraded). */
    public fun isVerified(fingerprint: DeviceFingerprint): Boolean =
        deviceTrust.trust(fingerprint) == TrustDecision.Trusted

    /**
     * Records that the user read [fingerprint] off the peer's screen and it matched: the peer's
     * device stops being merely trusted on first use and becomes a device they checked.
     */
    public suspend fun verify(fingerprint: DeviceFingerprint): TrustDecision {
        deviceTrust.setTrusted(fingerprint, trusted = true)
        return deviceTrust.trust(fingerprint)
    }
}
