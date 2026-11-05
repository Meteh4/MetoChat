@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Security details for an encrypted chat (ADR 0048 §2.2, ADR 0060): the safety number of the two
 * devices and the locally recorded optional comparison, separate from the normal E2EE indicator.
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

    /** Recalculate security details when a local pin or identity becomes ready. */
    public fun observeKeyChanges(conversationId: ConversationId): Flow<Unit> = keys.observeKeyChanges(conversationId)

    /**
     * What a chat says about its encryption today (ADR 0048 §2.2): the number of the key in use,
     * whether the user verified it, and — when the peer has a new key the pin does not cover — the
     * number that would replace it.
     *
     * @property safetyNumber the safety number of the pinned key, the one both screens show now.
     * @property isVerified a local record of a scanned peer number or the user's explicit
     *   assertion that they compared [safetyNumber] independently; it does not prove identity.
     * @property changedSafetyNumber the safety number of the key the directory now publishes for
     *   the peer, `null` while the pin is current. Non-null may mean a reinstall, a restore or a
     *   server substitution; the client cannot tell which. It keeps the old pin until comparison.
     * @property isRejected the user explicitly reported this pinned number as a mismatch. Unlike
     *   a first-contact unknown key, it must never be allowed to send without a new comparison.
     * @property isPeerIdentified the displayed account agrees with the account bound to the pin.
     */
    @Serializable
    public data class ConversationSecurity(
        val safetyNumber: String,
        val isVerified: Boolean,
        val changedSafetyNumber: String? = null,
        val isRejected: Boolean = false,
        val isPeerIdentified: Boolean = false,
    )

    /**
     * The safety number of [conversationId], or `null` when the chat is not encrypted (nothing
     * pinned) or this device has no identity yet.
     *
     * [peerId] is required: verification without an identified peer account is meaningless.
     */
    public suspend fun fingerprintOf(
        conversationId: ConversationId,
        peerId: UserId?,
    ): DeviceFingerprint? {
        val user = peerId ?: return null
        val peerKey = keys.peerKeyForVerification(conversationId) ?: return null
        if (keys.peerAccountOf(conversationId) != user) return null
        val safetyNumber = deviceTrust.safetyNumberOf(peerKey) ?: return null
        return fingerprintOf(user, safetyNumber)
    }

    /** [safetyNumber] as the trust store keys it, under [peerId]. */
    private fun fingerprintOf(peerId: UserId, safetyNumber: String): DeviceFingerprint =
        DeviceFingerprint(userId = peerId, deviceId = "", fingerprint = safetyNumber)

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
        val peerKey = keys.peerKeyForVerification(conversationId) ?: return null
        val safetyNumber = deviceTrust.safetyNumberOf(peerKey) ?: return null
        keys.refreshPeerKey(conversationId)
        val changed = keys.pendingPeerKey(conversationId)
            ?.let { pending -> deviceTrust.safetyNumberOf(pending) }
            ?.takeIf { pending -> pending != safetyNumber }
        val identified = peerId != null && keys.peerAccountOf(conversationId) == peerId
        val decision = if (identified) {
            deviceTrust.trust(fingerprintOf(requireNotNull(peerId), safetyNumber))
        } else {
            TrustDecision.Unknown
        }
        return ConversationSecurity(
            safetyNumber = safetyNumber,
            isVerified = changed == null && decision == TrustDecision.Trusted,
            changedSafetyNumber = changed,
            isRejected = decision == TrustDecision.Untrusted,
            isPeerIdentified = identified,
        )
    }

    /**
     * Pins the *same* pending key whose [shownSafetyNumber] was displayed, only after the user
     * supplied [enteredSafetyNumber] from the peer on an independent channel. A changed candidate,
     * mismatch or unknown peer leaves the old pin in place. A successful comparison verifies this
     * peer's new key as well; clicking a confirmation button alone is not proof of identity.
     */
    public suspend fun acceptKeyChange(
        conversationId: ConversationId,
        peerId: UserId?,
        shownSafetyNumber: String,
        enteredSafetyNumber: String,
    ): Boolean {
        val user = peerId ?: return false
        if (keys.peerAccountOf(conversationId) != user) return false
        val oldKey = keys.pinnedPeerKey(conversationId) ?: return false
        val candidate = keys.pendingPeerKey(conversationId) ?: return false
        val number = deviceTrust.safetyNumberOf(candidate) ?: return false
        if (oldKey == candidate || number != shownSafetyNumber) return false
        if (!SafetyNumberComparison.matches(number, enteredSafetyNumber)) {
            reportMismatch(conversationId, user)
            return false
        }
        // Persist the verification before changing the pin. A storage failure must not leave a
        // re-pinned conversation with a stale badge; losing the old badge on a racing candidate is
        // conservative and the user can compare the original number again.
        deviceTrust.safetyNumberOf(oldKey)?.let { oldNumber ->
            deviceTrust.setTrusted(fingerprintOf(user, oldNumber), trusted = false)
        }
        deviceTrust.setTrusted(fingerprintOf(user, number), trusted = true)
        return keys.acceptPeerKeyChange(conversationId, expectedPeerKey = candidate) == candidate
    }

    /**
     * A reported mismatch invalidates an earlier verification of this account/key pair as well.
     * Otherwise a mistyped re-check could leave the chat authorised to send despite a warning.
     * The refusal persists across restarts until the person verifies again independently.
     */
    public suspend fun reportMismatch(conversationId: ConversationId, peerId: UserId?): Boolean {
        val fingerprint = fingerprintOf(conversationId, peerId) ?: return false
        deviceTrust.setTrusted(fingerprint, trusted = false)
        return true
    }

    /**
     * Record the user's explicit claim that they compared the displayed number with the person
     * outside this chat. This is a local attestation, not cryptographic proof of the number's
     * source: the UI must never call it simply because the number on this device matches itself.
     *
     * Only an account-bound, unchanged first-contact pin can be marked this way. A rejected key
     * needs the other person's complete number or QR, and a changed key needs [acceptKeyChange].
     * Recheck after the durable write: a newly pending candidate cannot inherit the record for
     * the previously displayed key. Do not reject the old key unless a mismatch was reported.
     */
    public suspend fun recordManualComparison(
        conversationId: ConversationId,
        peerId: UserId?,
        shownSafetyNumber: String,
    ): Boolean {
        val user = peerId ?: return false
        if (!keys.isEndToEnd(conversationId)) return false
        val pinned = keys.pinnedPeerKey(conversationId) ?: return false
        if (keys.peerAccountOf(conversationId) != user) return false
        val number = deviceTrust.safetyNumberOf(pinned) ?: return false
        if (number != shownSafetyNumber) return false
        keys.refreshPeerKey(conversationId)
        if (keys.pendingPeerKey(conversationId) != null ||
            keys.pinnedPeerKey(conversationId) != pinned || keys.peerAccountOf(conversationId) != user
        ) return false
        val fingerprint = fingerprintOf(user, number)
        if (deviceTrust.trust(fingerprint) != TrustDecision.Unknown) return false
        deviceTrust.setTrusted(fingerprint, trusted = true)
        if (keys.pendingPeerKey(conversationId) != null ||
            keys.pinnedPeerKey(conversationId) != pinned || keys.peerAccountOf(conversationId) != user
        ) return false
        return deviceTrust.trust(fingerprint) == TrustDecision.Trusted
    }

    /** Whether the user compared [fingerprint] out of band (trust on first use, upgraded). */
    public fun isVerified(fingerprint: DeviceFingerprint): Boolean =
        deviceTrust.trust(fingerprint) == TrustDecision.Trusted

    /**
     * Persists a peer-scoped comparison. The UI must obtain [enteredSafetyNumber] from the other
     * person on an independent channel; an in-app equality check alone cannot prove its source.
     */
    public suspend fun verify(
        fingerprint: DeviceFingerprint,
        enteredSafetyNumber: String,
    ): TrustDecision {
        if (fingerprint.userId.value.isBlank() ||
            !SafetyNumberComparison.matches(fingerprint.fingerprint, enteredSafetyNumber)
        ) return TrustDecision.Untrusted
        deviceTrust.setTrusted(fingerprint, trusted = true)
        return deviceTrust.trust(fingerprint)
    }
}
