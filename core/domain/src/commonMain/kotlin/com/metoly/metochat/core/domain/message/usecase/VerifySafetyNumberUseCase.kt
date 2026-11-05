@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision

/**
 * Verifies a remote device's safety number — the number of this device and the peer key the
 * conversation is pinned to (ADR 0048 §2.2).
 *
 * Used when the user chooses to explicitly trust a device beyond TOFU: both people read the same
 * number off their screens (or compare it out of band) and the device is marked trusted. The number
 * is produced by [CryptoPlatform.safetyNumberOf], never by the server.
 */
public class VerifySafetyNumberUseCase(private val crypto: CryptoPlatform) {

    /**
     * Compares [enteredSafetyNumber] with the device's safety number. Returns
     * [TrustDecision.Trusted] when they match, [TrustDecision.Untrusted] otherwise.
     */
    public fun verify(
        deviceFingerprint: DeviceFingerprint,
        enteredSafetyNumber: String,
    ): TrustDecision {
        return if (deviceFingerprint.userId.value.isNotBlank() &&
            SafetyNumberComparison.matches(deviceFingerprint.fingerprint, enteredSafetyNumber)
        ) {
            TrustDecision.Trusted
        } else {
            TrustDecision.Untrusted
        }
    }

    /** Persist only after a complete comparison; merely calling this method is not verification. */
    public suspend fun trustDevice(
        deviceFingerprint: DeviceFingerprint,
        enteredSafetyNumber: String,
    ): TrustDecision {
        val comparison = verify(deviceFingerprint, enteredSafetyNumber)
        if (comparison != TrustDecision.Trusted) return comparison
        crypto.setDeviceTrusted(deviceFingerprint, trusted = true)
        return crypto.trustDevice(deviceFingerprint)
    }
}
