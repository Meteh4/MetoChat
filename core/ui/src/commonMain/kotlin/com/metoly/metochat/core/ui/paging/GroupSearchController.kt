@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.group.GroupError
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

/** One page of a group search, as the repository answers it. */
public typealias GroupSearchResult =
    AppResult<SearchPage<ConversationPreview, ConversationCursor>, GroupError>

/**
 * What a group search shows right now.
 *
 * @property query the normalized term the results belong to; empty means the search is off and the
 *   list itself is shown.
 * @property conversations the matches opened and filtered on this device for [query] so far.
 * @property cursor where the next page of [query] continues.
 * @property hasMore another page of matches may exist in the remaining membership-scoped list.
 * @property isLoaded a page of [query] arrived (or its request failed): until then the matches are
 *   not known and the list shows placeholders instead of "no groups match".
 * @property status the "load the next page" state of this search ([LoadMoreStatus]).
 */
@Serializable
public data class GroupSearchState(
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
 * Runs one group search for a ViewModel: page by page, one request at a time, exactly like
 * [FriendSearchController] does for the friend list, and with the same promise — after a failure
 * automatic loading stops until [retry] (R-PAGE-6).
 *
 * The repository scans membership-scoped server pages but filters opened titles on the device:
 * the server must not see a potentially encrypted MLS group name as a search term. The query
 * arrives already debounced ([MetoUserSearch.DEBOUNCE_MILLIS]); every new one cancels the
 * request of the old one, so a slow answer for "ja" cannot overwrite "jane".
 *
 * A failure the network caused ([GroupError.Network]) is **not** reported to [onFailure]:
 * that is how the screen learns to match the stored pages instead, which is what a search shows
 * while offline (§8.8). Every other failure is the caller's to word.
 *
 * @param search asks the repository for one page (the caller's `SearchGroupsUseCase`).
 * @param onFailure reports a failure that is not the network's.
 */
public class GroupSearchController(
    private val scope: CoroutineScope,
    private val search: suspend (query: String, after: ConversationCursor?) -> GroupSearchResult,
    private val onFailure: suspend (GroupError) -> Unit = {},
) {

    private val _state = MutableStateFlow(GroupSearchState())
    public val state: StateFlow<GroupSearchState> = _state.asStateFlow()

    private var job: Job? = null
    // An answer fetched before a confirmed server exit must not repopulate the search after
    // remove(), even if a remote adapter completes despite cancellation.
    private var generation: Long = 0

    /**
     * The term to search for; the empty string turns the search off and drops what it found. A query
     * that is already the current one is ignored.
     */
    public fun search(query: String) {
        val normalized = query.trim().take(64)
        if (_state.value.query == normalized) return
        generation++
        job?.cancel()
        job = null
        _state.value = GroupSearchState(query = normalized)
        if (normalized.isEmpty()) return
        start(query = normalized, cursor = null)
    }

    /** Remove a group only after confirmed server exit. Drop any older response, and restart
     * an in-flight search at page one: a later genuine rejoin is never hidden by a tombstone. */
    public fun remove(conversationId: String) {
        generation++
        job?.cancel()
        job = null
        val current = _state.value
        if (current.isActive && current.status == LoadMoreStatus.Loading) {
            _state.value = GroupSearchState(query = current.query)
            start(current.query, cursor = null)
        } else {
            _state.update { snapshot ->
                snapshot.copy(conversations = snapshot.conversations.filterNot {
                    it.id.value == conversationId
                })
            }
        }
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
        val startedGeneration = generation
        _state.update { it.copy(status = LoadMoreStatus.Loading) }
        job = scope.launch {
            val shown = _state.value
            val result = search(query, cursor)
            if (startedGeneration != generation) return@launch
            when (result) {
                is AppResult.Success -> _state.value = GroupSearchState(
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
                    if (error != GroupError.Network) onFailure(error)
                }
            }
            job = null
        }
    }
}
