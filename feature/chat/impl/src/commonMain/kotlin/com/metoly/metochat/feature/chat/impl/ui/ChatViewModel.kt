@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.onFailure
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.domain.message.TypingTimings
import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.buildChatItems
import com.metoly.metochat.feature.chat.impl.ui.model.buildDrafts
import com.metoly.metochat.feature.chat.impl.ui.model.mediaKindOf
import com.metoly.metochat.feature.chat.impl.ui.model.toChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.typing.toTypingSignals
import kotlin.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import kotlinx.coroutines.flow.update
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

/** State that only this screen changes (composer, document opening). */
@Serializable
private data class LocalState(
    val attachments: ImmutableList<StagedAttachmentUi> = persistentListOf(),
    val openingDocumentKey: String? = null,
)

/** [LocalState] with the paging status and connectivity. */
@Serializable
private data class ScreenState(
    val local: LocalState,
    val loadOlderStatus: LoadMoreStatus,
    val isOffline: Boolean,
)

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
 *
 * Picked files wait in [ChatUiState.attachments] until sent. A voice recording in progress is
 * published separately in [recording] (it changes ten times per second and must not rebuild the
 * whole screen state).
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
    private val localState = MutableStateFlow(LocalState())
    private val _recording = MutableStateFlow<RecordingUi?>(null)
    private var recordingJob: Job? = null

    /** The voice recording in progress, `null` when not recording. */
    val recording: StateFlow<RecordingUi?> = _recording.asStateFlow()
    private val composerEdits = MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val olderMessages = LoadMoreController(
        scope = viewModelScope,
        load = { useCases.loadOlderMessages(conversationId) },
        onFailure = { error -> _effects.send(ChatEffect.ShowMessageError(error)) },
    )

    /** Screen-local state with the paging status and connectivity, which change rarely. */
    private val screen: Flow<ScreenState> = combine(
        localState,
        olderMessages.status,
        useCases.observeConnectivity().onStart { emit(true) },
    ) { local, loadOlderStatus, isOnline -> ScreenState(local, loadOlderStatus, isOffline = !isOnline) }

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
        screen,
    ) { conversation, messages, online, typing, screen ->
        val local = screen.local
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
            loadOlderStatus = screen.loadOlderStatus,
            attachments = local.attachments,
            canRecordVoice = useCases.startVoiceRecording.isSupported,
            openingDocumentKey = local.openingDocumentKey,
            isOffline = screen.isOffline,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatUiState(canRecordVoice = useCases.startVoiceRecording.isSupported),
    )

    init {
        markAsReadWhileVisible()
        publishTypingSignals()
    }

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.SendMessage -> send(action.text)
            is ChatAction.InputChanged -> composerEdits.tryEmit(action.hasText)
            is ChatAction.AttachFiles -> attach(action)
            is ChatAction.RemoveAttachment -> localState.update { local ->
                local.copy(attachments = local.attachments.filterNot { it.key == action.key }.toImmutableList())
            }
            ChatAction.StartRecording -> startRecording()
            is ChatAction.StopRecording -> stopRecording(send = action.send)
            ChatAction.MicrophonePermissionDenied -> emit(ChatEffect.ShowRecordingError(RecordingError.PermissionDenied))
            is ChatAction.PrepareAudio -> prepareAudio(action.key, action.source)
            is ChatAction.OpenDocument -> openDocument(action)
            ChatAction.DocumentNotOpenable -> emit(ChatEffect.ShowNoAppForDocument)
            ChatAction.LoadOlderMessages -> olderMessages.loadMore()
            ChatAction.RetryLoadOlderMessages -> olderMessages.retry()
            is ChatAction.RetryMessage -> useCases.retryMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.DeleteMessage -> useCases.discardMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.VisibilityChanged -> {
                isVisible.value = action.isVisible
                if (!action.isVisible) {
                    composerEdits.tryEmit(false)
                    // Leaving the screen (or the app) never records or sends behind the user's back.
                    stopRecording(send = false)
                }
            }
        }
    }

    /**
     * Sends the staged files (photos as one album, every video and document on its own, [text] as
     * the caption of the first) or [text] alone. Everything is validated before anything is sent,
     * so a send never goes out half.
     */
    private fun send(text: String) {
        val drafts = buildDrafts(localState.value.attachments, text)
            .map(MessageDraftValidator::normalize)
        if (drafts.isEmpty()) {
            emit(ChatEffect.ShowMessageError(MessageError.Blank))
            return
        }
        drafts.firstNotNullOfOrNull(MessageDraftValidator::validate)?.let { error ->
            emit(ChatEffect.ShowMessageError(error))
            return
        }
        drafts.forEach { draft ->
            useCases.sendMessage(conversationId, draft).onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
        localState.update { it.copy(attachments = persistentListOf()) }
        composerEdits.tryEmit(false)
    }

    /** Stages picked files, leaving out duplicates, files over the size limit and any beyond the count limit. */
    private fun attach(action: ChatAction.AttachFiles) {
        var problem: MessageError? = if (action.unreadableCount > 0) MessageError.FileUnreadable else null
        localState.update { local ->
            val current = local.attachments
            val (tooLarge, fitting) = action.files.partition { it.sizeBytes > MessageLimits.MAX_FILE_BYTES }
            if (tooLarge.isNotEmpty()) problem = MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
            val fresh = fitting.filter { file -> current.none { it.key == file.uri } }.distinctBy { it.uri }
            val room = (MessageLimits.MAX_IMAGES - current.size).coerceAtLeast(0)
            if (fresh.size > room) problem = MessageError.TooManyFiles(MessageLimits.MAX_IMAGES)
            val added = fresh.take(room).map { file ->
                StagedAttachmentUi(file = file, kind = if (action.asDocuments) AttachmentKind.Document else mediaKindOf(file))
            }
            local.copy(attachments = (current + added).toImmutableList())
        }
        problem?.let { emit(ChatEffect.ShowMessageError(it)) }
    }

    private fun startRecording() {
        if (recordingJob?.isActive == true) return
        recordingJob = viewModelScope.launch {
            useCases.startVoiceRecording().onFailure { error ->
                emit(ChatEffect.ShowRecordingError(error))
                return@launch
            }
            val startedAt = clock.now()
            val levels = ArrayDeque<Float>(RECORDING_LEVELS)
            _recording.value = RecordingUi(elapsedMillis = 0, levels = persistentListOf())
            useCases.startVoiceRecording.levels.collect { level ->
                if (levels.size == RECORDING_LEVELS) levels.removeFirst()
                levels.addLast(level)
                val elapsed = clock.now() - startedAt
                _recording.value = RecordingUi(elapsedMillis = elapsed.inWholeMilliseconds, levels = levels.toImmutableList())
                if (elapsed >= MessageLimits.MAX_VOICE_DURATION) stopRecording(send = true)
            }
        }
    }

    /** Ends the recording; does nothing when not recording. */
    private fun stopRecording(send: Boolean) {
        val job = recordingJob ?: return
        recordingJob = null
        _recording.value = null
        viewModelScope.launch {
            // Stops reading levels; when called from the level collector itself, it ends there.
            job.cancelAndJoin()
            if (send) {
                useCases.sendVoiceRecording(conversationId).onFailure { error ->
                    emit(ChatEffect.ShowRecordingError(error))
                }
            } else {
                useCases.cancelVoiceRecording()
            }
        }
    }

    private fun prepareAudio(key: String, source: MediaSource) {
        viewModelScope.launch {
            when (val result = useCases.getPlayableUrl(source)) {
                is AppResult.Success -> emit(ChatEffect.PlayAudio(key = key, uri = result.data))
                is AppResult.Failure -> emit(ChatEffect.AudioUnavailable(key = key, error = result.error))
            }
        }
    }

    private fun openDocument(action: ChatAction.OpenDocument) {
        if (localState.value.openingDocumentKey != null) return
        localState.update { it.copy(openingDocumentKey = action.key) }
        viewModelScope.launch {
            try {
                when (val result = useCases.getOpenableFile(action.source, action.fileName)) {
                    is AppResult.Success -> emit(ChatEffect.OpenFile(result.data))
                    is AppResult.Failure -> emit(ChatEffect.ShowMediaError(result.error))
                }
            } finally {
                localState.update { it.copy(openingDocumentKey = null) }
            }
        }
    }

    private fun emit(effect: ChatEffect) {
        _effects.trySend(effect)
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

        /** Level bars of the live recording meter. */
        const val RECORDING_LEVELS = 32
    }
}
