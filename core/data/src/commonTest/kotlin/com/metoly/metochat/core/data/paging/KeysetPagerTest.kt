@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import com.metoly.metochat.core.database.LocalTransactions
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
import kotlinx.coroutines.CancellationException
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

        override suspend fun storedKeys(): List<StoredKey<TimeKey>> =
            rows.value.values.sortedWith(compareBy(NewestFirst) { it.key }).map { StoredKey(it.id, it.key) }

        override suspend fun upsert(items: List<Item>) = rows.update { current -> current + items.associateBy { it.id } }

        override suspend fun delete(ids: List<String>) = rows.update { current -> current - ids.toSet() }
    }

    private class DirectTrimItems(private val delegate: StoredItems) : PagedLocalSource<Item, TimeKey> {
        var trimCalls = 0
            private set

        override fun observeFirst(limit: Int): Flow<List<Item>> = delegate.observeFirst(limit)
        override suspend fun storedKeys(): List<StoredKey<TimeKey>> = delegate.storedKeys()
        override suspend fun upsert(items: List<Item>) = delegate.upsert(items)
        override suspend fun delete(ids: List<String>) = delegate.delete(ids)

        override suspend fun trimTo(keepCount: Int): Boolean {
            trimCalls++
            val dropped = delegate.rows.value.values
                .sortedWith(compareBy(NewestFirst) { it.key })
                .drop(keepCount)
            delegate.delete(dropped.map { it.id })
            return dropped.isNotEmpty()
        }
    }

    private class FullScanStoredItems(private val delegate: StoredItems) : PagedLocalSource<Item, TimeKey> {
        var fullKeyReads = 0
            private set

        override fun observeFirst(limit: Int): Flow<List<Item>> = delegate.observeFirst(limit)
        override suspend fun storedKeys(): List<StoredKey<TimeKey>> {
            fullKeyReads++
            return delegate.storedKeys()
        }
        override suspend fun upsert(items: List<Item>) = delegate.upsert(items)
        override suspend fun delete(ids: List<String>) = delegate.delete(ids)
    }

    private class RangeAwareStoredItems(private val delegate: StoredItems) : PagedLocalSource<Item, TimeKey> {
        var rangeReads = 0
            private set
        var fullKeyReads = 0
            private set
        val rangeRequests = mutableListOf<Pair<Boolean, Boolean>>()

        override fun observeFirst(limit: Int): Flow<List<Item>> = delegate.observeFirst(limit)
        override suspend fun storedKeys(): List<StoredKey<TimeKey>> {
            fullKeyReads++
            return delegate.storedKeys()
        }
        override suspend fun upsert(items: List<Item>) = delegate.upsert(items)
        override suspend fun delete(ids: List<String>) = delegate.delete(ids)

        override suspend fun storedKeysForFirstPage(
            first: TimeKey,
            last: TimeKey,
            includeBefore: Boolean,
            includeAfter: Boolean,
        ): List<StoredKey<TimeKey>> {
            rangeReads++
            rangeRequests += includeBefore to includeAfter
            return delegate.rows.value.values.filter { row ->
                val relativeToFirst = NewestFirst.compare(row.key, first)
                val relativeToLast = NewestFirst.compare(row.key, last)
                (relativeToFirst >= 0 && relativeToLast <= 0) ||
                    (includeBefore && relativeToFirst < 0) ||
                    (includeAfter && relativeToLast > 0)
            }.map { StoredKey(it.id, it.key) }
        }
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
        local: PagedLocalSource<Item, TimeKey> = stored,
        transactions: LocalTransactions = ImmediateTransactions,
        beforeFetch: suspend (after: TimeKey?, limit: Int) -> Unit = { _, _ -> },
        onRemoteItemsRemoved: suspend (List<String>) -> Unit = {},
    ): KeysetPager<Item, TimeKey> = KeysetPager(
        listKey = "items",
        config = PagerConfig(pageSize, maxStoredItems, resetOnGap, revalidateStoredPages, keepItemsAheadOfFirstPage),
        local = local,
        pagingStates = pagingStates,
        transactions = transactions,
        keyOf = { it.key },
        idOf = { it.id },
        order = NewestFirst,
        keySerializer = TimeKey.serializer(),
        applicationScope = backgroundScope,
        onRemoteItemsRemoved = onRemoteItemsRemoved,
    ) { after, limit ->
        cursors += after
        beforeFetch(after, limit)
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

    private suspend fun TestScope.emitChangeAndWait() {
        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS)
        runCurrent()
    }

    @Test
    fun continuousFirstPageRefreshUsesOnlyTheRelevantStoredKeyRange() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val rangeAware = RangeAwareStoredItems(stored)
        val pager = pager(local = rangeAware, keepItemsAheadOfFirstPage = true)
        observe(pager)
        assertEquals(setOf("m5", "m4"), stored.rows.value.keys)

        serverItems(6)
        emitChangeAndWait()

        assertEquals(2, rangeAware.rangeReads)
        assertEquals(listOf(false to true, false to false), rangeAware.rangeRequests)
        assertEquals(0, rangeAware.fullKeyReads)
        assertEquals(setOf("m6", "m5", "m4"), stored.rows.value.keys)
    }

    @Test
    fun firstPageRangeRequestIncludesBothStaleOutsideRangesWhenRequired() = runTest {
        serverItems(1, 2, 3, 4, 5)
        stored.upsert(listOf(Item(id = "m6", micros = 6), Item(id = "m0", micros = 0)))
        val rangeAware = RangeAwareStoredItems(stored)
        val pager = pager(local = rangeAware)

        observe(pager)

        assertEquals(listOf(true to true), rangeAware.rangeRequests)
        assertEquals(0, rangeAware.fullKeyReads)
        assertEquals(setOf("m5", "m4"), stored.rows.value.keys)
    }

    @Test
    fun firstPageReconciliationKeepsFullScanFallbackForLegacySources() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val fullScan = FullScanStoredItems(stored)
        val pager = pager(local = fullScan)

        observe(pager)

        assertEquals(1, fullScan.fullKeyReads)
        assertEquals(setOf("m5", "m4"), stored.rows.value.keys)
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
    fun rapidRealtimeSignalsCollapseIntoOneRefresh() = runTest {
        serverItems(1, 2, 3)
        val pager = pager()
        observe(pager)
        val initialFetches = cursors.size
        serverItems(4, 5, 6)

        changes.emit(Unit)
        advanceTimeBy(100)
        changes.emit(Unit)
        advanceTimeBy(100)
        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals(initialFetches, cursors.size)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(initialFetches + 1, cursors.size)
        assertEquals(listOf("m6", "m5"), shownIds)
    }

    @Test
    fun realtimeSignalsDuringARefreshQueueOneFollowUpInsteadOfCancellingTheRpc() = runTest {
        serverItems(1, 2, 3)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var shouldBlock = false
        var hasBlocked = false
        val pager = pager(beforeFetch = { _, _ ->
            if (shouldBlock && !hasBlocked) {
                hasBlocked = true
                started.complete(Unit)
                release.await()
            }
        })
        observe(pager)
        val initialFetches = cursors.size
        serverItems(4, 5)
        shouldBlock = true

        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS)
        runCurrent()
        assertTrue(started.isCompleted)
        assertEquals(initialFetches + 1, cursors.size)

        // Multiple signals during the in-flight RPC collapse to one queued follow-up.
        changes.emit(Unit)
        advanceTimeBy(50)
        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS)
        runCurrent()
        assertEquals(initialFetches + 1, cursors.size, "the active refresh was not restarted")

        release.complete(Unit)
        runCurrent()

        assertEquals(initialFetches + 2, cursors.size)
        assertEquals(listOf("m5", "m4"), shownIds)
    }

    @Test
    fun goingOfflineCancelsAnInFlightRefreshAndOnlineRestartIsImmediate() = runTest {
        serverItems(1, 2, 3)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var shouldBlock = false
        var hasBlocked = false
        var cancelled = false
        val pager = pager(beforeFetch = { _, _ ->
            if (shouldBlock && !hasBlocked) {
                hasBlocked = true
                started.complete(Unit)
                try {
                    release.await()
                } catch (error: CancellationException) {
                    cancelled = true
                    throw error
                }
            }
        })
        observe(pager)
        val initialFetches = cursors.size
        serverItems(4)
        shouldBlock = true

        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS)
        runCurrent()
        assertTrue(started.isCompleted)

        isOnline.value = false
        runCurrent()
        assertTrue(cancelled)
        changes.emit(Unit)
        advanceTimeBy(REALTIME_REFRESH_DEBOUNCE_MILLIS * 2)
        runCurrent()
        assertEquals(initialFetches + 1, cursors.size, "offline signals must not fetch")

        isOnline.value = true
        runCurrent()
        assertEquals(initialFetches + 2, cursors.size, "rejoining online starts one immediate refresh")
        assertEquals(listOf("m4", "m3"), shownIds)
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
        emitChangeAndWait()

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
        emitChangeAndWait()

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
        emitChangeAndWait()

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
        emitChangeAndWait()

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
    fun aPageWhoseCommitDiesIsFetchedAgainFromTheSamePosition() = runTest {
        // P03-103: the window the whole derived-cursor design is supposed to survive. The server answered with
        // a page and the local write died before any of it landed, so the read position must not have moved.
        serverItems(8, 7, 6, 5)
        val transactions = CommitRefusingTransactions()
        val pager = pager(transactions = transactions)

        observe(pager)

        // One attempt, one head fetch, nothing loaded: the refusal was really exercised, which is what keeps
        // this from passing vacuously if the fake below is ever neutered.
        assertEquals(1, transactions.attempts)
        assertEquals(listOf<TimeKey?>(null), cursors)
        assertFalse(latest.isLoaded)

        advanceTimeBy(retryDelay(0) + 1.seconds)

        // The retry asked for the same position the failed attempt had, so the page arrives rather than being
        // skipped forever: two head fetches with the same null cursor, then a loaded first page.
        assertEquals(2, transactions.attempts)
        assertEquals(listOf<TimeKey?>(null, null), cursors)
        assertEquals(1, events.count { it is PagerEvent.RefreshFailed })
        assertEquals(listOf("m8", "m7"), shownIds)
        assertTrue(latest.isLoaded)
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
    fun remoteOmissionsAreReportedAfterReconciliationButCacheTrimmingIsNot() = runTest {
        serverItems(1, 2, 3)
        val removed = mutableListOf<String>()
        val pager = pager(onRemoteItemsRemoved = { removed += it })
        observe(pager)
        assertEquals(setOf("m3", "m2"), stored.rows.value.keys)

        server.removeAll { it.id == "m2" }
        emitChangeAndWait()

        assertEquals(listOf("m2"), removed)
        assertFalse(stored.rows.value.containsKey("m2"))
    }

    @Test
    fun pagerUsesTheLocalSqlTrimStrategyWhenAvailable() = runTest {
        serverItems(1, 2, 3, 4, 5)
        val directTrim = DirectTrimItems(stored)
        val pager = pager(maxStoredItems = 3, local = directTrim)
        val watcher = backgroundScope.launch {
            pager.observe(changes = changes, isOnline = isOnline, isFatal = { false }).collect { events += it }
        }
        runCurrent()
        pager.loadMore(isOnline = true)
        pager.loadMore(isOnline = true)
        runCurrent()

        watcher.cancel()
        runCurrent()

        assertEquals(1, directTrim.trimCalls)
        assertEquals(setOf("m5", "m4", "m3"), stored.rows.value.keys)
        assertEquals(false, pagingStates.rows.value.getValue("items").endReached)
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

/**
 * A [LocalTransactions] that refuses the first [refusals] commits by throwing before the block runs.
 *
 * Rollback itself is Room's job and cannot be modelled here; what this covers is the half the pager decides
 * on its own - the page never reached the store, so the position it derives on the next refresh is the
 * position it had before the failure.
 */
private class CommitRefusingTransactions(private val refusals: Int = 1) : LocalTransactions {

    var attempts: Int = 0
        private set

    override suspend fun <R> write(block: suspend () -> R): R {
        attempts++
        if (attempts <= refusals) throw IllegalStateException("the commit died before the page landed")
        return block()
    }
}
