@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

class MappedSearchRowsCacheTest {

    /** Stands in for ConversationPreview; the zone/day stand in for TimeZone/LocalDate. */
    private data class Preview(val id: String)
    private data class Key(
        val results: ImmutableList<String>,
        val preview: Preview?,
        val viewerId: String?,
        val zone: String,
        val day: Int,
    )

    private val sameAs: (Key, Key) -> Boolean = { a, b ->
        a.results === b.results && a.preview === b.preview && a.viewerId == b.viewerId &&
            a.zone == b.zone && a.day == b.day
    }

    private fun eager(key: Key): ImmutableList<String> =
        key.results.map { row -> "$row|${key.preview?.id}|${key.viewerId}|${key.zone}|${key.day}" }
            .toImmutableList()

    /** Models ChatSearchUi: only `results` comes from the cache, the rest is derived per frame. */
    private data class Frame(val query: String, val isSearching: Boolean, val results: ImmutableList<String>)

    private fun rows(vararg items: String) = items.toList().toImmutableList()

    @Test
    fun theFirstFrameComputesExactlyOnce() {
        var calls = 0
        val cache = MappedSearchRowsCache<Key, String>(sameAs) { key -> calls++; eager(key) }
        val key = Key(rows("a", "b"), Preview("group"), "u1", "Europe/Istanbul", 7)

        assertEquals(eager(key), cache.of(key))
        assertEquals(1, calls)
    }

    @Test
    fun unrelatedFramesReuseTheExactSameList() {
        var calls = 0
        val cache = MappedSearchRowsCache<Key, String>(sameAs) { key -> calls++; eager(key) }
        val key = Key(rows("a", "b", "c"), Preview("group"), "u1", "Europe/Istanbul", 7)
        val first = cache.of(key)

        // Query keystrokes, load-status transitions and unrelated flags do not change the key.
        repeat(25) { assertSame(first, cache.of(Key(key.results, key.preview, key.viewerId, key.zone, key.day))) }
        assertEquals(1, calls)
    }

    @Test
    fun aNewResultsListInvalidatesTheRows() {
        val cache = MappedSearchRowsCache<Key, String>(sameAs, ::eager)
        val first = cache.of(Key(rows("a"), Preview("group"), "u1", "Europe/Istanbul", 7))
        val nextPage = cache.of(Key(rows("a", "b"), Preview("group"), "u1", "Europe/Istanbul", 7))

        assertNotSame(first, nextPage)
        assertEquals(2, nextPage.size)
    }

    @Test
    fun anEqualButFreshResultsListStillInvalidates() {
        var calls = 0
        val cache = MappedSearchRowsCache<Key, String>(sameAs) { key -> calls++; eager(key) }
        val first = cache.of(Key(rows("a"), Preview("group"), "u1", "Europe/Istanbul", 7))
        val rebuilt = cache.of(Key(rows("a"), Preview("group"), "u1", "Europe/Istanbul", 7))

        // The key uses identity, never a deep O(R) comparison of the result messages.
        assertNotSame(first, rebuilt)
        assertEquals(first, rebuilt)
        assertEquals(2, calls)
    }

    @Test
    fun aNewPreviewInstanceInvalidatesTheRows() {
        val cache = MappedSearchRowsCache<Key, String>(sameAs, ::eager)
        val results = rows("a")
        val first = cache.of(Key(results, Preview("group"), "u1", "Europe/Istanbul", 7))
        val renamed = cache.of(Key(results, Preview("renamed"), "u1", "Europe/Istanbul", 7))

        assertNotSame(first, renamed)
        assertEquals(eager(Key(results, Preview("renamed"), "u1", "Europe/Istanbul", 7)), renamed)
    }

    @Test
    fun aChangedViewerIdInvalidatesTheRows() {
        val cache = MappedSearchRowsCache<Key, String>(sameAs, ::eager)
        val key = Key(rows("a"), Preview("group"), "u1", "Europe/Istanbul", 7)
        val first = cache.of(key)
        val switched = cache.of(key.copy(viewerId = "u2"))

        assertNotSame(first, switched)
        assertEquals(eager(key.copy(viewerId = "u2")), switched)
    }

    @Test
    fun aChangedZoneOrDayInvalidatesTheRows() {
        val cache = MappedSearchRowsCache<Key, String>(sameAs, ::eager)
        val key = Key(rows("a"), Preview("group"), "u1", "Europe/Istanbul", 7)
        val first = cache.of(key)

        assertNotSame(first, cache.of(key.copy(zone = "Europe/London")))
        val dayChanged = cache.of(key.copy(day = 8))
        assertNotSame(first, dayChanged)
        assertSame(dayChanged, cache.of(key.copy(day = 8)))
    }

    @Test
    fun emptyResultsAreCachedToo() {
        var calls = 0
        val empty = persistentListOf<String>()
        val cache = MappedSearchRowsCache<Key, String>(sameAs) { key -> calls++; eager(key) }
        val key = Key(empty, null, null, "UTC", 1)

        assertTrue(cache.of(key).isEmpty())
        assertTrue(cache.of(Key(empty, null, null, "UTC", 1)).isEmpty())
        assertEquals(1, calls)
    }

    @Test
    fun theInjectedEqualityPolicyIsHonoured() {
        var never = 0
        var always = 0
        val neverChanges = MappedSearchRowsCache<Key, String>({ _, _ -> true }) { _ -> never++; rows("x") }
        val alwaysChanges = MappedSearchRowsCache<Key, String>({ _, _ -> false }) { _ -> always++; rows("x") }
        val key = Key(rows("a"), null, "u1", "UTC", 1)

        repeat(5) { neverChanges.of(key.copy(day = it)) }
        repeat(5) { alwaysChanges.of(key) }
        assertEquals(1, never)
        assertEquals(5, always)
    }

    @Test
    fun randomizedFramesMatchEagerRowsWhileCheapFieldsStayLive() {
        var calls = 0
        val cache = MappedSearchRowsCache<Key, String>(sameAs) { key -> calls++; eager(key) }
        var results = rows("m1", "m2")
        var preview: Preview? = Preview("group")
        var viewer: String? = "u1"
        var zone = "Europe/Istanbul"
        var day = 7

        repeat(2_000) { index ->
            when (index % 11) {
                0 -> zone = if (zone == "UTC") "Europe/Istanbul" else "UTC"
                1 -> day += 1
                2 -> viewer = if (viewer == null) "u1" else null
                3 -> viewer = "u${index % 4}"
                4 -> preview = Preview("g${index % 5}")
                5 -> preview = null
                6 -> results = rows("m1", "m2", "m${index % 7}")
                7 -> results = rows("m1", "m2")           // fresh instance, same content
                // 8..10: an unrelated emission
            }
            val key = Key(results, preview, viewer, zone, day)
            val query = "term-${index % 3}"
            val status = index % 2 == 0
            // Only `results` is cached; query/status are derived on every emission.
            val frame = Frame(query, status, cache.of(key))
            assertEquals(Frame(query, status, eager(key)), frame, "frame $index")
        }
        assertTrue(calls < 2_000, "unrelated frames must not remap the search rows")
        assertTrue(calls > 0)
    }
}
