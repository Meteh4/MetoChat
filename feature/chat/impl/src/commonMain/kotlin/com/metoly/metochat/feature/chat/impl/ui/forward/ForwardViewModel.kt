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
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchController
import com.metoly.metochat.core.ui.paging.ConversationSearchState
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
 * question (R-PAGE-8) and falls back to matching the stored pages while the network is gone. A term
 * asks the Archive as well as the chat list, because a chat the user archived is a target like any
 * other and would otherwise be unreachable from here (ADR 0033).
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

    /**
     * The same question asked of the Archive, which is a list of its own and never part of the one
     * above (ADR 0033): without it an archived chat could not be forwarded to, and a term that only
     * matches one would answer "no chats found".
     *
     * Its failure is not reported: one term is one question, and a server that refuses it refuses
     * both lists, which would say the same thing twice. Either failure wears the retry footer.
     */
    private val archivedSearch = ConversationSearchController(
        scope = viewModelScope,
        search = { query, after -> searchConversations(query, after, ConversationList.Archive) },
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
     * (`combine` reaches five typed flows, and this is three of them plus the three lists).
     */
    private val environment: Flow<Environment> = combine(
        observeConnectivity(),
        loadMore.status,
        forwarding,
    ) { online, loadMoreStatus, forwardingTargetId ->
        Environment(online, loadMoreStatus, forwardingTargetId)
    }

    val state: StateFlow<ForwardUiState> =
        combine(conversations, search.state, archivedSearch.state, environment) { stored, term, archived, env ->
            val shown = displayedForwardTargets(stored, term, archived, env.isOnline)
            ForwardUiState(
                // Offline with nothing stored: the empty state with the banner, not placeholders — and
                // while a term is in flight the empty list would read as "no chats match".
                isLoading = !shown.isLoaded && (env.isOnline || term.isActive),
                targets = shown.targets.toImmutableList(),
                query = term.query,
                canLoadMore = shown.canLoadMore,
                // "More" is the next page of matches only while the matches are the server's; the
                // stored pages keep the pager's own paging and its failures.
                loadMoreStatus = if (shown.isServerAnswer) activeSearchStatus(term, archived) else env.loadMoreStatus,
                isSearchFailed = shown.isServerAnswer &&
                    shown.targets.isEmpty() &&
                    (term.status == LoadMoreStatus.Failed || archived.status == LoadMoreStatus.Failed),
                isOffline = !env.isOnline,
                forwardingTargetId = env.forwardingTargetId,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ForwardUiState())

    fun onAction(action: ForwardAction) {
        when (action) {
            // The query arrives already normalized and debounced (R-PERF-10). Both lists answer it.
            is ForwardAction.QueryChanged -> {
                search.search(action.query)
                archivedSearch.search(action.query)
            }
            is ForwardAction.SelectTarget -> forward(action.conversationId, action.title)
            // While the rows are the server's answer, "more" means the next page of matches, the
            // chats' before the archived ones'; while the search fell back to the device, it means
            // the next stored page (R-PAGE-8).
            ForwardAction.LoadMore -> when {
                !isSearchAnswering() -> loadMore.loadMore()
                search.state.value.hasMore -> search.loadMore()
                else -> archivedSearch.loadMore()
            }
            ForwardAction.RetryLoadMore -> when {
                !isSearchAnswering() -> loadMore.retry()
                search.state.value.status == LoadMoreStatus.Failed -> search.retry()
                else -> archivedSearch.retry()
            }
        }
    }

    /**
     * Copies the message into [conversationId] at once. A second tap while one is running does
     * nothing; the confirmation names the chat and offers the way to it, and a refusal puts the row
     * back and is worded by the sheet (MC010, MC011, MC017 among them).
     */
    private fun forward(conversationId: String, title: String) {
        if (forwarding.value != null) return
        forwarding.value = conversationId
        viewModelScope.launch {
            val result = forwardMessage(
                sourceId = MessageId(sourceMessageId),
                targetConversationId = ConversationId(conversationId),
            )
            // Whichever way it ends the row is released: on a success the sheet is closing anyway,
            // and a row left spinning would take every later tap with it.
            forwarding.value = null
            when (result) {
                is AppResult.Success -> _effects.send(ForwardEffect.Forwarded(conversationId, title))
                is AppResult.Failure -> _effects.send(ForwardEffect.ShowMessageError(result.error))
            }
        }
    }

    /** `true` while the rows on screen are the server's answer to the term (R-PAGE-8). */
    private fun isSearchAnswering(): Boolean =
        isServerAnswering(search.state.value, archivedSearch.state.value, isOnline.value)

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
                if (online) retryFailedSearch(search)
                if (online) retryFailedSearch(archivedSearch)
            }
        }
    }

    private fun retryFailedSearch(controller: ConversationSearchController) {
        val current = controller.state.value
        if (current.isActive && current.status == LoadMoreStatus.Failed) controller.retry()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** The status of the search that owns the next page of matches: the chats' before the archived ones'. */
private fun activeSearchStatus(search: ConversationSearchState, archived: ConversationSearchState): LoadMoreStatus =
    if (search.hasMore || search.status != LoadMoreStatus.Idle) search.status else archived.status

/** Connectivity, the pager's status and the forward in flight. */
@Serializable
private data class Environment(
    val isOnline: Boolean,
    val loadMoreStatus: LoadMoreStatus,
    val forwardingTargetId: String?,
)
