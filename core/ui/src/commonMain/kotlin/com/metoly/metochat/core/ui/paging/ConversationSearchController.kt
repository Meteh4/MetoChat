@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.ui.user.MetoUserSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** One page of a chat search, as the repository answers it. */
public typealias ConversationSearchResult =
    AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError>

/**
 * What a chat search shows right now.
 *
 * @property query the normalized term the results belong to; empty means the search is off and the
 *   list itself is shown.
 * @property conversations the matches the server returned for [query] so far (all pages loaded).
 * @property cursor where the next page of [query] continues.
 * @property hasMore another page of matches is waiting on the server.
 * @property isLoaded a page of [query] arrived (or its request failed): until then the matches are
 *   not known and the list shows placeholders instead of "no chats match".
 * @property status the "load the next page" state of this search ([LoadMoreStatus]).
 */
@Serializable
public data class ConversationSearchState(
    val query: String = "",
    val conversations: List<ConversationPreview> = emptyList(),
    val cursor: ConversationCursor? = null,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
    val status: LoadMoreStatus = LoadMoreStatus.Idle,
) {
    /** `true` while a search is showing its matches instead of the list. */
    public val isActive: Boolean get() = query.isNotEmpty()
}

/**
 * Runs one chat search for a ViewModel: page by page, one request at a time, exactly like
 * [FriendSearchController] does for the friend list, and with the same promise — after a failure
 * automatic loading stops until [retry] (R-PAGE-6).
 *
 * The search is the server's question (R-PAGE-8): the device holds only the pages it has shown, so
 * matching those would miss the rest of the list. The query arrives already debounced
 * ([MetoUserSearch.DEBOUNCE_MILLIS]); every new one cancels the request of the old one, so a slow
 * answer for "ja" can never overwrite the matches of "jane" (the stale result is dropped).
 *
 * A failure the network caused ([ConversationError.Network]) is **not** reported to [onFailure]:
 * that is how the screen learns to match the stored pages instead, which is what a search shows
 * while offline (§8.8). Every other failure is the caller's to word.
 *
 * @param search asks the repository for one page (the caller's `SearchConversationsUseCase`).
 * @param onFailure reports a failure that is not the network's.
 */
public class ConversationSearchController(
    private val scope: CoroutineScope,
    private val search: suspend (query: String, after: ConversationCursor?) -> ConversationSearchResult,
    private val onFailure: suspend (ConversationError) -> Unit = {},
) {

    private val _state = MutableStateFlow(ConversationSearchState())
    public val state: StateFlow<ConversationSearchState> = _state.asStateFlow()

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
        _state.value = ConversationSearchState(query = normalized)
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

    private fun start(query: String, cursor: ConversationCursor?) {
        _state.update { it.copy(status = LoadMoreStatus.Loading) }
        job = scope.launch {
            val shown = _state.value
            when (val result = search(query, cursor)) {
                is AppResult.Success -> _state.value = ConversationSearchState(
                    query = query,
                    // A page after the first adds to what is shown; the first one replaces it.
                    conversations = if (cursor == null) result.data.items else shown.conversations + result.data.items,
                    cursor = result.data.nextCursor,
                    hasMore = result.data.hasMore,
                    isLoaded = true,
                    status = LoadMoreStatus.Idle,
                )
                is AppResult.Failure -> {
                    _state.update { it.copy(status = LoadMoreStatus.Failed, isLoaded = true) }
                    val error = result.error
                    if (error != ConversationError.Network) onFailure(error)
                }
            }
            job = null
        }
    }
}
