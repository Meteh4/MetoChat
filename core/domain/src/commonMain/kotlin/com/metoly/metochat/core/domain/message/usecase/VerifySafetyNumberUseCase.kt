@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision

/**
 * Verifies a remote device's safety number / fingerprint during manual device verification.
 *
 * Used when the user chooses to explicitly trust a device beyond TOFU (ADR 0048 §2.2).
 */
public class VerifySafetyNumberUseCase(private val crypto: CryptoPlatform) {

    /**
     * Compares [enteredSafetyNumber] with the device's fingerprint. Returns [TrustDecision.Trusted]
     * when they match, [TrustDecision.Untrusted] otherwise.
     */
    public fun verify(
        deviceFingerprint: DeviceFingerprint,
        enteredSafetyNumber: String,
    ): TrustDecision {
        val expected = crypto.fingerprintOf(deviceFingerprint.fingerprint)
        // The dialog shows the number in groups of four; users type the spaces (or none).
        val entered = enteredSafetyNumber.filter { char -> char.isLetterOrDigit() }
        return if (expected == entered) {
            TrustDecision.Trusted
        } else {
            TrustDecision.Untrusted
        }
    }

    /** Marks a device as trusted (upgrades TOFU Unknown → Trusted). */
    public fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision =
        crypto.trustDevice(deviceFingerprint)
}
