@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchController
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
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
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * The forward picker (ADR 0005 §8, MVI): the chats a stored message can be copied into, offline
 * first and paged exactly like the chat list, and the one tap that forwards.
 *
 * The picker performs the forward itself and reports it, the way the location picker sends its own
 * message: the chat screen only opened it, so nothing has to travel back through the stack. A tap
 * forwards at once — the subtitle of the sheet says so before the list invites one.
 *
 * The chats come from the stored pages, refreshed in the background; a term is the server's
 * question (R-PAGE-8) and falls back to matching the stored pages while the network is gone.
 */
internal class ForwardViewModel(
    private val sourceMessageId: String,
    observeConversations: ObserveConversationsUseCase,
    loadMoreConversations: LoadMoreConversationsUseCase,
    searchConversations: SearchConversationsUseCase,
    observeConnectivity: ObserveConnectivityUseCase,
    private val forwardMessage: ForwardMessageUseCase,
) : ViewModel() {

    private val _effects = Channel<ForwardEffect>(Channel.BUFFERED)
    val effects: Flow<ForwardEffect> = _effects.receiveAsFlow()

    /**
     * The connection as the picker last heard it; a field beside the stream, because routing
     * "more" and the retry has to read it now, not one emission later.
     */
    private val isOnline = MutableStateFlow(false)

    /** The chat a tap is being forwarded into; while it is set, another tap does nothing. */
    private val forwarding = MutableStateFlow<String?>(null)

    /** The chat list's own paging: the picker lists the chats, never the Archive (ADR 0033). */
    private val loadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreConversations() },
        onFailure = { error -> _effects.send(ForwardEffect.ShowListError(error)) },
    )

    /**
     * The server's side of the search (R-PAGE-8): the device holds only the pages it has shown, so
     * a term is asked of the server, page by page. A network failure is not reported — it is the
     * signal that the stored pages answer instead.
     */
    private val search = ConversationSearchController(
        scope = viewModelScope,
        search = { query, after -> searchConversations(query, after) },
        onFailure = { error -> _effects.send(ForwardEffect.ShowListError(error)) },
    )

    /** Keeps listing the last good page when a refresh fails: the picker reads, it does not write. */
    private val conversations: Flow<PagedList<ConversationPreview>> = flow {
        var lastLoaded: PagedList<ConversationPreview>? = null
        observeConversations().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                // Nothing known and the server failed: stop the placeholders, list nothing.
                is AppResult.Failure -> emit(lastLoaded ?: PagedList(isLoaded = true))
            }
        }
    }

    /**
     * Everything about the device the picker needs, gathered so that the state stays one combine
     * (`combine` reaches five typed flows, and this is three of them plus the two lists).
     */
    private val environment: Flow<Environment> = combine(
        observeConnectivity(),
        loadMore.status,
        forwarding,
    ) { online, loadMoreStatus, forwardingTargetId ->
        Environment(online, loadMoreStatus, forwardingTargetId)
    }

    val state: StateFlow<ForwardUiState> = combine(conversations, search.state, environment) { stored, term, env ->
        val shown = displayedForwardTargets(stored, term, env.isOnline)
        ForwardUiState(
            // Offline with nothing stored: the empty state with the banner, not placeholders — and
            // while a term is in flight the empty list would read as "no chats match".
            isLoading = !shown.isLoaded && (env.isOnline || term.isActive),
            targets = shown.targets.toImmutableList(),
            query = term.query,
            canLoadMore = shown.canLoadMore,
            // "More" is the next page of matches only while the matches are the server's; the
            // stored pages keep the pager's own paging and its failures.
            loadMoreStatus = if (shown.isServerAnswer) term.status else env.loadMoreStatus,
            isSearchFailed = shown.isServerAnswer &&
                term.status == LoadMoreStatus.Failed &&
                shown.targets.isEmpty(),
            isOffline = !env.isOnline,
            forwardingTargetId = env.forwardingTargetId,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ForwardUiState())

    fun onAction(action: ForwardAction) {
        when (action) {
            // The query arrives already normalized and debounced (R-PERF-10).
            is ForwardAction.QueryChanged -> search.search(action.query)
            is ForwardAction.SelectTarget -> forward(action.conversationId, action.title)
            // While the rows are the server's answer, "more" means the next page of matches; while
            // the search fell back to the device, it means the next stored page (R-PAGE-8).
            ForwardAction.LoadMore ->
                if (isSearchAnswering()) search.loadMore() else loadMore.loadMore()
            ForwardAction.RetryLoadMore ->
                if (isSearchAnswering()) search.retry() else loadMore.retry()
        }
    }

    /**
     * Copies the message into [conversationId] at once. A second tap while one is running does
     * nothing; after a success the sheet closes, so the row keeps its spinner until it does. A
     * refusal puts the row back and is worded by the sheet (MC010, MC011, MC017 among them).
     */
    private fun forward(conversationId: String, title: String) {
        if (forwarding.value != null) return
        forwarding.value = conversationId
        viewModelScope.launch {
            val result = forwardMessage(
                sourceId = MessageId(sourceMessageId),
                targetConversationId = ConversationId(conversationId),
            )
            when (result) {
                is AppResult.Success -> _effects.send(ForwardEffect.Forwarded(title))
                is AppResult.Failure -> {
                    forwarding.value = null
                    _effects.send(ForwardEffect.ShowMessageError(result.error))
                }
            }
        }
    }

    /** `true` while the rows on screen are the server's answer to the term (R-PAGE-8). */
    private fun isSearchAnswering(): Boolean = isServerAnswering(search.state.value, isOnline.value)

    /**
     * Last in the class on purpose: an `init` block runs where it is written, and `viewModelScope`
     * launches on the main dispatcher, which runs the body at once — reading [search] from above it
     * would dereference a field that is not assigned yet.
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

/** Connectivity, the pager's status and the forward in flight. */
@Serializable
private data class Environment(
    val isOnline: Boolean,
    val loadMoreStatus: LoadMoreStatus,
    val forwardingTargetId: String?,
)
