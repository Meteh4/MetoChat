@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LruCacheTest {

    @Test
    fun leastRecentlyUsedEntryIsEvicted() {
        val cache = LruCache<String, Int>(maxSize = 2)
        cache.put("a", 1)
        cache.put("b", 2)

        cache.getOrMiss("a") // "b" is now the least recently used.
        cache.put("c", 3)

        assertEquals(1, cache.getOrMiss("a")?.value)
        assertNull(cache.getOrMiss("b"))
        assertEquals(3, cache.getOrMiss("c")?.value)
    }

    @Test
    fun nullValuesAreCachedHits() {
        val cache = LruCache<String, String?>(maxSize = 1)

        cache.put("sea", null)

        val hit = assertNotNull(cache.getOrMiss("sea"))
        assertNull(hit.value)
        assertNull(cache.getOrMiss("land"))
    }

    @Test
    fun puttingAnExistingKeyReplacesItsValue() {
        val cache = LruCache<String, Int>(maxSize = 2)

        cache.put("a", 1)
        cache.put("a", 2)

        assertEquals(2, cache.getOrMiss("a")?.value)
    }
}
