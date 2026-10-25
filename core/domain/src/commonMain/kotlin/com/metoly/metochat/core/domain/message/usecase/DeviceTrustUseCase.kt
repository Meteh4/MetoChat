@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.model.user.UserId

/**
 * Manages trust decisions for remote devices (ADR 0048).
 *
 * Trust-on-first-use (TOFU): the first sighting of a device is [TrustDecision.Unknown];
 * explicit user verification upgrades it to [TrustDecision.Trusted].
 */
public class DeviceTrustUseCase(private val crypto: CryptoPlatform) {

    /** Returns the trust decision for [deviceFingerprint]. */
    public fun trust(deviceFingerprint: DeviceFingerprint): TrustDecision =
        crypto.trustDevice(deviceFingerprint)

    /** Fingerprint string for a device public key, shown in safety-number comparison UI. */
    public fun fingerprintOf(publicKey: String): String =
        crypto.fingerprintOf(publicKey)
}
