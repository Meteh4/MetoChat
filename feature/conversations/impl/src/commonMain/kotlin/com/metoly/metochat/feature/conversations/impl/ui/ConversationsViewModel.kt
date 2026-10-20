@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationPinnedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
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
import com.metoly.metochat.feature.conversations.impl.ui.model.toItemUi
import kotlin.time.Clock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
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
 */
internal class ConversationsViewModel(
    observeConversations: ObserveConversationsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    observeConnectivity: ObserveConnectivityUseCase,
    loadMoreConversations: LoadMoreConversationsUseCase,
    searchConversations: SearchConversationsUseCase,
    private val deleteConversation: DeleteConversationUseCase,
    private val setConversationPinned: SetConversationPinnedUseCase,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<ConversationsEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationsEffect> = _effects.receiveAsFlow()

    /** The connection as the list last heard it; a field, because the search's routing needs it now. */
    private val isOnline = MutableStateFlow(false)

    private val deletion = MutableStateFlow(DeletionState())

    /**
     * Chats deleted in this session. The server's search answer is a snapshot taken when it was
     * asked, so a chat deleted afterwards would come back on the next page — or on a retry — unless
     * the list remembers it is gone.
     */
    private val deletedIds = MutableStateFlow<Set<String>>(emptySet())

    /** What the search bar and the filter pills narrow the list to (R-COMP-53). */
    private val listing = MutableStateFlow(ListingState())

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreConversations() },
        onFailure = { error -> _effects.send(ConversationsEffect.ShowLoadError(error)) },
    )

    /**
     * The server's side of the search (R-PAGE-8): the device holds only the pages it has shown, so
     * a term is asked of the server, page by page. A network failure is not reported — it is the
     * signal that the stored pages answer instead.
     */
    private val search = ConversationSearchController(
        scope = viewModelScope,
        search = { query, after -> searchConversations(query, after) },
        onFailure = { error -> _effects.send(ConversationsEffect.ShowLoadError(error)) },
    )

    /** Keeps showing the last good list when a refresh fails, and reports the failure once. */
    private val conversations: Flow<PagedList<ConversationPreview>> = flow {
        var lastLoaded: PagedList<ConversationPreview>? = null
        observeConversations().collect { result ->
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
        deletedIds,
    ) { onlineUserIds, isOnline, loadMoreStatus, deletionState, deleted ->
        Environment(onlineUserIds, isOnline, loadMoreStatus, deletionState, deleted)
    }

    /** What the user asked for: the term and the filter chip, beside the search that answers it. */
    private val controls: Flow<Controls> = combine(listing, search.state) { listingState, searchState ->
        Controls(listingState, searchState)
    }

    val state: StateFlow<ConversationsUiState> = combine(conversations, environment, controls) { paged, env, control ->
        val searchState = control.search
        // Online the term is the server's question, offline it is matched against the stored pages
        // (R-PAGE-8, §8.8); `displayedConversations` holds that decision and its tests.
        val shown = displayedConversations(paged, searchState, env.isOnline)
        // A server answer already matched its rows on the peer's name, the handle and the newest
        // message, so the device's own pass — which reads a formatted preview, not the message text
        // — would drop rows the server found. It runs only for the stored pages, the offline answer.
        val term = if (shown.isServerAnswer) "" else control.listing.query
        val zone = timeZone()
        val now = clock.now()
        val today = MetoDateTimeFormatter.localDate(now, zone)
        ConversationsUiState(
            // Offline with nothing stored: the empty state with the offline banner, not placeholders.
            // Not knowing the list means placeholders — also while offline with a term in flight,
            // where the empty list would otherwise read as "no chats match".
            isLoading = !shown.list.isLoaded && (env.isOnline || control.search.isActive),
            conversations = shown.list.items
                // A chat the user deleted — or is deleting — leaves the list at once, even when the
                // rows came from a server answer that predates the deletion.
                .filterNot { it.id.value in env.deletedIds || it.id.value == env.deletion.pending?.conversationId }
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
            ConversationsAction.OpenSearch -> listing.update { current -> current.copy(isSearchOpen = true) }
            ConversationsAction.CloseSearch -> {
                listing.update { current -> current.copy(isSearchOpen = false, query = "") }
                search.search("")
            }
            is ConversationsAction.SearchQueryChanged -> {
                listing.update { current -> current.copy(query = action.query) }
                // The server answers it (R-PAGE-8); the action arrives already debounced (R-PERF-10).
                search.search(action.query)
            }
            is ConversationsAction.SelectFilter -> listing.update { current -> current.copy(filter = action.filter) }
            ConversationsAction.ClearSearchAndFilters -> {
                listing.update { ListingState() }
                search.search("")
            }
        }
    }

    /** `true` while the rows on screen are the server's answer to the term (R-PAGE-8). */
    private fun isSearchAnswering(): Boolean = isServerAnswering(search.state.value, isOnline.value)

    /** Deletes the chat for this user; the list drops it as soon as the device copy is gone. */
    private fun delete() {
        val pending = deletion.value.pending ?: return
        if (deletion.value.isDeleting) return
        deletion.value = DeletionState(pending = pending, isDeleting = true)
        viewModelScope.launch {
            val result = deleteConversation(ConversationId(pending.conversationId))
            if (result is AppResult.Success) deletedIds.update { ids -> ids + pending.conversationId }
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
    val deletedIds: Set<String>,
)

/** The term, the chip and the search answering the term. */
private data class Controls(val listing: ListingState, val search: ConversationSearchState)

/** The search bar's term and the chosen filter pill. */
@Serializable
private data class ListingState(
    val query: String = "",
    val filter: ConversationListFilter = ConversationListFilter.All,
    val isSearchOpen: Boolean = false,
)
