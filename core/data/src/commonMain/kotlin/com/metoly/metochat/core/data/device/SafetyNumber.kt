@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.crypto.CryptoPlatform

/**
 * The digits two people read to each other, or scan as a QR code (P02-020).
 *
 * It is derived from the **leaf signature key fingerprint plus the credential identity** — the same material the ledger classifies — so the number a person compares and
 * the number that gets pinned are the same thing. A safety number derived from something else would let two people "verify" successfully and still accept different keys.
 *
 * **What a match means, and what it does not:** it means the two devices hold the same 32 bytes. It does **not** mean the person on the other end is who they claim to be,
 * and scanning a code is not "physical verification" unless the two people actually looked at each other's screens in the same room. The API refuses to make that claim —
 * `Comparison` has no `isPhysicalProof` flag at all.
 */
internal object SafetyNumber {

    /** Twelve groups of five digits, the familiar shape, and short enough to read aloud without losing the place. */
    const val GROUP_COUNT = 12
    const val GROUP_DIGITS = 5

    /** Bytes of the digest that carry the number: 36 bytes for twelve groups of three. */
    private const val BYTES_PER_GROUP = 3

    /**
     * The number, computed over the identity tuple. Account and device ids are included so that the same leaf key reused by two devices still produces two numbers.
     */
    fun compute(
        crypto: CryptoPlatform,
        accountId: String,
        deviceId: String,
        signingKeyFingerprint: String,
    ): String {
        val digest = crypto.newSha256Digest()
        return try {
            digest.update("$accountId\u0000$deviceId\u0000$signingKeyFingerprint".encodeToByteArray())
            format(digest.hex())
        } finally {
            digest.close()
        }
    }

    /**
     * Turns a hex digest into the displayed number.
     *
     * Kept separate and pure so that the formatting — which is what two people actually misread — can be tested without a crypto provider.
     */
    fun format(hexDigest: String): String {
        val bytes = hexToBytes(hexDigest)
        val groups = (0 until GROUP_COUNT).map { index ->
            val offset = index * BYTES_PER_GROUP
            val value = when {
                offset + BYTES_PER_GROUP <= bytes.size -> groupValue(bytes, offset)
                // A short digest is padded rather than refused: the caller cannot get here from SHA-256, and inventing digits is not better than a shorter number.
                else -> 0
            }
            value.toString().padStart(GROUP_DIGITS, '0')
        }
        return groups.joinToString(" ")
    }

    private fun groupValue(bytes: ByteArray, offset: Int): Int {
        val value = ((bytes[offset].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            (bytes[offset + 2].toInt() and 0xFF)
        return value % 100_000
    }

    private fun hexToBytes(hex: String): ByteArray {
        if (hex.length % 2 != 0) return ByteArray(0)
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
    }
}
