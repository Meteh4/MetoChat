@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.entity.PagingStateEntity
import com.metoly.metochat.core.model.paging.PagedList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer

/** Quiet window that collapses a burst of realtime changes into one remote refresh. */
internal const val REALTIME_REFRESH_DEBOUNCE_MILLIS = 200L

private const val MAX_PAGER_DELETE_IDS_PER_STATEMENT = 500

/** The device-side storage of one paged list. */
internal interface PagedLocalSource<T, K> {

    /** The first [limit] stored items, in list order; re-emits on every change. */
    fun observeFirst(limit: Int): Flow<List<T>>

    /** Every stored item reduced to its key, in the same order as [observeFirst]. */
    suspend fun storedKeys(): List<StoredKey<K>>

    /**
     * A narrowed candidate set for first-page reconciliation, or `null` when the source cannot
     * answer it efficiently. It must include the inclusive [first]..[last] range and, when asked,
     * keys ordered before/after that range. The pager still applies the canonical stale-key rule.
     */
    suspend fun storedKeysForFirstPage(
        first: K,
        last: K,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<StoredKey<K>>? = null

    /** Trims the tail after [keepCount], returning whether anything was removed. */
    suspend fun trimTo(keepCount: Int): Boolean {
        val droppedIds = storedKeys().drop(keepCount).map { it.id }
        if (droppedIds.isEmpty()) return false
        for (chunk in droppedIds.chunked(MAX_PAGER_DELETE_IDS_PER_STATEMENT)) delete(chunk)
        return true
    }

    suspend fun upsert(items: List<T>)

    suspend fun delete(ids: List<String>)
}

/**
 * Tuning of a [KeysetPager].
 *
 * @property maxStoredItems the list is trimmed to this many items when nobody watches it.
 * @property resetOnGap for lists ordered by time: when a refreshed first page does not reach the
 *   newest item of the previous refresh, items in between may be missing on the device, so the
 *   stored items after the page are dropped (they are fetched again while scrolling).
 * @property revalidateStoredPages items can change anywhere in the list (renames, removals):
 *   scrolling into stored items refetches them while online. Lists that sync changes of stored
 *   items another way (messages: `get_message_changes`) only fetch beyond what is stored.
 * @property keepItemsAheadOfFirstPage items newer than a refreshed first page are kept: they were
 *   stored locally while the refresh ran (the user's own sent messages).
 */
internal data class PagerConfig(
    val pageSize: Int,
    val maxStoredItems: Int,
    val resetOnGap: Boolean,
    val revalidateStoredPages: Boolean,
    val keepItemsAheadOfFirstPage: Boolean = false,
)

/** What [KeysetPager.observe] emits. */
internal sealed interface PagerEvent<out T> {

    data class Loaded<T>(val list: PagedList<T>) : PagerEvent<T>

    /** A refresh failed while online (the first failure of a streak only). */
    data class RefreshFailed(val error: Throwable) : PagerEvent<Nothing>
}

/**
 * One list read page by page with keyset cursors (PROJECT_RULES §8.4), offline first (§8.8):
 *
 * - **Reading** is always from the device database: the first `limit` items in list order, so the
 *   UI shows stored data at once, with or without a connection. [loadMore] grows `limit` by a page.
 * - **Refreshing** (on start, on every Realtime change signal, when the connection returns) fetches
 *   the first page and reconciles it with what is stored: items in the page's range that the
 *   server no longer returns are removed, and the stored items after the page are kept when they
 *   are known to continue it without a gap (see [PagerConfig.resetOnGap]).
 * - **Loading more** first shows stored items; beyond them, or to revalidate them
 *   ([PagerConfig.revalidateStoredPages]), it fetches the page after the last shown item and
 *   reconciles that range the same way.
 *
 * `paging_state` remembers per list whether the end was reached and the newest key of the last
 * refresh. Writes run in one transaction, so readers never see a half-applied page.
 *
 * [onRefreshed] runs after every applied first page, still holding the fetch lock (no page is
 * applied meanwhile); a failure fails the refresh, which is then retried. Messages use it to sync
 * changes of stored items outside the first page.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class KeysetPager<T, K>(
    private val listKey: String,
    private val config: PagerConfig,
    private val local: PagedLocalSource<T, K>,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val keyOf: (T) -> K,
    private val idOf: (T) -> String,
    private val order: Comparator<K>,
    private val keySerializer: KSerializer<K>,
    private val applicationScope: CoroutineScope,
    private val onRefreshed: suspend () -> Unit = {},
    /** Called only for ids the server omitted during page reconciliation, never for cache trimming. */
    private val onRemoteItemsRemoved: suspend (List<String>) -> Unit = {},
    private val fetch: suspend (after: K?, limit: Int) -> List<T>,
) {

    private val log = Logger.withTag("KeysetPager")
    private val limit = MutableStateFlow(config.pageSize)
    private val watchers = MutableStateFlow(0)

    /** One remote read at a time per list: pages are applied in a consistent order. */
    private val fetchMutex = Mutex()
    private val loadMoreMutex = Mutex()

    /**
     * The list while collected: stored items at once, refreshed whenever [isOnline] and on every
     * signal of [changes]. Failed refreshes are retried with backoff until they succeed, unless
     * [isFatal] (e.g. the session expired); offline, nothing is retried or reported.
     */
    fun observe(
        changes: Flow<Unit>,
        isOnline: StateFlow<Boolean>,
        isFatal: (Throwable) -> Boolean,
    ): Flow<PagerEvent<T>> = channelFlow {
        watchers.update { it + 1 }
        try {
            launch {
                isOnline.collectLatest { online ->
                    if (!online) return@collectLatest
                    // Keep signal collection independent from the serial refresher. A conflated
                    // request waits while an RPC is in flight, so a later realtime event schedules
                    // at most one follow-up refresh instead of cancelling/restarting that RPC.
                    val refreshRequests = Channel<Unit>(capacity = Channel.CONFLATED)
                    val signalCollector = launch {
                        changes
                            .keepListening(log, description = listKey)
                            .debounce(REALTIME_REFRESH_DEBOUNCE_MILLIS)
                            // The first refresh remains immediate; only later live bursts wait.
                            .onStart { emit(Unit) }
                            .collect { refreshRequests.trySend(Unit) }
                    }
                    try {
                        for (ignored in refreshRequests) {
                            refreshWithRetry(isFatal) { error ->
                                if (isOnline.value) send(PagerEvent.RefreshFailed(error))
                            }
                        }
                    } finally {
                        signalCollector.cancel()
                        refreshRequests.close()
                    }
                }
            }
            window(isOnline).collect { send(PagerEvent.Loaded(it)) }
        } finally {
            if (watchers.updateAndGet { it - 1 } == 0) {
                applicationScope.launch {
                    suspendRunCatching { trim() }.onFailure { log.w(it) { "Trimming $listKey failed" } }
                }
            }
        }
    }

    /** The stored part of the list that is shown, with whether more can be loaded. */
    fun window(isOnline: Flow<Boolean>): Flow<PagedList<T>> = combine(
        limit.flatMapLatest { shown -> local.observeFirst(shown + 1).map { rows -> shown to rows } },
        pagingStates.observe(listKey),
        isOnline,
    ) { (shown, rows), state, online ->
        val storedMore = rows.size > shown
        PagedList(
            items = if (storedMore) rows.take(shown) else rows,
            hasMore = storedMore || (state != null && !state.endReached && online),
            isLoaded = state != null || rows.isNotEmpty(),
        )
    }.distinctUntilChanged()

    /** Fetches the first page and reconciles it with the stored items. */
    suspend fun refresh() {
        fetchMutex.withLock { refreshLocked() }
    }

    /**
     * Shows the next page: stored items at once; fetched ones when the stored items run out (or
     * need revalidation) and [isOnline]. Concurrent calls are merged into the running one.
     *
     * @throws Exception when fetching fails; stored items are shown anyway.
     */
    suspend fun loadMore(isOnline: Boolean) {
        if (!loadMoreMutex.tryLock()) return
        try {
            val shown = limit.value
            val rows = local.observeFirst(shown + 1).first()
            val storedMore = rows.size > shown
            if (storedMore) limit.update { maxOf(it, shown + config.pageSize) }

            val state = pagingStates.get(listKey)
            val shouldFetch = isOnline && state != null &&
                if (storedMore) config.revalidateStoredPages else !state.endReached
            if (!shouldFetch) return

            val cursor = rows.take(shown).lastOrNull()?.let(keyOf)
            fetchMutex.withLock {
                if (cursor == null) {
                    refreshLocked()
                } else {
                    val page = fetch(cursor, config.pageSize)
                    val removed = transactions.write { applyPageAfter(cursor, page) }
                    if (removed.isNotEmpty()) onRemoteItemsRemoved(removed)
                }
            }
            if (!storedMore) limit.update { maxOf(it, shown + config.pageSize) }
        } finally {
            loadMoreMutex.unlock()
        }
    }

    /** Stores [items] (e.g. the user's own sent message) without changing the paging state. */
    suspend fun insert(items: List<T>) {
        if (items.isNotEmpty()) local.upsert(items)
    }

    private suspend fun refreshWithRetry(isFatal: (Throwable) -> Boolean, onFirstFailure: suspend (Throwable) -> Unit) {
        var attempt = 0
        while (true) {
            val error = suspendRunCatching { refresh() }.exceptionOrNull() ?: return
            log.w(error) { "Refreshing $listKey failed" }
            if (attempt == 0) onFirstFailure(error)
            if (isFatal(error)) return
            delay(retryDelay(attempt++))
        }
    }

    private suspend fun refreshLocked() {
        val page = fetch(null, config.pageSize)
        val removed = transactions.write { applyFirstPage(page) }
        if (removed.isNotEmpty()) onRemoteItemsRemoved(removed)
        onRefreshed()
    }

    private suspend fun applyFirstPage(page: List<T>): List<String> {
        val previous = pagingStates.get(listKey)
        val isFull = page.size >= config.pageSize
        val first = page.firstOrNull()?.let(keyOf)
        val last = page.lastOrNull()?.let(keyOf)
        val anchor = previous?.anchorJson?.let(::decodeKey)
        // Can the stored items after the page be trusted to continue it without a gap?
        val continuous = !isFull || !config.resetOnGap ||
            (anchor != null && last != null && order.compare(anchor, last) <= 0)

        val pageIds = page.mapTo(HashSet(), idOf)
        val reconcileKeys = if (first != null && last != null) {
            local.storedKeysForFirstPage(
                first = first,
                last = last,
                includeBefore = !config.keepItemsAheadOfFirstPage,
                includeAfter = !isFull || !continuous,
            )
        } else {
            null
        }
        val candidates = reconcileKeys ?: local.storedKeys()
        val stale = candidates.filter { stored ->
            when {
                stored.id in pageIds -> false
                first == null || last == null -> !config.keepItemsAheadOfFirstPage
                config.keepItemsAheadOfFirstPage && order.compare(stored.key, first) < 0 -> false
                // In the page's range but not returned: removed on the server.
                order.compare(stored.key, last) <= 0 -> true
                // After the page: the server has nothing more, or there may be a gap before them.
                else -> !isFull || !continuous
            }
        }
        deleteInChunks(stale.map { it.id })
        if (page.isNotEmpty()) local.upsert(page)

        pagingStates.upsert(
            PagingStateEntity(
                listKey = listKey,
                endReached = if (!isFull) true else continuous && previous?.endReached == true,
                anchorJson = if (config.resetOnGap) first?.let(::encodeKey) ?: previous?.anchorJson else null,
            ),
        )
        return stale.map { it.id }
    }

    private suspend fun applyPageAfter(after: K, page: List<T>): List<String> {
        val isFull = page.size >= config.pageSize
        val last = page.lastOrNull()?.let(keyOf)
        val pageIds = page.mapTo(HashSet(), idOf)
        val stale = local.storedKeys().filter { stored ->
            stored.id !in pageIds &&
                order.compare(stored.key, after) > 0 &&
                (!isFull || last == null || order.compare(stored.key, last) <= 0)
        }
        deleteInChunks(stale.map { it.id })
        if (page.isNotEmpty()) local.upsert(page)

        val previous = pagingStates.get(listKey)
        pagingStates.upsert(
            PagingStateEntity(
                listKey = listKey,
                endReached = !isFull || previous?.endReached == true,
                anchorJson = previous?.anchorJson,
            ),
        )
        return stale.map { it.id }
    }

    /** Keeps the first [PagerConfig.maxStoredItems] items; the rest is fetched again when needed. */
    private suspend fun trim() {
        fetchMutex.withLock {
            transactions.write {
                if (!local.trimTo(config.maxStoredItems)) return@write
                pagingStates.get(listKey)?.let { state ->
                    if (state.endReached) pagingStates.upsert(state.copy(endReached = false))
                }
            }
        }
        limit.update { minOf(it, config.maxStoredItems) }
    }

    /** SQLite limits the number of bound parameters per statement. */
    private suspend fun deleteInChunks(ids: List<String>) {
        for (chunk in ids.chunked(MAX_PAGER_DELETE_IDS_PER_STATEMENT)) local.delete(chunk)
    }

    private fun encodeKey(key: K): String = LocalJson.encodeToString(keySerializer, key)

    private fun decodeKey(json: String): K? = runCatching { LocalJson.decodeFromString(keySerializer, json) }.getOrNull()
}
