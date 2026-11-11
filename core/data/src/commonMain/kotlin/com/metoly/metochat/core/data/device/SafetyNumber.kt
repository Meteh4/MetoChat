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

    /** Domain separation: this digest is a pairwise MLS credential comparison, not a generic hash. */
    private val PAIR_DOMAIN = "metochat.mls-safety-number.v1".encodeToByteArray()

    /**
     * The number for one exact pair of MLS credentials. Each credential identity includes account, device, key version, ciphersuite and leaf-signature fingerprint.
     *
     * Both participants sort the encoded credential identities by their unsigned bytes before hashing, so Alice's `(Alice, Bob)` and Bob's `(Bob, Alice)` produce the
     * same number. Hashing only one endpoint would produce different numbers on the two screens; concatenating two endpoints without framing would let ambiguous field
     * boundaries collide. The binding encoder supplies fixed field order and length prefixes, then this method frames both complete credentials again.
     */
    fun compute(
        crypto: CryptoPlatform,
        first: DeviceBindingPayload,
        second: DeviceBindingPayload,
    ): String {
        val firstCredential = DeviceBindingFormat.encode(first)
        val secondCredential = DeviceBindingFormat.encode(second)
        val (left, right) = if (compareUnsigned(firstCredential, secondCredential) <= 0) {
            firstCredential to secondCredential
        } else {
            secondCredential to firstCredential
        }
        val digest = crypto.newSha256Digest()
        return try {
            digest.update(PAIR_DOMAIN)
            digest.update(left.size.toLengthPrefix())
            digest.update(left)
            digest.update(right.size.toLengthPrefix())
            digest.update(right)
            format(digest.hex())
        } finally {
            digest.close()
        }
    }

    private fun compareUnsigned(first: ByteArray, second: ByteArray): Int {
        val shared = minOf(first.size, second.size)
        for (index in 0 until shared) {
            val left = first[index].toInt() and 0xFF
            val right = second[index].toInt() and 0xFF
            if (left != right) return left.compareTo(right)
        }
        return first.size.compareTo(second.size)
    }

    private fun Int.toLengthPrefix(): ByteArray = byteArrayOf(
        (this shr 24).toByte(),
        (this shr 16).toByte(),
        (this shr 8).toByte(),
        toByte(),
    )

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
