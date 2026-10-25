@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision

/**
 * Verifies a remote device's safety number — the fingerprint of the device key the conversation is
 * pinned to (ADR 0048 §2.2).
 *
 * Used when the user chooses to explicitly trust a device beyond TOFU: both people read the same
 * number off their screens (or compare it out of band) and the device is marked trusted. The number
 * itself is produced by [CryptoPlatform.fingerprintOf], never by the server.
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
        val expected = normalize(deviceFingerprint.fingerprint)
        val entered = normalize(enteredSafetyNumber)
        return if (entered.isNotEmpty() && expected.isNotEmpty() && entered == expected) {
            TrustDecision.Trusted
        } else {
            TrustDecision.Untrusted
        }
    }

    /** Marks a device as trusted after a successful comparison (TOFU Unknown → Trusted). */
    public suspend fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision {
        crypto.setDeviceTrusted(deviceFingerprint, trusted = true)
        return crypto.trustDevice(deviceFingerprint)
    }

    private fun normalize(safetyNumber: String): String =
        safetyNumber.filter { char -> char.isLetterOrDigit() }.uppercase().take(SAFETY_NUMBER_LENGTH)

    private companion object {
        /** The dialog shows the first 16 characters, grouped in fours. */
        const val SAFETY_NUMBER_LENGTH = 16
    }
}
