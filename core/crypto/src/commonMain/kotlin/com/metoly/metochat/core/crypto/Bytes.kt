@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/**
 * Base64 helpers for the storage/RPC boundary (PROJECT_RULES R-DC-6): ciphertext, nonces and
 * public keys travel as Base64 strings, never as raw bytes.
 */
internal object Bytes {
    private val encoder = kotlin.io.encoding.Base64.UrlSafe.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT)
    private val decoder = kotlin.io.encoding.Base64.UrlSafe.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT)

    fun encode(bytes: ByteArray): String = encoder.encode(bytes)

    fun decode(text: String): ByteArray = decoder.decode(text)

    /** [decode], or `null` when [text] is not Base64 (a damaged row, a key from elsewhere). */
    fun decodeOrNull(text: String): ByteArray? = runCatching { decoder.decode(text) }.getOrNull()

    fun concat(vararg parts: ByteArray): ByteArray {
        var size = 0
        for (part in parts) size += part.size
        val out = ByteArray(size)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            append(HEX[value ushr 4])
            append(HEX[value and 0x0F])
        }
    }

    /** Two-byte big-endian length prefix, used to pack a header in front of a sealed payload. */
    fun lengthPrefixed(bytes: ByteArray): ByteArray =
        concat(byteArrayOf((bytes.size ushr 8).toByte(), bytes.size.toByte()), bytes)

    /** Splits a length-prefixed blob; `null` when the buffer is truncated. */
    fun splitLengthPrefixed(bytes: ByteArray): Pair<ByteArray, ByteArray>? {
        if (bytes.size < 2) return null
        val size = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (bytes.size < 2 + size) return null
        return bytes.copyOfRange(2, 2 + size) to bytes.copyOfRange(2 + size, bytes.size)
    }

    private const val HEX = "0123456789abcdef"
}
