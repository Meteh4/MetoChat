@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.qr

/**
 * A small, dependency-free QR Code encoder for **byte mode** payloads.
 *
 * MetoChat invite links are short ASCII strings (`metochat://user/<handle>`), so byte mode with
 * automatic mask selection is all the app needs; no numeric/alphanumeric/kanji segmentation, ECI
 * or Micro QR. The encoder nevertheless supports the complete version 1..40 byte-mode capacity;
 * product-level input bounds belong to the invite-link contract, not to this generic primitive.
 * The layout, Reed–Solomon arithmetic and penalty rules follow ISO/IEC 18004 and the
 * public reference structure of Project Nayuki's MIT-licensed QR Code generator. Keeping the
 * encoder in common code avoids an Android-only QR dependency and works on every target.
 *
 * Encoding is pure and deterministic: the same [text] and level always produce the same symbol.
 */
public object QrCodeEncoder {

    /** Largest byte-mode payload a version-40 symbol can hold at [level], excluding mode overhead. */
    public fun maxPayloadBytes(level: QrErrorCorrectionLevel): Int {
        val capacityBits = QrCapacity.dataCodewords(MAX_VERSION, level) * BITS_PER_BYTE
        return (capacityBits - MODE_BITS - charCountBits(MAX_VERSION)) / BITS_PER_BYTE
    }

    /**
     * Encodes [text] into the smallest symbol that fits at [level].
     *
     * Text is encoded as UTF-8 bytes without an ECI designator, which is interoperable for the
     * ASCII canonical invite contract. Callers needing arbitrary international text should use a
     * segmented/ECI-aware encoder instead.
     *
     * @throws IllegalArgumentException when the payload is empty or exceeds the byte-mode capacity
     *   returned by [maxPayloadBytes] for [level].
     */
    public fun encode(text: String, level: QrErrorCorrectionLevel = QrErrorCorrectionLevel.Quartile): QrCode {
        val data = text.encodeToByteArray()
        val maxPayloadBytes = maxPayloadBytes(level)
        require(data.isNotEmpty() && data.size <= maxPayloadBytes) {
            "QR payload must contain 1..$maxPayloadBytes UTF-8 bytes at ${level.name} correction"
        }

        var version = 1
        while (version <= MAX_VERSION) {
            val countBits = charCountBits(version)
            val neededBits = MODE_BITS.toLong() + countBits + data.size.toLong() * BITS_PER_BYTE
            val fitsCount = data.size < (1 shl countBits)
            if (fitsCount && neededBits <= QrCapacity.dataCodewords(version, level).toLong() * BITS_PER_BYTE) break
            version++
        }
        require(version <= MAX_VERSION) { "QR payload does not fit into a version 40 symbol" }

        val capacityBits = QrCapacity.dataCodewords(version, level) * BITS_PER_BYTE
        val bits = BitBuffer()
        bits.append(MODE_BYTE, MODE_BITS)
        bits.append(data.size, charCountBits(version))
        data.forEach { bits.append(it.toInt() and 0xFF, BITS_PER_BYTE) }
        bits.append(0, minOf(TERMINATOR_BITS, capacityBits - bits.size))
        bits.append(0, (BITS_PER_BYTE - bits.size % BITS_PER_BYTE) % BITS_PER_BYTE)
        var pad = PAD_EVEN
        while (bits.size < capacityBits) {
            bits.append(pad, BITS_PER_BYTE)
            pad = pad xor (PAD_EVEN xor PAD_ODD)
        }
        val dataCodewords = ByteArray(capacityBits / BITS_PER_BYTE) { index ->
            var value = 0
            repeat(BITS_PER_BYTE) { bit -> value = (value shl 1) or bits[index * BITS_PER_BYTE + bit] }
            value.toByte()
        }
        val allCodewords = QrReedSolomon.addEccAndInterleave(dataCodewords, version, level)
        return QrSymbolBuilder.draw(version, level, allCodewords)
    }

    private fun charCountBits(version: Int): Int = if (version <= 9) 8 else 16

    /** Appends bits, most significant first. */
    private class BitBuffer {
        private val bits = ArrayList<Int>(1024)

        val size: Int get() = bits.size

        fun append(value: Int, length: Int) {
            require(length >= 0 && (value ushr length) == 0) { "Value does not fit the bit length" }
            for (i in length - 1 downTo 0) bits.add((value ushr i) and 1)
        }

        operator fun get(index: Int): Int = bits[index]
    }

    private const val MODE_BYTE: Int = 0x4
    private const val MODE_BITS: Int = 4
    private const val BITS_PER_BYTE: Int = 8
    private const val TERMINATOR_BITS: Int = 4
    private const val PAD_EVEN: Int = 0xEC
    private const val PAD_ODD: Int = 0x11
    private const val MAX_VERSION: Int = 40
}
