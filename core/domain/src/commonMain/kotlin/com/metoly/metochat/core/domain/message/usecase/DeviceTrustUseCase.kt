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
 * user verification upgrades it to [TrustDecision.Trusted]. The pins that actually protect the
 * conversation are the peer keys it was activated with — this is the *user-facing* badge over them.
 */
public class DeviceTrustUseCase(private val crypto: CryptoPlatform) {

    /** Returns the trust decision for [deviceFingerprint]. */
    public fun trust(deviceFingerprint: DeviceFingerprint): TrustDecision =
        crypto.trustDevice(deviceFingerprint)

    /** Fingerprint string for a device public key, shown in safety-number comparison UI. */
    public fun fingerprintOf(publicKey: String): String =
        crypto.fingerprintOf(publicKey)

    /**
     * The fingerprint a user compares out of band for [userId]'s device: the safety number of the
     * peer key the conversation is pinned to.
     */
    public fun fingerprintOfPeerKey(userId: UserId, peerKey: String): DeviceFingerprint =
        DeviceFingerprint(
            userId = userId,
            deviceId = "",
            fingerprint = crypto.fingerprintOf(peerKey),
        )

    /** Records the user's verification of [deviceFingerprint] (or withdraws it). */
    public suspend fun setTrusted(deviceFingerprint: DeviceFingerprint, trusted: Boolean) {
        crypto.setDeviceTrusted(deviceFingerprint, trusted)
    }
}
