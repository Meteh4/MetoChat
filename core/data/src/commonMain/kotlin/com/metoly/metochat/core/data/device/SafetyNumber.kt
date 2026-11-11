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
 * there is no `isPhysicalProof` flag anywhere, by design.
 *
 * The bit layout exists because the first version of this file was wrong in a way that looked right: it took three bytes per group, so a SHA-256 (32 bytes) filled ten
 * groups and left the last two as a permanent `00000`, while every change past byte 29 was invisible. Twelve groups over 256 bits uses **21 bits for the first eight and
 * 22 for the last four**, which consumes the digest exactly; the test that would have caught it — flip one bit in every byte, assert the number changes — is now in the
 * suite.
 */
internal object SafetyNumber {

    /** Twelve groups of five digits, the familiar shape, and short enough to read aloud without losing the place. */
    const val GROUP_COUNT = 12
    const val GROUP_DIGITS = 5

    /**
     * Bits per group: 8 × 21 + 4 × 22 = 256, exactly one SHA-256. The widths differ so that no bit is left over and no group is fed by padding.
     */
    private val GROUP_BITS = intArrayOf(21, 21, 21, 21, 21, 21, 21, 21, 22, 22, 22, 22)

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
     *
     * A group is 21 or 22 bits reduced modulo 100 000, so the digits are very slightly non-uniform. That is deliberate and it is not a weakness here: the number is a
     * *comparison* device, and what protects it is that a differing key changes some group (a single flipped bit always does — 2^k is never a multiple of 100 000),
     * not that every five-digit string is equally likely.
     */
    fun format(hexDigest: String): String {
        val bytes = hexToBytes(hexDigest)
        var bitOffset = 0
        return GROUP_BITS.joinToString(" ") { width ->
            val value = readBits(bytes, bitOffset, width)
            bitOffset += width
            (value % 100_000).toString().padStart(GROUP_DIGITS, '0')
        }
    }

    /** Reads [width] bits big-endian from [start]; bits past the end of a short digest read as zero rather than borrowing digits from nowhere. */
    private fun readBits(bytes: ByteArray, start: Int, width: Int): Long {
        var value = 0L
        for (index in 0 until width) {
            val position = start + index
            val byteIndex = position / 8
            val bit = if (byteIndex < bytes.size) {
                (bytes[byteIndex].toInt() shr (7 - (position % 8))) and 1
            } else {
                0
            }
            value = (value shl 1) or bit.toLong()
        }
        return value
    }

    private fun hexToBytes(hex: String): ByteArray {
        if (hex.length % 2 != 0 || hex.isEmpty()) return ByteArray(0)
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
    }
}
