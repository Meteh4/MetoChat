@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoundedLruCacheTest {

    @Test
    fun aCacheHitMakesTheEntryMostRecentlyUsed() {
        val cache = BoundedLruCache<String, String>(
            maxEntries = 2,
            maxWeight = 16L,
            weightOf = { it.length.toLong() },
        )
        cache.put("first", "a")
        cache.put("second", "b")

        assertEquals("a", cache.get("first"))
        cache.put("third", "c")

        assertNull(cache.get("second"))
        assertEquals("a", cache.get("first"))
        assertEquals("c", cache.get("third"))
    }

    @Test
    fun weightedCapacityEvictsOldEntriesAndRejectsOversizedValues() {
        val cache = BoundedLruCache<String, String>(
            maxEntries = 8,
            maxWeight = 4L,
            weightOf = { it.length.toLong() },
        )
        cache.put("first", "ab")
        cache.put("second", "cd")
        cache.put("third", "ef")

        assertNull(cache.get("first"))
        assertEquals("cd", cache.get("second"))
        assertEquals("ef", cache.get("third"))
        cache.put("too-large", "12345")
        assertNull(cache.get("too-large"))
    }

    @Test
    fun clearReleasesAllEntries() {
        val cache = BoundedLruCache<String, String>(
            maxEntries = 2,
            maxWeight = 16L,
            weightOf = { it.length.toLong() },
        )
        cache.put("sticker", "bytes")

        cache.clear()

        assertNull(cache.get("sticker"))
    }
}
