@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.random.Random

/**
 * Helpers shared by the placeholder [CryptoPlatform] actuals.
 *
 * `String.format` and `Random.nextByte()` are JVM-only; keeping the encoding and randomness here
 * (common code) is what lets the same actual body compile on Android, iOS and Desktop.
 */
internal object PlaceholderBytes {

    /** [size] random bytes from the platform's default RNG. */
    fun random(size: Int): ByteArray = Random.nextBytes(ByteArray(size))

    /** Lower-case hex, two characters per byte (64 characters for a 32-byte key). */
    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            append(HEX_DIGITS[value ushr 4])
            append(HEX_DIGITS[value and 0x0F])
        }
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}
