@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P02-020's formatting half: twelve groups of five digits, and no digit invented out of a digest that does not have enough of them.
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
        // The first three bytes are 0x00,0x01,0x02 → 258, which must read as 00258 and not as "258".
        assertEquals("00258", formatted.split(" ").first())
    }

    @Test
    fun theSameDigestAlwaysProducesTheSameNumber() {
        assertEquals(SafetyNumber.format(digest), SafetyNumber.format(digest))
    }

    @Test
    fun aDifferentDigestProducesADifferentNumber() {
        val other = digest.dropLast(2) + "ff"

        assertNotEquals(SafetyNumber.format(digest), SafetyNumber.format(other))
    }

    @Test
    fun aShortOrMalformedDigestDoesNotThrowOrBorrowDigits() {
        assertEquals("00000", SafetyNumber.format("00").split(" ").first())
        assertTrue(SafetyNumber.format("not-hex").split(" ").all { it == "00000" })
        assertTrue(!SafetyNumber.format("not-hex").split(" ").any { it.first() != '0' })
    }
}
