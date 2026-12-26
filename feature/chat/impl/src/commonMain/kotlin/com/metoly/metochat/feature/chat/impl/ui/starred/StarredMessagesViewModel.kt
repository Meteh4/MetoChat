@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadStarredMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntents
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.toChatHeaderUi
import com.metoly.metochat.feature.chat.impl.ui.model.toGroupMemberNames
import com.metoly.metochat.feature.chat.impl.ui.model.toLinkPreviewUi
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Pages through the starred messages, enriches them with conversation context, and supports search, filtering, and unstarring. */
internal class StarredMessagesViewModel(
    private val loadStarredMessages: LoadStarredMessagesUseCase,
    private val setMessageStar: SetMessageStarUseCase? = null,
    observeConversations: ObserveConversationsUseCase? = null,
    observeCurrentUser: ObserveCurrentUserProfileUseCase? = null,
    private val chatIntents: ChatOpenIntents = ChatOpenIntents(),
    private val clock: Clock = Clock.System,
) : ViewModel() {

    private val rawMessages = MutableStateFlow<List<Message>>(emptyList())
    private val conversationsById = MutableStateFlow<Map<String, ConversationPreview>>(emptyMap())
    private val currentUserId = MutableStateFlow<String?>(null)
    private val _state = MutableStateFlow(StarredMessagesUi())
    val state: StateFlow<StarredMessagesUi> = _state.asStateFlow()

    private val _effects = Channel<StarredMessagesEffect>(Channel.BUFFERED)
    val effects: Flow<StarredMessagesEffect> = _effects.receiveAsFlow()

    private var isRequestRunning = false

    private data class ConversationUiContext(
        val header: ChatPeerUi?,
        val senderNames: Map<String, String>,
    )

    init {
        if (observeConversations != null) {
            viewModelScope.launch {
                observeConversations().collect { result ->
                    if (result is AppResult.Success) {
                        conversationsById.value = result.data.items.associateBy { it.id.value }
                        rebuildItems()
                    }
                }
            }
        }
        if (observeCurrentUser != null) {
            viewModelScope.launch {
                observeCurrentUser().collect { profile ->
                    currentUserId.value = profile?.id?.value
                    rebuildItems()
                }
            }
        }
        loadPage(before = null)
    }

    fun onAction(action: StarredMessagesAction) {
        when (action) {
            StarredMessagesAction.LoadMore -> if (_state.value.canLoadMore) loadPage(cursor())
            StarredMessagesAction.Retry -> loadPage(cursor())
            StarredMessagesAction.ToggleSearch -> toggleSearch()
            is StarredMessagesAction.QueryChanged -> updateFilter(query = action.query)
            is StarredMessagesAction.FilterSelected -> updateFilter(filter = action.filter)
            StarredMessagesAction.ClearFilters -> updateFilter(query = "", filter = StarredFilter.All)
            is StarredMessagesAction.OpenMessage -> openMessage(action.conversationId, action.messageId)
            is StarredMessagesAction.Unstar -> unstar(action.messageId)
        }
    }

    private fun cursor(): Instant? = rawMessages.value.lastOrNull()?.sentAt

    private fun loadPage(before: Instant?) {
        if (isRequestRunning) return
        isRequestRunning = true
        _state.update { it.copy(isLoading = true, hasFailed = false) }
        viewModelScope.launch {
            try {
                when (val result = loadStarredMessages(before)) {
                    is AppResult.Success -> {
                        val existingIds = rawMessages.value.mapTo(HashSet()) { it.id.value }
                        val added = result.data.filterNot { it.id.value in existingIds }
                        rawMessages.value += added
                        _state.update { it.copy(canLoadMore = added.isNotEmpty()) }
                        rebuildItems()
                    }
                    is AppResult.Failure -> _state.update { it.copy(hasFailed = true) }
                }
            } finally {
                _state.update { it.copy(isLoading = false) }
                isRequestRunning = false
            }
        }
    }

    private fun toggleSearch() {
        val closing = _state.value.isSearchOpen
        _state.update { state ->
            state.copy(
                isSearchOpen = !closing,
                query = if (closing) "" else state.query,
            )
        }
        if (closing) rebuildItems()
    }

    private fun updateFilter(
        query: String = _state.value.query,
        filter: StarredFilter = _state.value.filter,
    ) {
        _state.update { it.copy(query = query, filter = filter) }
        rebuildItems()
    }

    private fun openMessage(conversationId: String, messageId: String) {
        chatIntents.requestJumpToMessage(
            conversationId = ConversationId(conversationId),
            messageId = messageId,
            now = clock.now(),
        )
    }

    private fun unstar(messageId: String) {
        val previous = rawMessages.value
        var removed: Message? = null
        val remaining = buildList(previous.size) {
            for (message in previous) {
                if (message.id.value == messageId) {
                    if (removed == null) removed = message
                } else {
                    add(message)
                }
            }
        }
        val removedMessage = removed ?: return
        rawMessages.value = remaining
        rebuildItems()
        _effects.trySend(StarredMessagesEffect.MessageUnstarred)

        val useCase = setMessageStar ?: return
        viewModelScope.launch {
            val result = useCase(MessageId(messageId), starred = false)
            if (result is AppResult.Failure) {
                rawMessages.value = (rawMessages.value + removedMessage).sortedByDescending { it.sentAt }
                rebuildItems()
            }
        }
    }

    private fun rebuildItems() {
        val zone = TimeZone.currentSystemDefault()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        val previews = conversationsById.value
        val viewerId = currentUserId.value
        val messages = rawMessages.value
        val current = _state.value
        val filter = current.filter
        val normalizedQuery = current.query.trim()
        val contexts = mutableMapOf<String, ConversationUiContext>()
        val filtered = buildList {
            for (message in messages) {
                val context = contexts.getOrPut(message.conversationId.value) {
                    val preview = previews[message.conversationId.value]
                    val header = preview?.toChatHeaderUi()
                    ConversationUiContext(
                        header = header,
                        senderNames = if (header?.isGroup == true) preview?.toGroupMemberNames().orEmpty() else emptyMap(),
                    )
                }
                val item = message.toStarredUi(
                    header = context.header,
                    senderNames = context.senderNames,
                    viewerId = viewerId,
                    zone = zone,
                    today = today,
                )
                if (item.matchesFilter(filter) && item.matchesQuery(normalizedQuery)) add(item)
            }
        }
        _state.update { state ->
            state.copy(
                items = filtered.toImmutableList(),
                totalCount = messages.size,
            )
        }
    }
}

private fun Message.toStarredUi(
    header: ChatPeerUi?,
    senderNames: Map<String, String>,
    viewerId: String?,
    zone: TimeZone,
    today: LocalDate,
): StarredMessageUi {
    val isGroup = header?.isGroup == true
    val isOwn = viewerId != null && senderId.value == viewerId
    val senderName = when {
        isOwn -> null
        isGroup -> senderNames[senderId.value]
        else -> header?.title
    }
    return StarredMessageUi(
        messageId = id.value,
        conversationId = conversationId.value,
        text = starredSnippet(),
        sentAt = sentAt,
        kind = starredKind(),
        detail = starredDetail(),
        thumbnailSource = starredThumbnail(),
        conversationTitle = header?.title,
        conversationAvatarUrl = header?.avatarUrl,
        groupPhotoPath = header?.groupPhotoPath,
        isGroup = isGroup,
        senderName = senderName,
        isOwnMessage = isOwn,
        day = MetoDateTimeFormatter.messageDay(MetoDateTimeFormatter.localDate(sentAt, zone), today),
        time = MetoDateTimeFormatter.time(sentAt, zone),
        linkPreview = linkPreview?.toLinkPreviewUi(),
    )
}

private fun Message.starredKind(): StarredMessageKind = when (content) {
    is MessageContent.Text -> StarredMessageKind.Text
    is MessageContent.Image, is MessageContent.MultiImage -> StarredMessageKind.Photo
    is MessageContent.Video -> StarredMessageKind.Video
    is MessageContent.Audio -> StarredMessageKind.Voice
    is MessageContent.AudioFile -> StarredMessageKind.Audio
    is MessageContent.Document -> StarredMessageKind.Document
    is MessageContent.Location -> StarredMessageKind.Location
    is MessageContent.Poll -> StarredMessageKind.Poll
    is MessageContent.Sticker -> StarredMessageKind.Sticker
    else -> StarredMessageKind.Text
}

private fun Message.starredSnippet(): String? = when (val current = content) {
    is MessageContent.Text -> current.body
    is MessageContent.Image -> current.caption
    is MessageContent.MultiImage -> current.caption
    is MessageContent.Video -> current.caption
    is MessageContent.AudioFile -> current.caption ?: current.audio.fileName
    is MessageContent.Document -> current.caption ?: current.document.fileName
    is MessageContent.Location -> current.label
    is MessageContent.Poll -> current.poll.question
    else -> null
}

private fun Message.starredDetail(): String? = when (val current = content) {
    is MessageContent.MultiImage -> "${current.images.size}"
    is MessageContent.Video -> current.video.durationMillis?.let(MediaFormatter::duration)
    is MessageContent.Audio -> MediaFormatter.duration(current.audio.durationMillis)
    is MessageContent.AudioFile -> current.audio.durationMillis?.let(MediaFormatter::duration)
        ?: current.audio.sizeBytes?.let(MediaFormatter::fileSize)
    is MessageContent.Document -> current.document.sizeBytes?.let(MediaFormatter::fileSize)
    else -> null
}

private fun Message.starredThumbnail(): MediaSource? = when (val current = content) {
    is MessageContent.Image -> current.image.source
    is MessageContent.MultiImage -> current.images.firstOrNull()?.source
    is MessageContent.Video -> current.video.thumbnail
    else -> null
}

private fun StarredMessageUi.matchesFilter(filter: StarredFilter): Boolean = when (filter) {
    StarredFilter.All -> true
    StarredFilter.Text -> kind == StarredMessageKind.Text
    StarredFilter.Media -> kind == StarredMessageKind.Photo || kind == StarredMessageKind.Video ||
        kind == StarredMessageKind.Sticker
    StarredFilter.Audio -> kind == StarredMessageKind.Voice || kind == StarredMessageKind.Audio
    StarredFilter.Files -> kind == StarredMessageKind.Document
    StarredFilter.Other -> kind == StarredMessageKind.Location || kind == StarredMessageKind.Poll
}

private fun StarredMessageUi.matchesQuery(query: String): Boolean {
    if (query.isEmpty()) return true
    return text?.contains(query, ignoreCase = true) == true ||
        detail?.contains(query, ignoreCase = true) == true ||
        conversationTitle?.contains(query, ignoreCase = true) == true ||
        senderName?.contains(query, ignoreCase = true) == true ||
        linkPreview?.title?.contains(query, ignoreCase = true) == true ||
        linkPreview?.domain?.contains(query, ignoreCase = true) == true
}
