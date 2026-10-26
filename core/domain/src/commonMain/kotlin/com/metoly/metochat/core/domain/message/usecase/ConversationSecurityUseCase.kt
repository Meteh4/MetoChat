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
     * What a chat says about its encryption today (ADR 0048 §2.2): the number of the key in use,
     * whether the user verified it, and — when the peer has a new key the pin does not cover — the
     * number that would replace it.
     *
     * @property safetyNumber the safety number of the pinned key, the one both screens show now.
     * @property isVerified the user compared [safetyNumber] out of band.
     * @property changedSafetyNumber the safety number of the key the directory now publishes for
     *   the peer, `null` while the pin is current. Non-null means the peer reinstalled (or restored
     *   another key): messages sealed after that cannot be opened, and sending still targets the
     *   retired key — so the chat shows the choice and pins nothing until the user accepts.
     */
    public data class ConversationSecurity(
        val safetyNumber: String,
        val isVerified: Boolean,
        val changedSafetyNumber: String? = null,
    )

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
        return fingerprintOf(peerId, safetyNumber)
    }

    /** [safetyNumber] as the trust store keys it, under [peerId]. */
    private fun fingerprintOf(peerId: UserId?, safetyNumber: String): DeviceFingerprint =
        DeviceFingerprint(userId = peerId ?: UserId(""), deviceId = "", fingerprint = safetyNumber)

    /**
     * Whether [conversationId] is end-to-end encrypted — including a new chat whose peer key is
     * still on its way, which the screen must already treat as encrypted.
     */
    public suspend fun isEndToEnd(conversationId: ConversationId): Boolean =
        keys.isEndToEnd(conversationId)

    /**
     * The chat's security state, with the peer key re-checked against the directory first.
     *
     * The re-check is what makes a reinstall on the other side visible instead of silent: a pin is
     * written once, so without asking, the chat would keep showing the number of a key the peer no
     * longer holds and refuse every new message with nobody to tell (ADR 0048 §2.2). It is
     * throttled inside the key store, so calling it on every emission is safe.
     */
    public suspend fun stateOf(
        conversationId: ConversationId,
        peerId: UserId?,
    ): ConversationSecurity? {
        val peerKey = keys.pinnedPeerKey(conversationId) ?: return null
        val safetyNumber = deviceTrust.safetyNumberOf(peerKey) ?: return null
        keys.refreshPeerKey(conversationId)
        val changed = keys.pendingPeerKey(conversationId)
            ?.let { pending -> deviceTrust.safetyNumberOf(pending) }
            ?.takeIf { pending -> pending != safetyNumber }
        return ConversationSecurity(
            safetyNumber = safetyNumber,
            isVerified = isVerified(fingerprintOf(peerId, safetyNumber)),
            changedSafetyNumber = changed,
        )
    }

    /**
     * Pins the peer key the directory holds — the user read the new safety number off the peer's
     * screen and accepted it. Returns `true` when the key in use changed, which is what the chat
     * needs to know to open its sealed rows again.
     */
    public suspend fun acceptKeyChange(conversationId: ConversationId): Boolean =
        keys.acceptPeerKeyChange(conversationId) != null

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
