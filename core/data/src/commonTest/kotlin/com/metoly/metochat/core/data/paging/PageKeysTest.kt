@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PageKeysTest {

    @Test
    fun newestFirstOrdersByTimeThenIdDescending() {
        val keys = listOf(TimeKey(1, "a"), TimeKey(2, "a"), TimeKey(2, "b"))

        assertEquals(listOf(TimeKey(2, "b"), TimeKey(2, "a"), TimeKey(1, "a")), keys.sortedWith(NewestFirst))
    }

    @Test
    fun byNameOrdersBySortKeyThenIdAscending() {
        val keys = listOf(NameKey("b", "1"), NameKey("a", "2"), NameKey("a", "1"))

        assertEquals(listOf(NameKey("a", "1"), NameKey("a", "2"), NameKey("b", "1")), keys.sortedWith(ByName))
    }

    @Test
    fun namesCompareByCodePointLikeSqliteAndPostgres() {
        // U+1F600 (emoji, a surrogate pair in UTF-16) is above U+FFFD in UTF-8 byte order.
        assertTrue(compareCodePoints("\uFFFD", "\uD83D\uDE00") < 0)
        assertTrue(compareCodePoints("\uD83D\uDE00", "\uFFFD") > 0)
        assertTrue(compareCodePoints("ali", "alia") < 0)
        assertTrue(compareCodePoints("Z", "a") < 0)
        assertEquals(0, compareCodePoints("ayşe", "ayşe"))
    }
}
