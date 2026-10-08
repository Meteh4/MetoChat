@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.onFailure
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.domain.message.TypingTimings
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.buildChatItems
import com.metoly.metochat.feature.chat.impl.ui.model.toChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.typing.toTypingSignals
import kotlin.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** What is known about the conversation itself. */
@Serializable
private sealed interface ConversationState {

    @Serializable
    data object Loading : ConversationState

    @Serializable
    data object Unavailable : ConversationState

    @Serializable
    data class Loaded(val preview: ConversationPreview) : ConversationState
}

/** The message list part of [ChatUiState]. */
@Serializable
private data class MessagesState(
    val isLoaded: Boolean = false,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
)

/**
 * One conversation (MVI): every source is a live stream (conversation, messages, typing, presence)
 * combined into a single [state]. The streams stop shortly after the screen goes away and the
 * message cache in the repository makes a return instant.
 *
 * Messages are marked as read only while the screen is visible, and the composer text never
 * enters the state (R-PERF-10): only "has text" edits arrive, to drive the typing indicator.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class ChatViewModel(
    private val conversationId: ConversationId,
    private val useCases: ChatUseCases,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val log = Logger.withTag("ChatViewModel")

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    private val isVisible = MutableStateFlow(false)
    private val isLoadingOlder = MutableStateFlow(false)
    private val composerEdits = MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Keeps the last good value when a refresh fails, and reports the failure once. */
    private val conversation: Flow<ConversationState> = flow {
        emit(ConversationState.Loading)
        useCases.observeConversation(conversationId).collect { result ->
            when (result) {
                is AppResult.Success -> emit(result.data?.let { ConversationState.Loaded(it) } ?: ConversationState.Unavailable)
                is AppResult.Failure -> _effects.send(ChatEffect.ShowConversationError(result.error))
            }
        }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    private val timeline: Flow<MessageTimeline> = flow {
        useCases.observeMessages(conversationId).collect { result ->
            when (result) {
                is AppResult.Success -> emit(result.data)
                is AppResult.Failure -> _effects.send(ChatEffect.ShowMessageError(result.error))
            }
        }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    private val peerLastReadAt = conversation.map { (it as? ConversationState.Loaded)?.preview?.peerLastReadAt }.distinctUntilChanged()

    private val messages: Flow<MessagesState> = combine(timeline, peerLastReadAt) { timeline, readAt ->
        val zone = timeZone()
        MessagesState(
            isLoaded = timeline.isLoaded,
            items = buildChatItems(
                timeline = timeline,
                peerLastReadAt = readAt,
                timeZone = zone,
                today = MetoDateTimeFormatter.localDate(clock.now(), zone),
            ),
            canLoadOlder = timeline.hasOlderMessages,
        )
    }
        .flowOn(mappingDispatcher)
        .onStart { emit(MessagesState()) }

    private val peerId: Flow<UserId?> = conversation.map { (it as? ConversationState.Loaded)?.preview?.peer?.id }.distinctUntilChanged()

    private val isPeerOnline: Flow<Boolean> = peerId.flatMapLatest { id ->
        if (id == null) {
            emptyFlow()
        } else {
            useCases.observeOnlineUsers().map { online -> id in online }
        }
    }.distinctUntilChanged().onStart { emit(false) }

    private val isPeerTyping: Flow<Boolean> = useCases.observeTypingUsers(conversationId)
        .map { it.isNotEmpty() }
        .distinctUntilChanged()
        .onStart { emit(false) }

    val state: StateFlow<ChatUiState> = combine(
        conversation,
        messages,
        isPeerOnline,
        isPeerTyping,
        isLoadingOlder,
    ) { conversation, messages, online, typing, loadingOlder ->
        val loaded = conversation as? ConversationState.Loaded
        val empty = messages.items.isEmpty()
        ChatUiState(
            peer = loaded?.preview?.peer?.toChatPeerUi(),
            isPeerOnline = online,
            isPeerTyping = typing,
            isUnavailable = conversation is ConversationState.Unavailable && empty,
            isLoading = !messages.isLoaded && empty && conversation !is ConversationState.Unavailable,
            items = messages.items,
            canLoadOlder = messages.canLoadOlder,
            isLoadingOlder = loadingOlder,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ChatUiState())

    init {
        markAsReadWhileVisible()
        publishTypingSignals()
    }

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.SendMessage -> send(action.text)
            is ChatAction.InputChanged -> composerEdits.tryEmit(action.hasText)
            ChatAction.LoadOlderMessages -> loadOlder()
            is ChatAction.RetryMessage -> useCases.retryMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.DeleteMessage -> useCases.discardMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.VisibilityChanged -> {
                isVisible.value = action.isVisible
                if (!action.isVisible) composerEdits.tryEmit(false)
            }
        }
    }

    private fun send(text: String) {
        when (val result = useCases.sendMessage(conversationId, text)) {
            is AppResult.Success -> composerEdits.tryEmit(false)
            is AppResult.Failure -> viewModelScope.launch { _effects.send(ChatEffect.ShowMessageError(result.error)) }
        }
    }

    private fun loadOlder() {
        if (isLoadingOlder.value) return
        isLoadingOlder.value = true
        viewModelScope.launch {
            try {
                useCases.loadOlderMessages(conversationId).onFailure { error ->
                    _effects.send(ChatEffect.ShowMessageError(error))
                }
            } finally {
                isLoadingOlder.value = false
            }
        }
    }

    /**
     * While the screen is visible and the conversation has unread messages, moves the read cursor
     * to the newest stored message. Debounced, so a burst of messages costs one request.
     */
    private fun markAsReadWhileVisible() {
        viewModelScope.launch {
            isVisible
                .flatMapLatest { visible ->
                    if (!visible) {
                        emptyFlow()
                    } else {
                        combine(
                            conversation.map { (it as? ConversationState.Loaded)?.preview?.unreadCount ?: 0 },
                            timeline.map { it.messages.firstOrNull()?.id },
                        ) { unread, newestId -> newestId?.takeIf { unread > 0 } }
                    }
                }
                .filterNotNull()
                .distinctUntilChanged()
                .debounce(MARK_READ_DEBOUNCE_MILLIS)
                .collect { newestId -> markAsRead(newestId) }
        }
    }

    private suspend fun markAsRead(messageId: MessageId) {
        // Not shown to the user: the next visible change retries.
        useCases.markConversationRead(conversationId, messageId).onFailure { error ->
            log.w { "Marking the conversation as read failed: $error" }
        }
    }

    private fun publishTypingSignals() {
        viewModelScope.launch {
            composerEdits
                .toTypingSignals(idle = TypingTimings.IDLE, heartbeat = TypingTimings.HEARTBEAT)
                .collect { isTyping -> useCases.setTyping(conversationId, isTyping) }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MARK_READ_DEBOUNCE_MILLIS = 300L
    }
}
