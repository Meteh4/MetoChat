@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveArchivedUnreadCountUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationPinnedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchController
import com.metoly.metochat.core.ui.paging.ConversationSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import com.metoly.metochat.feature.conversations.impl.ui.model.displayedConversations
import com.metoly.metochat.feature.conversations.impl.ui.model.filteredBy
import com.metoly.metochat.feature.conversations.impl.ui.model.isServerAnswering
import com.metoly.metochat.feature.conversations.impl.ui.model.toConversationList
import com.metoly.metochat.feature.conversations.impl.ui.model.toItemUi
import kotlin.time.Clock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable

/**
 * Live chat list, offline first and paged. Conversations (stored on the device, refreshed in the
 * background), presence and connectivity are streams combined into one [state]; nothing is
 * collected imperatively, and the streams stop shortly after the tab leaves the screen while the
 * last state stays available for an instant return.
 *
 * The Archive has its own pager (ADR 0033), but both pagers are observed while this screen is
 * visible. Switching pills only selects a ready device-backed list; it neither re-subscribes nor
 * presents the previous pill's rows or empty state while a new subscription starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ConversationsViewModel(
    // A property, not a parameter: [conversationList] reads it after construction.
    private val observeConversations: ObserveConversationsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    observeConnectivity: ObserveConnectivityUseCase,
    loadMoreConversations: LoadMoreConversationsUseCase,
    searchConversations: SearchConversationsUseCase,
    private val deleteConversation: DeleteConversationUseCase,
    private val setConversationPinned: SetConversationPinnedUseCase,
    private val setConversationArchived: SetConversationArchivedUseCase,
    observeArchivedUnreadCount: ObserveArchivedUnreadCountUseCase,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<ConversationsEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationsEffect> = _effects.receiveAsFlow()

    /** The connection as the list last heard it; a field, because the search's routing needs it now. */
    private val isOnline = MutableStateFlow(false)

    private val deletion = MutableStateFlow(DeletionState())

    /** What the search bar and the filter pills narrow the list to (R-COMP-53). */
    private val listing = MutableStateFlow(ListingState())

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        // "More" always continues the list on screen: the chat list, or the Archive (ADR 0033).
        load = { loadMoreConversations(currentList()) },
        onFailure = { error -> _effects.send(ConversationsEffect.ShowLoadError(error)) },
    )

    /**
     * The network-backed search scans unfiltered membership pages and matches opened previews
     * locally; no typed MLS text is sent to the old server search RPC. A network failure is not
     * reported — it signals that only the stored pages can answer instead.
     */
    private val search = ConversationSearchController(
        scope = viewModelScope,
        // A term is asked of the list the user is looking at, the Archive included (ADR 0033).
        search = { query, after -> searchConversations(query, after, currentList()) },
        onFailure = { error -> _effects.send(ConversationsEffect.ShowLoadError(error)) },
    )

    /** A resume re-subscribes both pagers for first-page reconciliation, not a filter change. */
    private val resumeGeneration = MutableStateFlow(0)

    /** Both Room-backed lists stay warm. The inactive list can take longer to open protected
     * previews; its initial unknown snapshot must not delay the selected list's first render.
     * Only a resume restarts the pagers, never a filter change. */
    private val conversations: Flow<ConversationLists> = resumeGeneration.flatMapLatest {
        val selected = currentList()
        val chatSource: Flow<PagedList<ConversationPreview>?> = conversationList(ConversationList.Chats)
        val archiveSource: Flow<PagedList<ConversationPreview>?> = conversationList(ConversationList.Archive)
        // null means the other list has not emitted its first local page yet. It is NOT an
        // empty Archive (especially offline) and cannot delay the selected list's first render.
        val chats = if (selected == ConversationList.Chats) chatSource else chatSource.onStart { emit(null) }
        val archive = if (selected == ConversationList.Archive) archiveSource else archiveSource.onStart { emit(null) }
        combine(chats, archive) { chatPage, archivePage -> ConversationLists(chatPage, archivePage) }
    }

    /** Keeps showing the last good list when a refresh fails, and reports the failure once. */
    private fun conversationList(list: ConversationList): Flow<PagedList<ConversationPreview>> = flow {
        var lastLoaded: PagedList<ConversationPreview>? = null
        observeConversations(list).collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(ConversationsEffect.ShowLoadError(result.error))
                    // Nothing known and the server failed: stop the placeholders.
                    emit(lastLoaded ?: PagedList(isLoaded = true))
                }
            }
        }
    }

    /** Everything about the device the list needs, gathered so that the state stays one combine. */
    private val environment: Flow<Environment> = combine(
        observeOnlineUsers(),
        observeConnectivity(),
        loadMore.status,
        deletion,
    ) { onlineUserIds, isOnline, loadMoreStatus, deletionState ->
        Environment(onlineUserIds, isOnline, loadMoreStatus, deletionState)
    }

    /** What the user asked for: the term and the filter chip, beside the search that answers it. */
    private val controls: Flow<Controls> = combine(listing, search.state) { listingState, searchState ->
        Controls(listingState, searchState)
    }

    /**
     * The Archive pill's count, live from the device copy (ADR 0033). It stays out of [state]: the
     * chrome wears it, and folding it into the one state would rebuild every row whenever a count
     * changed (R-PERF-8).
     */
    val archivedUnreadCount: StateFlow<Int> = observeArchivedUnreadCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), 0)

    val state: StateFlow<ConversationsUiState> = combine(conversations, environment, controls) { lists, env, control ->
        // Choose from the same emission as the filter. A delayed Room/remote answer for the
        // other list can no longer temporarily wear this pill's empty state or rows.
        val selectedPage = lists.forList(control.listing.filter.toConversationList())
        val paged = selectedPage ?: PagedList()
        val searchState = control.search
        // Online searches scan membership pages without the term and open/filter them locally;
        // offline only the already stored pages can answer (§8.8).
        val shown = displayedConversations(paged, searchState, env.isOnline)
        // The repository's online matches used the authenticated newest message text. The UI
        // formats it into a row that may no longer contain that exact text; do not filter those
        // matches a second time. The UI filter applies only to the offline stored-page answer.
        val term = if (shown.isServerAnswer) "" else control.listing.query
        val zone = timeZone()
        val now = clock.now()
        val today = MetoDateTimeFormatter.localDate(now, zone)
        ConversationsUiState(
            // Offline with nothing stored: use the existing unknown-list empty state. A list
            // that has not yet emitted its FIRST local snapshot still shows placeholders, even
            // offline, so a slow native preview cannot falsely say "No archived chats".
            isLoading = !shown.list.isLoaded &&
                (env.isOnline || control.search.isActive || selectedPage == null),
            isListLoaded = shown.list.isLoaded,
            conversations = shown.list.items
                // The pending action is hidden immediately. Once deletion succeeds the local
                // row is removed; never keep a session-long ID tombstone: an explicit re-open
                // reuses the same direct chat ID and must be visible without restarting.
                .filterNot { it.id.value == env.deletion.pending?.conversationId }
                .map { it.toItemUi(env.onlineUserIds, zone, today, now) }
                .filteredBy(term, control.listing.filter)
                .toImmutableList(),
            // "More" is the next page of matches only while the matches are the server's; the
            // stored pages — the offline answer — keep the pager's own paging and its failures,
            // so a search that fell back to the device never wears the search's error footer.
            canLoadMore = shown.list.hasMore,
            loadMoreStatus = if (shown.isServerAnswer) searchState.status else env.loadMoreStatus,
            isOffline = !env.isOnline,
            pendingDeletion = env.deletion.pending,
            isDeleting = env.deletion.isDeleting,
            query = control.listing.query,
            filter = control.listing.filter,
            isSearchOpen = control.listing.isSearchOpen,
            // A search the server could not answer is not "nothing matches": the screen says so and
            // offers the retry (R-PAGE-8). Offline this is never set — the stored pages answered.
            isSearchFailed = shown.isServerAnswer &&
                searchState.status == LoadMoreStatus.Failed &&
                shown.list.items.isEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationsUiState())

    fun onAction(action: ConversationsAction) {
        when (action) {
            ConversationsAction.Resumed -> {
                resumeGeneration.update { it + 1 }
                // A cached search page can belong to the previous foreground session too.
                val query = listing.value.query
                if (query.isNotBlank()) {
                    search.search("")
                    search.search(query)
                }
            }
            // While the rows are the server's answer, "more" means the next page of matches; while
            // the search fell back to the device, it means the next stored page (R-PAGE-8).
            ConversationsAction.LoadMore ->
                if (isSearchAnswering()) search.loadMore() else loadMore.loadMore()
            ConversationsAction.RetryLoadMore ->
                if (isSearchAnswering()) search.retry() else loadMore.retry()
            is ConversationsAction.RequestDeletion -> deletion.update { current ->
                if (current.isDeleting) current else DeletionState(pending = ConversationDeletionUi(action.conversationId, action.title))
            }
            ConversationsAction.ConfirmDeletion -> delete()
            ConversationsAction.DismissDeletion -> deletion.update { current -> if (current.isDeleting) current else DeletionState() }
            is ConversationsAction.SetPinned -> setPinned(ConversationId(action.conversationId), action.pinned)
            is ConversationsAction.SetArchived -> setArchived(ConversationId(action.conversationId), action.archived)
            ConversationsAction.OpenSearch -> listing.update { current -> current.copy(isSearchOpen = true) }
            ConversationsAction.CloseSearch -> {
                listing.update { current -> current.copy(isSearchOpen = false, query = "") }
                search.search("")
            }
            is ConversationsAction.SearchQueryChanged -> {
                listing.update { current -> current.copy(query = action.query) }
                // The repository filters unfiltered pages locally; this is already debounced.
                search.search(action.query)
            }
            is ConversationsAction.SelectFilter -> selectFilter(action.filter)
            ConversationsAction.ClearSearchAndFilters -> {
                listing.update { ListingState() }
                search.search("")
            }
        }
    }

    /** `true` while the rows on screen are the server's answer to the term (R-PAGE-8). */
    private fun isSearchAnswering(): Boolean = isServerAnswering(search.state.value, isOnline.value)

    /** The list on screen (ADR 0033). */
    private fun currentList(): ConversationList = listing.value.filter.toConversationList()

    /**
     * Chooses a filter pill. The Archive is another list (ADR 0033), so a term that is being
     * searched is asked again inside the list that is now on screen instead of leaving the
     * previous list's matches in place — and "more" starts clean, because the footer of the list
     * being left (a failure, a spinner) is not news about the list being entered.
     */
    private fun selectFilter(filter: ConversationListFilter) {
        val wasList = currentList()
        val list = filter.toConversationList()
        val query = listing.value.query
        // Clearing the term first is what lets it start over in the other list — and keeps the
        // previous list's matches off the screen, not even for a frame.
        if (wasList != list) {
            search.search("")
            loadMore.reset()
        }
        listing.update { current -> current.copy(filter = filter) }
        if (wasList != list && query.isNotBlank()) search.search(query)
    }

    /** Deletes the chat for this user; the list drops it as soon as the device copy is gone. */
    private fun delete() {
        val pending = deletion.value.pending ?: return
        if (deletion.value.isDeleting) return
        deletion.value = DeletionState(pending = pending, isDeleting = true)
        viewModelScope.launch {
            val result = deleteConversation(ConversationId(pending.conversationId))
            if (result is AppResult.Success) {
                // A search page can predate deletion; drop it and ask membership again. The
                // repository has already removed the cached row and the server now filters it.
                val query = listing.value.query
                if (query.isNotBlank()) {
                    search.search("")
                    search.search(query)
                }
            }
            deletion.value = DeletionState()
            if (result is AppResult.Failure) _effects.send(ConversationsEffect.ShowDeleteError(result.error))
        }
    }

    /**
     * Pins or unpins a chat (ADR 0032). The stored row moves at once — the list reorders itself —
     * and a refusal from the server puts it back, which is what the toast reports.
     */
    private fun setPinned(conversationId: ConversationId, pinned: Boolean) {
        viewModelScope.launch {
            val result = setConversationPinned(conversationId, pinned)
            if (result is AppResult.Failure) _effects.send(ConversationsEffect.ShowPinError(result.error))
        }
    }

    /**
     * Archives or unarchives a chat (ADR 0033). The stored row moves to the other list at once —
     * the row leaves this one — and a refusal from the server puts it back, which is what the
     * toast reports.
     */
    private fun setArchived(conversationId: ConversationId, archived: Boolean) {
        viewModelScope.launch {
            when (val result = setConversationArchived(conversationId, archived)) {
                // The row simply leaves (or appears), which on a quiet list would say nothing: the
                // toast says it did happen and offers the way back (ADR 0033).
                is AppResult.Success -> _effects.send(ConversationsEffect.ConversationArchived(conversationId.value, archived))
                is AppResult.Failure -> _effects.send(ConversationsEffect.ShowArchiveError(result.error))
            }
        }
    }

    /**
     * Last in the class on purpose: an `init` block runs where it is written, and `viewModelScope`
     * launches on the main dispatcher, which runs the body at once. Reading [search] from up there
     * — before it is assigned — dereferenced a null field and killed the app on launch.
     */
    init {
        viewModelScope.launch {
            observeConnectivity().distinctUntilChanged().collect { online ->
                isOnline.value = online
                // A search that fell back to the stored pages asks the server again the moment it
                // can, instead of waiting for the user to retype the term (R-PAGE-8).
                val current = search.state.value
                if (online && current.isActive && current.status == LoadMoreStatus.Failed) search.retry()
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

@Serializable
private data class DeletionState(val pending: ConversationDeletionUi? = null, val isDeleting: Boolean = false)

/** Presence, connectivity, the pager's status and the deletion in progress. */
private data class Environment(
    val onlineUserIds: Set<UserId>,
    val isOnline: Boolean,
    val loadMoreStatus: LoadMoreStatus,
    val deletion: DeletionState,
)

/** Independent snapshots. null is a not-yet-emitted page, not a known empty list. */
private data class ConversationLists(
    val chats: PagedList<ConversationPreview>?,
    val archive: PagedList<ConversationPreview>?,
) {
    fun forList(list: ConversationList): PagedList<ConversationPreview>? = when (list) {
        ConversationList.Chats -> chats
        ConversationList.Archive -> archive
    }
}

/** The term, the chip and the search answering the term. */
private data class Controls(val listing: ListingState, val search: ConversationSearchState)

/** The search bar's term and the chosen filter pill. */
@Serializable
private data class ListingState(
    val query: String = "",
    val filter: ConversationListFilter = ConversationListFilter.All,
    val isSearchOpen: Boolean = false,
)
