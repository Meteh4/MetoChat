package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.conversations.impl.ui.model.toItemUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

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
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<ConversationsEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationsEffect> = _effects.receiveAsFlow()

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
    ) { paged, onlineUserIds, isOnline, loadMoreStatus ->
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        ConversationsUiState(
            // Offline with nothing stored: the empty state with the offline banner, not placeholders.
            isLoading = !paged.isLoaded && isOnline,
            conversations = paged.items.map { it.toItemUi(onlineUserIds, zone, today) }.toImmutableList(),
            canLoadMore = paged.hasMore,
            loadMoreStatus = loadMoreStatus,
            isOffline = !isOnline,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationsUiState())

    fun onAction(action: ConversationsAction) {
        when (action) {
            ConversationsAction.LoadMore -> loadMore.loadMore()
            ConversationsAction.RetryLoadMore -> loadMore.retry()
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
