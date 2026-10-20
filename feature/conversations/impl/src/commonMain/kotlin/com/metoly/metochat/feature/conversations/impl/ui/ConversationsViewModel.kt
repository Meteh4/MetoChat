@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import com.metoly.metochat.feature.conversations.impl.ui.model.filteredBy
import com.metoly.metochat.feature.conversations.impl.ui.model.toItemUi
import kotlin.time.Clock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
    private val deleteConversation: DeleteConversationUseCase,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<ConversationsEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationsEffect> = _effects.receiveAsFlow()

    private val deletion = MutableStateFlow(DeletionState())

    /** What the search bar and the filter pills narrow the list to (R-COMP-53). */
    private val listing = MutableStateFlow(ListingState())

    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreConversations() },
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

    val state: StateFlow<ConversationsUiState> = combine(
        conversations,
        observeOnlineUsers(),
        observeConnectivity(),
        loadMore.status,
        deletion,
    ) { paged, onlineUserIds, isOnline, loadMoreStatus, deletionState ->
        val zone = timeZone()
        val now = clock.now()
        val today = MetoDateTimeFormatter.localDate(now, zone)
        ConversationsUiState(
            // Offline with nothing stored: the empty state with the offline banner, not placeholders.
            isLoading = !paged.isLoaded && isOnline,
            conversations = paged.items.map { it.toItemUi(onlineUserIds, zone, today, now) }.toImmutableList(),
            canLoadMore = paged.hasMore,
            loadMoreStatus = loadMoreStatus,
            isOffline = !isOnline,
            pendingDeletion = deletionState.pending,
            isDeleting = deletionState.isDeleting,
        )
    }.combine(listing) { base, listing ->
        // The display list is the base list run through the search and the filter pills; the
        // narrowings are pure (ConversationFilter), so this re-runs only when one of them changes.
        base.copy(
            conversations = base.conversations.filteredBy(listing.query, listing.filter).toImmutableList(),
            query = listing.query,
            filter = listing.filter,
            isSearchOpen = listing.isSearchOpen,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationsUiState())

    fun onAction(action: ConversationsAction) {
        when (action) {
            ConversationsAction.LoadMore -> loadMore.loadMore()
            ConversationsAction.RetryLoadMore -> loadMore.retry()
            is ConversationsAction.RequestDeletion -> deletion.update { current ->
                if (current.isDeleting) current else DeletionState(pending = ConversationDeletionUi(action.conversationId, action.title))
            }
            ConversationsAction.ConfirmDeletion -> delete()
            ConversationsAction.DismissDeletion -> deletion.update { current -> if (current.isDeleting) current else DeletionState() }
            ConversationsAction.OpenSearch -> listing.update { current -> current.copy(isSearchOpen = true) }
            ConversationsAction.CloseSearch -> listing.update { current -> current.copy(isSearchOpen = false, query = "") }
            is ConversationsAction.SearchQueryChanged -> listing.update { current -> current.copy(query = action.query) }
            is ConversationsAction.SelectFilter -> listing.update { current -> current.copy(filter = action.filter) }
            ConversationsAction.ClearSearchAndFilters -> listing.update { ListingState() }
        }
    }

    /** Deletes the chat for this user; the list drops it as soon as the device copy is gone. */
    private fun delete() {
        val pending = deletion.value.pending ?: return
        if (deletion.value.isDeleting) return
        deletion.value = DeletionState(pending = pending, isDeleting = true)
        viewModelScope.launch {
            val result = deleteConversation(ConversationId(pending.conversationId))
            deletion.value = DeletionState()
            if (result is AppResult.Failure) _effects.send(ConversationsEffect.ShowDeleteError(result.error))
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

@Serializable
private data class DeletionState(val pending: ConversationDeletionUi? = null, val isDeleting: Boolean = false)

/** The search bar's term and the chosen filter pill. */
@Serializable
private data class ListingState(
    val query: String = "",
    val filter: ConversationListFilter = ConversationListFilter.All,
    val isSearchOpen: Boolean = false,
)
