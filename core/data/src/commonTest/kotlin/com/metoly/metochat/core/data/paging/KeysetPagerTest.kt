@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.model.paging.PagedList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class KeysetPagerTest {

    private data class Item(val id: String, val micros: Long) {
        val key: TimeKey get() = TimeKey(micros, id)
    }

    /** The device table of the list. */
    private class StoredItems : PagedLocalSource<Item, TimeKey> {
        val rows = MutableStateFlow<Map<String, Item>>(emptyMap())

        override fun observeFirst(limit: Int): Flow<List<Item>> =
            rows.map { all -> all.values.sortedWith(compareBy(NewestFirst) { it.key }).take(limit) }

        override suspend fun storedKeys(): List<StoredKey<TimeKey>> = rows.value.values.map { StoredKey(it.id, it.key) }

        override suspend fun upsert(items: List<Item>) = rows.update { current -> current + items.associateBy { it.id } }

        override suspend fun delete(ids: List<String>) = rows.update { current -> current - ids.toSet() }
    }

    private val stored = StoredItems()
    private val pagingStates = FakePagingStateDao()
    private val isOnline = MutableStateFlow(true)
    private val changes = MutableSharedFlow<Unit>()
    private val events = mutableListOf<PagerEvent<Item>>()

    /** The server's list; [fetch] answers keyset queries on it, newest first. */
    private val server = mutableListOf<Item>()
    private val cursors = mutableListOf<TimeKey?>()
    private var fetchError: Exception? = null

    private val latest: PagedList<Item>
        get() = events.filterIsInstanceLoaded().last()

    private val shownIds: List<String> get() = latest.items.map { it.id }

    private fun List<PagerEvent<Item>>.filterIsInstanceLoaded(): List<PagedList<Item>> =
        mapNotNull { (it as? PagerEvent.Loaded<Item>)?.list }

    private fun serverItems(vararg micros: Long) {
        micros.forEach { server += Item(id = "m$it", micros = it) }
    }

    private fun TestScope.pager(
        pageSize: Int = 2,
        maxStoredItems: Int = 100,
        resetOnGap: Boolean = true,
        revalidateStoredPages: Boolean = false,
        keepItemsAheadOfFirstPage: Boolean = false,
    ): KeysetPager<Item, TimeKey> = KeysetPager(
        listKey = "items",
        config = PagerConfig(pageSize, maxStoredItems, resetOnGap, revalidateStoredPages, keepItemsAheadOfFirstPage),
        local = stored,
        pagingStates = pagingStates,
        transactions = ImmediateTransactions,
        keyOf = { it.key },
        idOf = { it.id },
        order = NewestFirst,
        keySerializer = TimeKey.serializer(),
        applicationScope = backgroundScope,
    ) { after, limit ->
        cursors += after
        fetchError?.let { throw it }
        server.sortedWith(compareBy(NewestFirst) { it.key })
            .filter { after == null || NewestFirst.compare(it.key, after) > 0 }
            .take(limit)
    }

    private fun TestScope.observe(pager: KeysetPager<Item, TimeKey>) {
        backgroundScope.launch {
            pager.observe(changes = changes, isOnline = isOnline, isFatal = { false }).collect { events += it }
        }
        runCurrent()
    }

    @Test
    fun confirmedRemovalWaitsForInFlightStalePageBeforeDeletingButAllowsRealRejoin() = runTest {
        val stale = Item("departed-group", 9)
        val fetched = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val pager = KeysetPager(
            listKey = "confirmed-leave",
            config = PagerConfig(pageSize = 2, maxStoredItems = 100,
                resetOnGap = true, revalidateStoredPages = true),
            local = stored, pagingStates = pagingStates, transactions = ImmediateTransactions,
            keyOf = { item: Item -> item.key }, idOf = { item: Item -> item.id },
            order = NewestFirst, keySerializer = TimeKey.serializer(),
            applicationScope = backgroundScope,
        ) { _, _ ->
            if (!fetched.isCompleted) {
                fetched.complete(Unit)
                release.await() // This was fetched BEFORE the confirmed server-side exit.
                listOf(stale)
            } else server.toList()
        }
        val refresh = backgroundScope.launch { pager.refresh() }
        fetched.await()
        val revoke = backgroundScope.launch { pager.removeConfirmed(listOf(stale.id)) }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        refresh.join()
        revoke.join()
        assertFalse(stale.id in stored.rows.value, "the stale page cannot resurrect the left group")
        server += stale // A later genuine server rejoin can be fetched again.
        pager.refresh()
        assertTrue(stale.id in stored.rows.value)
        pager.removeConfirmed(listOf(stale.id)) { false } // Owner changed while waiting.
        assertTrue(stale.id in stored.rows.value, "old owner must not delete a new owner's row")
    }

    @Test
    fun firstPageIsFetchedAndStored() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()

        observe(pager)

        assertEquals(listOf("m5", "m4"), shownIds)
        assertTrue(latest.isLoaded)
        assertTrue(latest.hasMore)
        assertEquals(setOf("m5", "m4"), stored.rows.value.keys)
    }

    @Test
    fun loadMoreFollowsTheKeysetCursorToTheEnd() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)

        pager.loadMore(isOnline = true)
        pager.loadMore(isOnline = true)
        runCurrent()

        assertEquals(listOf("m5", "m4", "m3", "m2", "m1"), shownIds)
        assertFalse(latest.hasMore)
        assertEquals(listOf(null, TimeKey(4, "m4"), TimeKey(2, "m2")), cursors)
    }

    @Test
    fun offlineTheStoredItemsAreShownAndTheEndIsWhereTheyEnd() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)
        isOnline.value = false
        runCurrent()

        assertEquals(listOf("m5", "m4"), shownIds)
        assertFalse(latest.hasMore, "Nothing more is stored and the server is out of reach")

        pager.loadMore(isOnline = false)
        runCurrent()
        assertEquals(1, cursors.size, "Nothing is fetched offline")

        isOnline.value = true
        runCurrent()
        assertTrue(latest.hasMore)
    }

    @Test
    fun storedItemsAreShownBeforeAnyFetch() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val first = pager()
        val firstRun = backgroundScope.launch {
            first.observe(changes = changes, isOnline = isOnline, isFatal = { false }).collect {}
        }
        runCurrent()
        first.loadMore(isOnline = true)
        runCurrent()
        firstRun.cancel()
        runCurrent()

        // A new app run, offline: the list comes from the device.
        isOnline.value = false
        val second = pager()
        observe(second)

        assertEquals(listOf("m5", "m4"), shownIds)
        assertTrue(latest.hasMore, "Older items are stored")
        second.loadMore(isOnline = false)
        runCurrent()
        assertEquals(listOf("m5", "m4", "m3", "m2"), shownIds)
    }

    @Test
    fun itemDeletedOnTheServerDisappearsOnRefresh() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)
        pager.loadMore(isOnline = true)
        runCurrent()

        server.removeAll { it.id == "m4" }
        changes.emit(Unit)
        runCurrent()

        assertEquals(listOf("m5", "m3", "m2"), shownIds)
        assertFalse("m4" in stored.rows.value)
    }

    @Test
    fun storedItemsAfterAGapAreDropped() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)
        pager.loadMore(isOnline = true)
        runCurrent()

        // More new items than one page: the stored ones may no longer connect to the first page.
        serverItems(6, 7, 8)
        changes.emit(Unit)
        runCurrent()

        assertEquals(setOf("m8", "m7"), stored.rows.value.keys)
        assertEquals(listOf("m8", "m7"), shownIds)
        assertTrue(latest.hasMore)

        pager.loadMore(isOnline = true)
        runCurrent()
        assertEquals(listOf("m8", "m7", "m6", "m5"), shownIds)
    }

    @Test
    fun storedItemsThatStillConnectAreKept() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)
        pager.loadMore(isOnline = true)
        runCurrent()

        serverItems(6)
        changes.emit(Unit)
        runCurrent()

        assertEquals(setOf("m6", "m5", "m4", "m3", "m2"), stored.rows.value.keys)
        assertEquals(listOf("m6", "m5", "m4", "m3"), shownIds)
    }

    @Test
    fun locallyInsertedItemsAheadOfTheFirstPageSurviveARefresh() = runTest {
        serverItems(1, 2, 3)
        val pager = pager(keepItemsAheadOfFirstPage = true)
        observe(pager)

        // E.g. the user's own message, confirmed while a refresh was on its way.
        pager.insert(listOf(Item("m9", 9)))
        changes.emit(Unit)
        runCurrent()

        assertEquals("m9", shownIds.first())
    }

    @Test
    fun failedRefreshIsReportedOnceAndRetriedWithBackoff() = runTest {
        serverItems(1)
        fetchError = IllegalStateException("Server unreachable")
        val pager = pager()

        observe(pager)
        advanceTimeBy(retryDelay(0) + 1.seconds)

        assertEquals(1, events.count { it is PagerEvent.RefreshFailed })
        assertFalse(latest.isLoaded)

        fetchError = null
        advanceTimeBy(retryDelay(1) + 1.seconds)

        assertEquals(1, events.count { it is PagerEvent.RefreshFailed })
        assertEquals(listOf("m1"), shownIds)
        assertFalse(latest.hasMore)
    }

    @Test
    fun failedLoadMoreThrowsAndKeepsTheList() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager()
        observe(pager)

        fetchError = IllegalStateException("Server unreachable")
        assertFailsWith<IllegalStateException> { pager.loadMore(isOnline = true) }
        runCurrent()

        assertEquals(listOf("m5", "m4"), shownIds)
        assertTrue(latest.hasMore)
    }

    @Test
    fun listIsTrimmedWhenNobodyWatchesIt() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val pager = pager(maxStoredItems = 3)
        val watcher = backgroundScope.launch {
            pager.observe(changes = changes, isOnline = isOnline, isFatal = { false }).collect { events += it }
        }
        runCurrent()
        pager.loadMore(isOnline = true)
        pager.loadMore(isOnline = true)
        runCurrent()
        assertEquals(5, stored.rows.value.size)

        watcher.cancel()
        runCurrent()

        assertEquals(setOf("m5", "m4", "m3"), stored.rows.value.keys)
        assertEquals(false, pagingStates.rows.value.getValue("items").endReached)
    }
}
