@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

class SearchResultsCacheTest {

    /** A fresh object per observed emission, exactly like the ViewModel's SearchTimeline. */
    private class Frame(val messages: List<String>)

    private fun search(frame: Frame, query: String): ImmutableList<String> = frame.messages
        .filter { it.contains(query, ignoreCase = true) }
        .sortedDescending()
        .toImmutableList()

    private fun cache(): Pair<SearchResultsCache<Frame, String>, () -> Int> {
        var calls = 0
        val cache = SearchResultsCache<Frame, String> { frame, query ->
            calls++
            search(frame, query)
        }
        return cache to { calls }
    }

    @Test
    fun theFirstCallComputesTheMatches() {
        val (cache, calls) = cache()
        val frame = Frame(listOf("alpha", "beta", "alpha two"))

        assertEquals(listOf("alpha two", "alpha"), cache.of(frame, "alpha"))
        assertEquals(1, calls())
    }

    @Test
    fun theSameFrameAndQueryReuseTheExactSameResultInstance() {
        val (cache, calls) = cache()
        val frame = Frame(listOf("alpha", "beta", "alpha two"))
        val first = cache.of(frame, "alpha")

        repeat(9) { assertSame(first, cache.of(frame, "alpha")) }
        assertEquals(1, calls())
    }

    @Test
    fun aDifferentQueryRecomputes() {
        val (cache, calls) = cache()
        val frame = Frame(listOf("alpha", "beta", "alpha two"))
        val first = cache.of(frame, "alpha")

        val second = cache.of(frame, "beta")
        assertNotSame(first, second)
        assertEquals(listOf("beta"), second)
        assertEquals(2, calls())

        // Returning to the earlier query is a real change too: only the last pair is cached.
        assertNotSame(first, cache.of(frame, "alpha"))
        assertEquals(3, calls())
    }

    @Test
    fun aNewFrameInstanceRecomputesEvenWithEqualContent() {
        val (cache, calls) = cache()
        val first = cache.of(Frame(listOf("alpha", "beta")), "alpha")
        val second = cache.of(Frame(listOf("alpha", "beta")), "alpha")

        assertNotSame(first, second)
        assertEquals(first, second)
        assertEquals(2, calls())
    }

    @Test
    fun switchingBackToAnEarlierFrameAlsoRecomputes() {
        val (cache, calls) = cache()
        val a = Frame(listOf("alpha"))
        val b = Frame(listOf("beta"))

        cache.of(a, "a")
        cache.of(b, "a")
        cache.of(a, "a")
        assertEquals(3, calls())
    }

    @Test
    fun anEmptyQueryKeyIsCachedLikeAnyOther() {
        val (cache, calls) = cache()
        val frame = Frame(listOf("alpha", "beta"))
        val first = cache.of(frame, "")

        assertEquals(listOf("beta", "alpha"), first)
        repeat(5) { assertSame(first, cache.of(frame, "")) }
        assertEquals(1, calls())
    }

    @Test
    fun anEmptyResultIsReusedWithoutRecomputing() {
        val (cache, calls) = cache()
        val frame = Frame(listOf("alpha", "beta"))
        val first = cache.of(frame, "zzz")

        assertTrue(first.isEmpty())
        repeat(5) { assertSame(first, cache.of(frame, "zzz")) }
        assertEquals(1, calls())
    }

    @Test
    fun manyUnrelatedCallsReuseOneResult() {
        val (cache, calls) = cache()
        val frame = Frame((1..40).map { "message-$it" })
        val first = cache.of(frame, "message")

        repeat(25) { assertSame(first, cache.of(frame, "message")) }
        assertEquals(40, first.size)
        assertEquals(1, calls())
    }

    @Test
    fun cachedResultsAlwaysEqualAnUncachedSearch() {
        val (cache, _) = cache()
        // A deterministic spread of frame sizes, contents and queries; no platform RNG needed.
        repeat(2_000) { index ->
            val messages = List(index % 25) { row -> "word-${(index * 7 + row * 13) % 40}" }
            val frame = Frame(messages)
            val query = "word-${(index * 11) % 40}"
            val expected = search(frame, query)
            assertEquals(expected, cache.of(frame, query))
            // Re-reading the same pair must never change the answer.
            assertEquals(expected, cache.of(frame, query))
        }
    }
}
