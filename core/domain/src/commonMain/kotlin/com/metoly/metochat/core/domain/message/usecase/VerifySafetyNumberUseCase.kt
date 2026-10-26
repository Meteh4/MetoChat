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
        // Compared whole: a prefix match would let a number that merely starts the same be
        // accepted (and would halve what an attacker has to find).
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

    /** Spaces, dashes and lower case are the user's business, not part of the number. */
    private fun normalize(safetyNumber: String): String =
        safetyNumber.filter { char -> char.isLetterOrDigit() }.uppercase()
}
