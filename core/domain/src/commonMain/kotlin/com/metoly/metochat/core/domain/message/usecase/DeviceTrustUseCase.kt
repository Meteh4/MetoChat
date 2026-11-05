@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.model.user.UserId

/**
 * Manages trust decisions for remote devices (ADR 0048).
 *
 * Trust-on-first-use (TOFU): the first sighting of a device is [TrustDecision.Unknown]; explicit
 * user verification upgrades it to [TrustDecision.Trusted] for that peer account and key pair.
 * Unscoped legacy trust records are ignored. The pin protects against *later* substitutions;
 * a local comparison record reflects the user's assertion that the number came from the peer
 * through an independent channel, not a proof of real-world identity or a normal-chat badge.
 */
public class DeviceTrustUseCase(private val crypto: CryptoPlatform) {

    /** Returns the trust decision for [deviceFingerprint]. */
    public fun trust(deviceFingerprint: DeviceFingerprint): TrustDecision =
        crypto.trustDevice(deviceFingerprint)

    /** Fingerprint string for a device public key, shown in safety-number comparison UI. */
    public fun fingerprintOf(publicKey: String): String =
        crypto.fingerprintOf(publicKey)

    /**
     * The safety number of this device and the peer key [peerKey] — the number the two people read
     * off their screens and compare (ADR 0048 §2.2), `null` when this device has no identity yet.
     *
     * It covers both keys, so both screens show the same string; see
     * [CryptoPlatform.safetyNumberOf].
     */
    public fun safetyNumberOf(peerKey: String): String? = crypto.safetyNumberOf(peerKey)

    /**
     * The number a user compares out of band with [userId]'s device, as the trust store keys it:
     * the safety number of this device and the peer key the conversation is pinned to.
     */
    public fun fingerprintOfPeerKey(userId: UserId, peerKey: String): DeviceFingerprint? =
        safetyNumberOf(peerKey)?.let { number ->
            DeviceFingerprint(userId = userId, deviceId = "", fingerprint = number)
        }

    /** Stores verification, or durably rejects this account and number after a reported mismatch. */
    public suspend fun setTrusted(deviceFingerprint: DeviceFingerprint, trusted: Boolean) {
        crypto.setDeviceTrusted(deviceFingerprint, trusted)
    }
}
