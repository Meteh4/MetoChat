@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.message.MessageSearchText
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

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
    private val openingCache: ChatOpeningCache,
    private val clock: Clock = Clock.System,
    private val mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {
    private val search = MutableStateFlow(SearchState())
    private var searchJob: Job? = null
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
    private val messages = observeMessages(conversationId).map { result ->
        when (result) {
            is AppResult.Success -> SearchTimeline(viewerId = result.data.viewerId.value)
            is AppResult.Failure -> SearchTimeline()
        }
    }.flowOn(mappingDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
        openingCache.initialMessages(conversationId)?.let {
            SearchTimeline(viewerId = it.viewerId)
        } ?: SearchTimeline())
    private val preview = observeConversation(conversationId).map { result ->
        (result as? AppResult.Success)?.data
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<ChatSearchUi> = combine(search, messages, preview) { search, messages, preview ->
        searchUi(search, preview, messages.viewerId)
    }.flowOn(mappingDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatSearchUi())

    fun onAction(action: ChatSearchAction) {
        when (action) {
            is ChatSearchAction.QueryChanged -> {
                val term = MessageSearchText.normalizeQuery(action.query)
                if (term == search.value.query) return
                searchJob?.cancel()
                search.value = SearchState(query = term)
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
            val result: AppResult<SearchPage<Message, MessageCursor>, MessageError> =
                searchMessages(conversationId, query, after)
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
    ): ChatSearchUi {
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        return ChatSearchUi(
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
    val query: String = "",
    val results: ImmutableList<Message> = persistentListOf(),
    val cursor: MessageCursor? = null,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
    val status: LoadMoreStatus = LoadMoreStatus.Idle,
    val failure: MessageError? = null,
)

private data class SearchTimeline(
    val viewerId: String? = null,
)
