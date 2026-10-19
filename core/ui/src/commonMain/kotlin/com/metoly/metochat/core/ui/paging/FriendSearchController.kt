@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.user.MetoUserSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** One page of a friend search, as the repository answers it. */
public typealias FriendSearchResult = AppResult<SearchPage<UserProfile, FriendCursor>, FriendError>

/**
 * What a friend search shows right now.
 *
 * @property query the normalized term the results belong to; empty means the search is off and the
 *   list itself is shown.
 * @property friends the matches the server returned for [query] so far (all pages loaded).
 * @property cursor where the next page of [query] continues.
 * @property hasMore another page of matches is waiting on the server.
 * @property isLoaded a page of [query] arrived (or its request failed): until then the list is not
 *   known and the UI shows placeholders instead of "no results".
 * @property status the "load the next page" state of this search ([LoadMoreStatus]).
 */
@Serializable
public data class FriendSearchState(
    val query: String = "",
    val friends: List<UserProfile> = emptyList(),
    val cursor: FriendCursor? = null,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
    val status: LoadMoreStatus = LoadMoreStatus.Idle,
) {
    /** `true` while a search is showing its results instead of the list. */
    public val isActive: Boolean get() = query.isNotEmpty()
}

/**
 * Runs one friend search for a ViewModel: page by page, one request at a time, exactly like
 * [LoadMoreController] does for a paged list, and with the same promise — after a failure automatic
 * loading stops until [retry] (R-PAGE-6).
 *
 * The query arrives already debounced ([MetoUserSearch.DEBOUNCE_MILLIS]); every new one cancels the
 * request of the old one, so a slow answer for "ja" can never overwrite the results of "jane" (the
 * stale result is dropped, not shown).
 *
 * A failed request that the network caused ([FriendError.Network]) is **not** reported to
 * [onFailure]: the screens fall back to matching the stored friends, which is what a search shows
 * while offline. Every other failure is the caller's to word.
 *
 * @param search asks the repository for one page (the caller's `SearchFriendsUseCase`).
 * @param onFailure reports a failure that is not the network's.
 */
public class FriendSearchController(
    private val scope: CoroutineScope,
    private val search: suspend (query: String, after: FriendCursor?) -> FriendSearchResult,
    private val onFailure: suspend (FriendError) -> Unit = {},
) {

    private val _state = MutableStateFlow(FriendSearchState())
    public val state: StateFlow<FriendSearchState> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * The term to search for; the empty string turns the search off and drops what it found. A query
     * that is already the current one is ignored.
     */
    public fun search(query: String) {
        val normalized = MetoUserSearch.normalize(query)
        if (_state.value.query == normalized) return
        job?.cancel()
        job = null
        _state.value = FriendSearchState(query = normalized)
        if (normalized.isEmpty()) return
        start(query = normalized, cursor = null)
    }

    /** The next page of the current query, unless one is running or the last one failed. */
    public fun loadMore() {
        val current = _state.value
        if (current.status != LoadMoreStatus.Idle || !current.hasMore) return
        start(query = current.query, cursor = current.cursor)
    }

    /** The page that failed (the footer's retry). */
    public fun retry() {
        val current = _state.value
        if (current.query.isEmpty() || current.status == LoadMoreStatus.Loading) return
        start(query = current.query, cursor = if (current.isLoaded) current.cursor else null)
    }

    private fun start(query: String, cursor: FriendCursor?) {
        _state.update { it.copy(status = LoadMoreStatus.Loading) }
        job = scope.launch {
            val shown = _state.value
            when (val result = search(query, cursor)) {
                is AppResult.Success -> _state.value = FriendSearchState(
                    query = query,
                    // A page after the first adds to what is shown; the first one replaces it.
                    friends = if (cursor == null) result.data.items else shown.friends + result.data.items,
                    cursor = result.data.nextCursor,
                    hasMore = result.data.hasMore,
                    isLoaded = true,
                    status = LoadMoreStatus.Idle,
                )
                is AppResult.Failure -> {
                    _state.update { it.copy(status = LoadMoreStatus.Failed, isLoaded = true) }
                    val error = result.error
                    if (error != FriendError.Network) onFailure(error)
                }
            }
            job = null
        }
    }
}
