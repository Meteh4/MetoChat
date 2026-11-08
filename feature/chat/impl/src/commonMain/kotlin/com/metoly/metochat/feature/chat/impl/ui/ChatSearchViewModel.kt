@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.message.MessageSearchText
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SearchMessagesUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.model.LocalMessageSearch
import com.metoly.metochat.feature.chat.impl.ui.model.toGroupMemberNames
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * One device-only search result per loaded-timeline snapshot and query (F11).
 *
 * `state` combines three flows: the search box, the observed timeline and the conversation
 * preview. A preview update, a load-status transition or an unrelated search flag change wakes
 * that combine even though neither the decrypted messages nor the query changed. Recomputing the
 * local search there would filter and sort every loaded message again on each of those frames.
 *
 * The `input` is compared by identity: [ChatSearchViewModel] builds a fresh `SearchTimeline` for
 * every `observeMessages` emission, so a new timeline always recomputes, while unrelated
 * emissions reuse the very same [ImmutableList] result and keep strong skipping intact.
 */
internal class SearchResultsCache<I : Any, T>(
    private val compute: (I, String) -> ImmutableList<T>,
) {
    private var input: I? = null
    private var query: String? = null
    private var results: ImmutableList<T> = persistentListOf()

    /** The cached result for this exact snapshot and query, computing it only on a real change. */
    fun of(input: I, query: String): ImmutableList<T> {
        if (input === this.input && query == this.query) return results
        val next = compute(input, query)
        this.input = input
        this.query = query
        results = next
        return next
    }
}

/**
 * Memoises the mapped UI rows of a search page (F02/F11/R-PERF-8).
 *
 * `state` combines the search box, the observed timeline and the conversation preview. A query
 * keystroke, a load-status transition, a preview change or an unrelated search flag wakes that
 * combine, and every emission formats a snippet, a day and a clock time for every single match.
 * Those rows depend only on the result list, the preview, the viewer, the zone and the current
 * day, so the same [ImmutableList] instance survives the other frames and keeps strong skipping.
 *
 * The key comparison is injected so callers can use identity for immutable collections and
 * equality for scalars; `compute` is injected to keep this cache pure and testable.
 */
internal class MappedSearchRowsCache<K : Any, R>(
    private val sameAs: (K, K) -> Boolean,
    private val compute: (K) -> ImmutableList<R>,
) {
    private var key: K? = null
    private var rows: ImmutableList<R> = persistentListOf()

    /** The same rows until `sameAs` says the key changed. */
    fun of(key: K): ImmutableList<R> {
        val previous = this.key
        if (previous != null && sameAs(previous, key)) return rows
        val next = compute(key)
        this.key = key
        rows = next
        return next
    }
}

/** Only these inputs change a mapped search row; cheap status fields stay live in `ChatSearchUi`. */
private data class SearchRowKey(
    val results: ImmutableList<Message>,
    val preview: ConversationPreview?,
    val viewerId: String?,
    val zone: TimeZone,
    val today: LocalDate,
)

/** Route-scoped search. It never starts chat presence, composer, media or typing observers. */
internal class ChatSearchViewModel(
    private val conversationId: ConversationId,
    private val observeMessages: ObserveMessagesUseCase,
    private val observeConversation: ObserveConversationUseCase,
    private val searchMessages: SearchMessagesUseCase,
    private val decryptMessage: DecryptMessageUseCase,
    private val security: ConversationSecurityUseCase,
    private val openingCache: ChatOpeningCache,
    private val clock: Clock = Clock.System,
    private val mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {
    private val search = MutableStateFlow(SearchState())
    private var searchJob: Job? = null
    // A fresh SearchTimeline means a new decrypted emission; anything else can reuse the
    // last device-only matches instead of filtering and sorting the whole page again.
    private val localResults = SearchResultsCache<SearchTimeline, Message> { timeline, query ->
        LocalMessageSearch.search(timeline.searchableMessages, query).toImmutableList()
    }
    // Rows format a snippet, a day and a time per match. Reuse them until their inputs change;
    // query, status, hasMore and failure still update on every emission.
    private val mappedRows = MappedSearchRowsCache<SearchRowKey, ChatSearchResultUi>(
        sameAs = { a, b ->
            a.results === b.results && a.preview === b.preview && a.viewerId == b.viewerId &&
                a.zone.id == b.zone.id && a.today == b.today
        },
        compute = { key ->
            val current = key.preview
            val senderNames = if (current != null && current.kind == ConversationKind.Group) {
                current.toGroupMemberNames()
            } else emptyMap()
            val senderAvatars = when {
                current == null -> emptyMap()
                current.kind == ConversationKind.Group ->
                    current.participants.associate { it.profile.id.value to it.profile.avatarUrl }
                else -> current.peer?.let { mapOf(it.id.value to it.avatarUrl) } ?: emptyMap()
            }
            key.results.map { message ->
                message.toSearchResultUi(
                    senderNames = senderNames,
                    senderAvatars = senderAvatars,
                    viewerId = key.viewerId,
                    zone = key.zone,
                    today = key.today,
                )
            }.toImmutableList()
        },
    )
    private val opener = openingCache.timelineOpener(conversationId, decryptMessage)
    private val messages = observeMessages(conversationId).map { result ->
        when (result) {
            is AppResult.Success -> {
                val opened = opener.open(result.data)
                SearchTimeline(isLoaded = opened.isLoaded, isFresh = true, viewerId = opened.viewerId.value,
                    isEncrypted = result.data.messages.any { it.content is MessageContent.Encrypted },
                    canLoadOlder = opened.hasOlderMessages,
                    searchableMessages = opened.messages.toImmutableList())
            }
            is AppResult.Failure -> SearchTimeline(failure = result.error)
        }
    }.flowOn(mappingDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
        openingCache.initialMessages(conversationId)?.let {
            SearchTimeline(isLoaded = it.isLoaded, viewerId = it.viewerId, canLoadOlder = it.canLoadOlder, searchableMessages = it.searchableMessages)
        } ?: SearchTimeline())
    private val preview = observeConversation(conversationId).map { result ->
        (result as? AppResult.Success)?.data
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<ChatSearchUi> = combine(search, messages, preview) { search, messages, preview ->
        val current = if (search.isLocal && search.isLoaded && messages.failure != null) {
            search.copy(status = LoadMoreStatus.Failed, failure = messages.failure)
        } else if (search.isLocal && search.isLoaded && search.status == LoadMoreStatus.Idle) {
            search.copy(results = localResults.of(messages, search.query))
        } else search
        searchUi(current, preview, messages.viewerId, messages.canLoadOlder)
    }.flowOn(mappingDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatSearchUi())

    init {
        viewModelScope.launch {
            val local = security.isEndToEnd(conversationId) || searchMessages.isLocalOnly(conversationId)
            search.update { it.copy(isLocal = local || it.isLocal) }
        }
    }

    fun onAction(action: ChatSearchAction) {
        when (action) {
            is ChatSearchAction.QueryChanged -> {
                val term = MessageSearchText.normalizeQuery(action.query)
                if (term == search.value.query) return
                searchJob?.cancel()
                search.value = SearchState(isLocal = search.value.isLocal, query = term)
                if (term.isNotEmpty()) loadPage(null)
            }
            ChatSearchAction.LoadMore -> if (search.value.hasMore && search.value.status == LoadMoreStatus.Idle) loadPage(search.value.cursor)
            ChatSearchAction.Retry -> if (search.value.query.isNotEmpty() && search.value.status != LoadMoreStatus.Loading) loadPage(search.value.cursor)
        }
    }

    private fun loadPage(after: MessageCursor?) {
        val query = search.value.query
        search.update { it.copy(status = LoadMoreStatus.Loading, failure = null) }
        searchJob = viewModelScope.launch {
            // Resolve security for every request; an unknown/cold route never defaults to server search.
            val endToEnd = security.isEndToEnd(conversationId)
            // A warm plaintext snapshot cannot prove the current timeline has no ciphertext.
            val snapshot = messages.first { it.failure != null || (it.isLoaded && (endToEnd || it.isFresh)) }
            // A group whose messages are sealed has no searchable text on the server either.
            val local = endToEnd || snapshot.isEncrypted || searchMessages.isLocalOnly(conversationId)
            search.update { it.copy(isLocal = local) }
            val result: AppResult<SearchPage<Message, MessageCursor>, MessageError> = if (snapshot.failure != null) {
                AppResult.Failure(snapshot.failure)
            } else if (local) {
                withContext(mappingDispatcher) {
                    AppResult.Success(SearchPage<Message, MessageCursor>(items = LocalMessageSearch.search(snapshot.searchableMessages, query)))
                }
            } else searchMessages(conversationId, query, after)
            coroutineContext.ensureActive()
            search.update { current ->
                if (current.query != query) current else when (result) {
                    is AppResult.Success -> current.copy(
                        results = (if (after == null) result.data.items else (current.results + result.data.items).distinctBy { it.id }).toImmutableList(),
                        cursor = result.data.nextCursor, hasMore = result.data.hasMore,
                        isLoaded = true, status = LoadMoreStatus.Idle, failure = null)
                    is AppResult.Failure -> current.copy(isLoaded = true, status = LoadMoreStatus.Failed, failure = result.error)
                }
            }
        }
    }

    /**
     * The search as the screen shows it: every row carries the sender (in a group) with the day and
     * the clock time of its message, resolved here rather than while drawing (R-PERF-8).
     */
    private fun searchUi(
        search: SearchState,
        preview: ConversationPreview?,
        viewerId: String?,
        localHistoryLimited: Boolean,
    ): ChatSearchUi {
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        return ChatSearchUi(
            isLocal = search.isLocal,
            localHistoryLimited = search.isLocal && localHistoryLimited,
            query = search.query,
            results = mappedRows.of(SearchRowKey(search.results, preview, viewerId, zone, today)),
            isSearching = search.status == LoadMoreStatus.Loading,
            isLoaded = search.isLoaded,
            hasMore = search.hasMore,
            loadMoreStatus = search.status,
            failure = search.failure,
        )
    }

    /** One match as a row: who wrote it (in a group), what it says, the day and the time. */
    private fun Message.toSearchResultUi(
        senderNames: Map<String, String>,
        senderAvatars: Map<String, String?>,
        viewerId: String?,
        zone: TimeZone,
        today: LocalDate,
    ): ChatSearchResultUi = ChatSearchResultUi(
        messageId = id.value,
        senderName = senderNames[senderId.value]?.takeIf { senderId.value != viewerId },
        text = searchSnippet(),
        day = MetoDateTimeFormatter.messageDay(MetoDateTimeFormatter.localDate(sentAt, zone), today),
        time = MetoDateTimeFormatter.time(sentAt, zone),
        isOwnMessage = viewerId != null && senderId.value == viewerId,
        senderAvatarUrl = senderAvatars[senderId.value]?.takeIf { senderId.value != viewerId },
        kind = searchResultKind(),
        detail = searchDetail(),
        thumbnailSource = searchThumbnail(),
    )

    private fun Message.searchResultKind(): ChatSearchResultKind = when (content) {
        is MessageContent.Image, is MessageContent.MultiImage -> ChatSearchResultKind.Photo
        is MessageContent.Video -> ChatSearchResultKind.Video
        is MessageContent.Audio, is MessageContent.AudioFile -> ChatSearchResultKind.Audio
        is MessageContent.Document -> ChatSearchResultKind.Document
        is MessageContent.Location -> ChatSearchResultKind.Location
        is MessageContent.Poll -> ChatSearchResultKind.Poll
        else -> ChatSearchResultKind.Text
    }

    private fun Message.searchDetail(): String? = when (val current = content) {
        is MessageContent.Text -> linkPreview?.domain
        is MessageContent.Document -> current.document.fileName
        is MessageContent.AudioFile -> current.audio.fileName
        is MessageContent.Video -> current.video.durationMillis?.let(MediaFormatter::duration)
        is MessageContent.Audio -> MediaFormatter.duration(current.audio.durationMillis)
        else -> null
    }

    private fun Message.searchThumbnail(): MediaSource? = when (val current = content) {
        is MessageContent.Image -> current.image.source
        is MessageContent.MultiImage -> current.images.firstOrNull()?.source
        is MessageContent.Video -> current.video.thumbnail
        else -> null
    }

    /**
     * The text of a match the way the chat shows it: the body of a text message (enriched with its
     * unfurled link title when present), the caption of an attachment, or the question of a poll.
     */
    private fun Message.searchSnippet(): String? = MessageSearchText.snippet(this)

}

internal data class SearchState(
    /** Encrypted chats search the opened timeline on this device; plaintext chats ask the server. */
    val isLocal: Boolean = false,
    val query: String = "",
    val results: ImmutableList<Message> = persistentListOf(),
    val cursor: MessageCursor? = null,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
    val status: LoadMoreStatus = LoadMoreStatus.Idle,
    val failure: MessageError? = null,
)

private data class SearchTimeline(
    val isLoaded: Boolean = false,
    val isFresh: Boolean = false,
    val viewerId: String? = null,
    val canLoadOlder: Boolean = false,
    val isEncrypted: Boolean = false,
    val searchableMessages: ImmutableList<Message> = persistentListOf(),
    val failure: MessageError? = null,
)
