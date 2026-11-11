@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P02-020's formatting half: twelve groups of five digits over all 256 bits of the digest, and no digit invented out of a digest that does not have enough of them.
 */
class SafetyNumberTest {

    private val digest = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"

    @Test
    fun theNumberIsTwelveGroupsOfFiveDigits() {
        val groups = SafetyNumber.format(digest).split(" ")

        assertEquals(12, groups.size)
        groups.forEach { assertEquals(5, it.length) }
    }

    @Test
    fun everyGroupIsDigitsAndZeroPadded() {
        val formatted = SafetyNumber.format(digest)

        assertTrue(formatted.replace(" ", "").all { it.isDigit() })
        val zeros = SafetyNumber.format("0".repeat(64)).split(" ")

        assertEquals(12, zeros.size)
        assertTrue(zeros.all { it == "00000" }, "a zero digest must read as zeros, not as missing groups")
    }

    @Test
    fun theSameDigestAlwaysProducesTheSameNumber() {
        assertEquals(SafetyNumber.format(digest), SafetyNumber.format(digest))
    }

    @Test
    fun everyByteOfTheDigestChangesTheNumber() {
        // The bug this replaces: three bytes per group meant groups 11 and 12 never carried data and bytes past the 29th were invisible.
        for (byteIndex in 0 until 32) {
            val flipped = ByteArray(32) { index ->
                val original = digest.substring(index * 2, index * 2 + 2).toInt(16)
                if (index == byteIndex) (original xor 0x01).toByte() else original.toByte()
            }
            val other = flipped.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

            assertNotEquals(
                SafetyNumber.format(digest),
                SafetyNumber.format(other),
                "byte $byteIndex does not affect the number",
            )
        }
    }

    @Test
    fun aShortOrMalformedDigestDoesNotThrowOrInventDigits() {
        assertEquals("00000", SafetyNumber.format("00").split(" ").first())
        assertTrue(SafetyNumber.format("not-hex").split(" ").all { it == "00000" })
        assertTrue(SafetyNumber.format("").split(" ").all { it == "00000" })
    }
}
